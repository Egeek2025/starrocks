# 第 31 批 R2 分诊：类型与转换（实施会话，基于 b31fix4 全量回放）

依据 `notes-b31.md` N18。基线：`P/b31/replay-b31fix4/`（四模式全量 replay，b31fix4 构建）与当前 `expected/*.tsv`；
分类来自 `classify.py`（与提交的期望文件同源）。范围：`typeCoercion/**`、`type-coercion-edge-cases`、`cast`、
`try_cast`、`try_arithmetic`、`try_aggregates`、`try_datetime_functions`、`try_element_at`、`try_reflect`、
`try-string-functions`、`decimalArithmeticOperations`、`literals`、`charvarchar`、文件名含 ansi 的
`timestampNTZ/timestamp-ansi`、`timestampNTZ/datetime-special-ansi`，以及 `string-functions` 的类型转换簇
（binary/hex/base64/encode 与字符串转数值；该文件 match 条目不在清单）。R2 必含遗留项 K（`union` 与集合运算/IN 类型提升）单列第 4 节。

## 0. 范围与分类计数

| 模式 | match | P0 | P1 | P2 | known | unsupported | blocked | tool | oos |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| s35 | 2538 | 84 | 306 | 59 | 329 | 230 | 0 | 1 | 0 |
| s42a | 2579 | 77 | 302 | 55 | 351 | 356 | 0 | 1 | 0 |
| s35a | 194 | 16 | 23 | 0 | 10 | 131 | 0 | 0 | 0 |
| s42 | 228 | 18 | 17 | 4 | 35 | 205 | 0 | 0 | 0 |

说明：`string-functions` 的 match 未计入 R2 表（按类型转换簇只计非一致项）；`timestampNTZ/*-ansi` 两个文件按“文件名含 ansi”列入，
其内容主要是时间戳/日期解析，若按 R3 归口可移到 R3。`union` 文件只在第 4 节 K 中列相关行。

### 各文件计数（非 match 及 match）

| 文件 | 模式 | match | P0 | P1 | P2 | known | unsupported | tool |
|---|---|---:|---:|---:|---:|---:|---:|---:|
| `cast` | s35 | 64 | 0 | 0 | 0 | 0 | 40 | 0 |
| `cast` | s42a | 80 | 0 | 2 | 0 | 0 | 82 | 0 |
| `cast` | s35a | 62 | 0 | 2 | 0 | 0 | 40 | 0 |
| `cast` | s42 | 82 | 0 | 0 | 0 | 0 | 82 | 0 |
| `charvarchar` | s35 | 24 | 22 | 0 | 2 | 22 | 17 | 1 |
| `charvarchar` | s42a | 24 | 22 | 0 | 2 | 22 | 19 | 1 |
| `decimalArithmeticOperations` | s35 | 29 | 0 | 0 | 0 | 25 | 1 | 0 |
| `decimalArithmeticOperations` | s42a | 29 | 0 | 0 | 0 | 25 | 1 | 0 |
| `decimalArithmeticOperations` | s35a | 24 | 0 | 0 | 0 | 0 | 0 | 0 |
| `decimalArithmeticOperations` | s42 | 29 | 0 | 0 | 0 | 25 | 1 | 0 |
| `literals` | s35 | 35 | 1 | 8 | 0 | 9 | 2 | 0 |
| `literals` | s42a | 40 | 3 | 8 | 0 | 9 | 2 | 0 |
| `literals` | s35a | 35 | 1 | 8 | 0 | 9 | 2 | 0 |
| `literals` | s42 | 40 | 3 | 8 | 0 | 9 | 2 | 0 |
| `string-functions` | s35 | 0 | 14 | 9 | 0 | 1 | 48 | 0 |
| `string-functions` | s42a | 0 | 14 | 13 | 4 | 1 | 79 | 0 |
| `string-functions` | s35a | 0 | 14 | 13 | 0 | 1 | 48 | 0 |
| `string-functions` | s42 | 0 | 14 | 9 | 4 | 1 | 79 | 0 |
| `timestampNTZ/datetime-special-ansi` | s35 | 0 | 0 | 0 | 3 | 0 | 1 | 0 |
| `timestampNTZ/datetime-special-ansi` | s42a | 0 | 0 | 0 | 3 | 0 | 1 | 0 |
| `timestampNTZ/timestamp-ansi` | s35 | 46 | 5 | 3 | 4 | 8 | 36 | 0 |
| `timestampNTZ/timestamp-ansi` | s42a | 46 | 5 | 3 | 8 | 10 | 69 | 0 |
| `try-string-functions` | s35 | 0 | 0 | 0 | 0 | 0 | 35 | 0 |
| `try-string-functions` | s42a | 0 | 0 | 0 | 0 | 0 | 35 | 0 |
| `try_aggregates` | s35 | 20 | 0 | 0 | 0 | 0 | 12 | 0 |
| `try_aggregates` | s42a | 20 | 0 | 0 | 0 | 0 | 12 | 0 |
| `try_aggregates` | s35a | 20 | 0 | 0 | 0 | 0 | 12 | 0 |
| `try_aggregates` | s42 | 20 | 0 | 0 | 0 | 0 | 12 | 0 |
| `try_arithmetic` | s35 | 40 | 0 | 0 | 0 | 0 | 29 | 0 |
| `try_arithmetic` | s42a | 44 | 0 | 0 | 0 | 0 | 29 | 0 |
| `try_arithmetic` | s35a | 40 | 0 | 0 | 0 | 0 | 29 | 0 |
| `try_arithmetic` | s42 | 44 | 0 | 0 | 0 | 0 | 29 | 0 |
| `try_cast` | s35 | 27 | 0 | 0 | 0 | 0 | 2 | 0 |
| `try_cast` | s42a | 27 | 0 | 0 | 0 | 0 | 2 | 0 |
| `try_datetime_functions` | s35 | 5 | 1 | 0 | 0 | 0 | 0 | 0 |
| `try_datetime_functions` | s42a | 5 | 1 | 0 | 0 | 0 | 0 | 0 |
| `try_datetime_functions` | s35a | 5 | 1 | 0 | 0 | 0 | 0 | 0 |
| `try_datetime_functions` | s42 | 5 | 1 | 0 | 0 | 0 | 0 | 0 |
| `try_element_at` | s35 | 8 | 0 | 0 | 0 | 0 | 0 | 0 |
| `try_element_at` | s42a | 8 | 0 | 0 | 0 | 0 | 0 | 0 |
| `try_element_at` | s35a | 8 | 0 | 0 | 0 | 0 | 0 | 0 |
| `try_element_at` | s42 | 8 | 0 | 0 | 0 | 0 | 0 | 0 |
| `try_reflect` | s42a | 0 | 0 | 0 | 0 | 0 | 12 | 0 |
| `type-coercion-edge-cases` | s42a | 2 | 0 | 0 | 1 | 2 | 0 | 0 |
| `typeCoercion/native/arrayJoin` | s35 | 8 | 3 | 0 | 0 | 0 | 0 | 0 |
| `typeCoercion/native/arrayJoin` | s42a | 8 | 3 | 0 | 0 | 0 | 0 | 0 |
| `typeCoercion/native/binaryComparison` | s35 | 261 | 4 | 0 | 0 | 0 | 0 | 0 |
| `typeCoercion/native/binaryComparison` | s42a | 261 | 4 | 0 | 0 | 0 | 0 | 0 |
| `typeCoercion/native/booleanEquality` | s35 | 73 | 0 | 16 | 0 | 8 | 0 | 0 |
| `typeCoercion/native/booleanEquality` | s42a | 73 | 0 | 16 | 0 | 8 | 0 | 0 |
| `typeCoercion/native/caseWhenCoercion` | s35 | 143 | 2 | 0 | 0 | 0 | 0 | 0 |
| `typeCoercion/native/caseWhenCoercion` | s42a | 145 | 0 | 0 | 0 | 0 | 0 | 0 |
| `typeCoercion/native/concat` | s35 | 13 | 1 | 0 | 0 | 0 | 0 | 0 |
| `typeCoercion/native/concat` | s42a | 13 | 0 | 1 | 0 | 0 | 0 | 0 |
| `typeCoercion/native/dateTimeOperations` | s35 | 10 | 3 | 21 | 0 | 6 | 0 | 0 |
| `typeCoercion/native/dateTimeOperations` | s42a | 10 | 3 | 21 | 0 | 6 | 0 | 0 |
| `typeCoercion/native/decimalPrecision` | s35 | 893 | 0 | 128 | 0 | 124 | 0 | 0 |
| `typeCoercion/native/decimalPrecision` | s42a | 909 | 0 | 112 | 0 | 124 | 0 | 0 |
| `typeCoercion/native/division` | s35 | 130 | 0 | 0 | 0 | 15 | 0 | 0 |
| `typeCoercion/native/division` | s42a | 126 | 0 | 0 | 0 | 19 | 0 | 0 |
| `typeCoercion/native/elt` | s35 | 6 | 0 | 0 | 0 | 0 | 0 | 0 |
| `typeCoercion/native/elt` | s42a | 6 | 0 | 0 | 0 | 0 | 0 | 0 |
| `typeCoercion/native/ifCoercion` | s35 | 142 | 2 | 0 | 1 | 0 | 0 | 0 |
| `typeCoercion/native/ifCoercion` | s42a | 142 | 0 | 0 | 3 | 0 | 0 | 0 |
| `typeCoercion/native/implicitTypeCasts` | s35 | 39 | 5 | 0 | 0 | 0 | 0 | 0 |
| `typeCoercion/native/implicitTypeCasts` | s42a | 39 | 5 | 0 | 0 | 0 | 3 | 0 |
| `typeCoercion/native/inConversion` | s35 | 132 | 6 | 90 | 11 | 50 | 0 | 0 |
| `typeCoercion/native/inConversion` | s42a | 151 | 6 | 89 | 0 | 43 | 0 | 0 |
| `typeCoercion/native/mapZipWith` | s35 | 0 | 0 | 0 | 14 | 2 | 0 | 0 |
| `typeCoercion/native/mapZipWith` | s42a | 0 | 0 | 0 | 12 | 4 | 3 | 0 |
| `typeCoercion/native/mapconcat` | s35 | 0 | 0 | 0 | 3 | 5 | 0 | 0 |
| `typeCoercion/native/mapconcat` | s42a | 0 | 0 | 0 | 2 | 6 | 0 | 0 |
| `typeCoercion/native/promoteStrings` | s35 | 295 | 10 | 0 | 0 | 8 | 3 | 0 |
| `typeCoercion/native/promoteStrings` | s42a | 277 | 10 | 1 | 0 | 25 | 3 | 0 |
| `typeCoercion/native/stringCastAndExpressions` | s35 | 23 | 1 | 1 | 1 | 2 | 4 | 0 |
| `typeCoercion/native/stringCastAndExpressions` | s42a | 19 | 1 | 5 | 0 | 3 | 4 | 0 |
| `typeCoercion/native/widenSetOperationTypes` | s35 | 71 | 4 | 30 | 0 | 40 | 0 | 0 |
| `typeCoercion/native/widenSetOperationTypes` | s42a | 74 | 0 | 31 | 0 | 40 | 0 | 0 |
| `typeCoercion/native/windowFrameCoercion` | s35 | 1 | 0 | 0 | 20 | 4 | 0 | 0 |
| `typeCoercion/native/windowFrameCoercion` | s42a | 1 | 0 | 0 | 20 | 4 | 0 | 0 |

## 1. P0 结果不同（按差异签名聚类）

共 195 条，48 簇。每簇列 3 条样本；全部位置见簇尾。

### P0-01 rows differ: true != 0（24 条）

模式计数：s35=10，s42a=14

文件计数：`typeCoercion/native/binaryComparison`=4，`typeCoercion/native/inConversion`=8，`typeCoercion/native/promoteStrings`=12

建议归类：P0 布尔/比较结果值不同：类型提升或比较语义差异，建议修（二元比较、IN、二元运算）

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/binaryComparison:242`
  - 语句：`SELECT ' ' > X'001F' FROM t`
  - Spark 期望原文：`["true"]`
  - SR 实际：`["0"]`
- `s35 typeCoercion/native/binaryComparison:243`
  - 语句：`SELECT ' ' >= X'001F' FROM t`
  - Spark 期望原文：`["true"]`
  - SR 实际：`["0"]`
- `s35 typeCoercion/native/inConversion:105`
  - 语句：`SELECT cast('1' as binary) in (cast('1' as binary)) FROM t`
  - Spark 期望原文：`["true"]`
  - SR 实际：`["0"]`

全部位置：
- s35: typeCoercion/native/binaryComparison: 242,243, typeCoercion/native/inConversion: 105,249, typeCoercion/native/promoteStrings: 147,158,170,181,229,289
- s42a: typeCoercion/native/binaryComparison: 242,243, typeCoercion/native/inConversion: 93,104,105,237,248,249, typeCoercion/native/promoteStrings: 147,158,170,181,229,289

### P0-02 rows differ: 0123 != 2020（16 条）

模式计数：s35=4，s42a=4，s35a=4，s42=4

文件计数：`string-functions`=16

建议归类：P0 二进制/编码函数语义差异（to_binary/hex/unhex/lpad/rpad）：P0 修

样本（每簇最多 3 条）：

- `s35 string-functions:60`
  - 语句：`SELECT hex(lpad(unhex('123'), 2))`
  - Spark 期望原文：`["0123"]`
  - SR 实际：`["2020"]`
- `s35 string-functions:61`
  - 语句：`SELECT hex(lpad(unhex('12345'), 2))`
  - Spark 期望原文：`["0123"]`
  - SR 实际：`["2020"]`
- `s35 string-functions:74`
  - 语句：`SELECT hex(rpad(unhex('123'), 2))`
  - Spark 期望原文：`["0123"]`
  - SR 实际：`["2020"]`

全部位置：
- s35: string-functions: 60,61,74,75
- s42a: string-functions: 68,69,82,83
- s35a: string-functions: 60,61,74,75
- s42: string-functions: 68,69,82,83

### P0-03 rows differ: false != 1（16 条）

模式计数：s35=10，s42a=6

文件计数：`typeCoercion/native/binaryComparison`=4，`typeCoercion/native/inConversion`=4，`typeCoercion/native/promoteStrings`=8

建议归类：P0 布尔/比较结果值不同：类型提升或比较语义差异，建议修（二元比较、IN、二元运算）

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/binaryComparison:244`
  - 语句：`SELECT ' ' < X'001F' FROM t`
  - Spark 期望原文：`["false"]`
  - SR 实际：`["1"]`
- `s35 typeCoercion/native/binaryComparison:245`
  - 语句：`SELECT ' ' <= X'001F' FROM t`
  - Spark 期望原文：`["false"]`
  - SR 实际：`["1"]`
- `s35 typeCoercion/native/inConversion:56`
  - 语句：`SELECT cast(1 as float) in (cast(1 as string)) FROM t`
  - Spark 期望原文：`["false"]`
  - SR 实际：`["1"]`

全部位置：
- s35: typeCoercion/native/binaryComparison: 244,245, typeCoercion/native/inConversion: 56,68,89,90, typeCoercion/native/promoteStrings: 193,241,253,301
- s42a: typeCoercion/native/binaryComparison: 244,245, typeCoercion/native/promoteStrings: 193,241,253,301

### P0-04 rows differ: 0000000000 != 2020202020（8 条）

模式计数：s35=2，s42a=2，s35a=2，s42=2

文件计数：`string-functions`=8

建议归类：P0 二进制/编码函数语义差异（to_binary/hex/unhex/lpad/rpad）：P0 修

样本（每簇最多 3 条）：

- `s35 string-functions:57`
  - 语句：`SELECT hex(lpad(unhex(''), 5))`
  - Spark 期望原文：`["0000000000"]`
  - SR 实际：`["2020202020"]`
- `s35 string-functions:71`
  - 语句：`SELECT hex(rpad(unhex(''), 5))`
  - Spark 期望原文：`["0000000000"]`
  - SR 实际：`["2020202020"]`
- `s42a string-functions:65`
  - 语句：`SELECT hex(lpad(unhex(''), 5))`
  - Spark 期望原文：`["0000000000"]`
  - SR 实际：`["2020202020"]`

全部位置：
- s35: string-functions: 57,71
- s42a: string-functions: 65,79
- s35a: string-functions: 57,71
- s42: string-functions: 65,79

### P0-05 rows differ: rows 0 != 1（8 条）

模式计数：s35=2，s42a=2，s35a=2，s42=2

文件计数：`string-functions`=8

建议归类：P0 二进制/编码函数语义差异（to_binary/hex/unhex/lpad/rpad）：P0 修

样本（每簇最多 3 条）：

- `s35 string-functions:140`
  - 语句：`select to_binary('', 'base64')`
  - Spark 期望原文：`[]`
  - SR 实际：`["NULL"]`
- `s35 string-functions:155`
  - 语句：`select to_binary('  ', 'utf8')`
  - Spark 期望原文：`[]`
  - SR 实际：`["  "]`
- `s42a string-functions:182`
  - 语句：`select to_binary('', 'base64')`
  - Spark 期望原文：`[]`
  - SR 实际：`["NULL"]`

全部位置：
- s35: string-functions: 140,155
- s42a: string-functions: 182,197
- s35a: string-functions: 140,155
- s42: string-functions: 182,197

### P0-06 rows differ: 1.0 != 1（6 条）

模式计数：s35=6

文件计数：`typeCoercion/native/caseWhenCoercion`=2，`typeCoercion/native/ifCoercion`=2，`typeCoercion/native/widenSetOperationTypes`=2

建议归类：P0 STRING 列数值显示/转换值不同（N2 定 P0）：修 float/double 转字符串

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/caseWhenCoercion:56`
  - 语句：`SELECT CASE WHEN true THEN cast(1 as float) ELSE cast(2 as string) END FROM t`
  - Spark 期望原文：`["1.0"]`
  - SR 实际：`["1"]`
- `s35 typeCoercion/native/caseWhenCoercion:68`
  - 语句：`SELECT CASE WHEN true THEN cast(1 as double) ELSE cast(2 as string) END FROM t`
  - Spark 期望原文：`["1.0"]`
  - SR 实际：`["1"]`
- `s35 typeCoercion/native/ifCoercion:56`
  - 语句：`SELECT IF(true, cast(1 as float), cast(2 as string)) FROM t`
  - Spark 期望原文：`["1.0"]`
  - SR 实际：`["1"]`

全部位置：
- s35: typeCoercion/native/caseWhenCoercion: 56,68, typeCoercion/native/ifCoercion: 56,68, typeCoercion/native/widenSetOperationTypes: 56,68

### P0-07 rows differ: N != N（6 条）

模式计数：s35=3，s42a=3

文件计数：`charvarchar`=6

建议归类：P0 CHAR/VARCHAR 语义差异（补齐/截断/比较/编码），建议按 charvarchar 成组修或写已知差异

样本（每簇最多 3 条）：

- `s35 charvarchar:49`
  - 语句：`select c7, c8, v, s from char_tbl4 where c7 = c8`
  - Spark 期望原文：`["N      \tN       \tN \tN", "Ne     \tNe      \tSp\tNe", "Net    \tNet     \tSpa  \tNet  ", "NetE   \tNetE    \tSpar\tNetE", "NetEa  \tNetEa   \tSpark \tNetEa ", "NetEas \tNetEas  \tSpark\tNetEas ", "NetEase\tNetEase \tSpark-\tNetEase"]`
  - SR 实际：`["N\tN\tN \tN", "Ne\tNe\tSp\tNe", "Net  \tNet  \tSpa  \tNet  ", "NetE\tNetE\tSpar\tNetE", "NetEa \tNetEa \tSpark \tNetEa ", "NetEas \tNetEas \tSpark\tNetEas ", "NetEase\tNetEase\tSpark-\tNetEase"]`
- `s35 charvarchar:54`
  - 语句：`select c7, c8, v, s from char_tbl4 order by c7`
  - Spark 期望原文：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tS\tNULL", "N      \tN       \tN \tN", "Ne     \tNe      \tSp\tNe", "Net    \tNet     \tSpa  \tNet  ", "NetE   \tNetE    \tSpar\tNetE", "NetEa  \tNetEa   \tSpark \tNetEa ", "NetEas \tNetEas  \tSpark\tNetEas ", "NetEase\tNetEase \tSpark-\tNetEase"]`
  - SR 实际：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tS\tNULL", "N\tN\tN \tN", "Ne\tNe\tSp\tNe", "Net  \tNet  \tSpa  \tNet  ", "NetE\tNetE\tSpar\tNetE", "NetEa \tNetEa \tSpark \tNetEa ", "NetEas \tNetEas \tSpark\tNetEas ", "NetEase\tNetEase\tSpark-\tNetEase"]`
- `s35 charvarchar:55`
  - 语句：`select c7, c8, v, s from char_tbl4 order by v`
  - Spark 期望原文：`["NULL\tNULL\tNULL\tNULL", "N      \tN       \tN \tN", "NULL\tNULL\tS\tNULL", "Ne     \tNe      \tSp\tNe", "Net    \tNet     \tSpa  \tNet  ", "NetE   \tNetE    \tSpar\tNetE", "NetEas \tNetEas  \tSpark\tNetEas ", "NetEa  \tNetEa   \tSpark \tNetEa ", "NetEase\tNetEase \tSpark-\tNetEase"]`
  - SR 实际：`["NULL\tNULL\tNULL\tNULL", "N\tN\tN \tN", "NULL\tNULL\tS\tNULL", "Ne\tNe\tSp\tNe", "Net  \tNet  \tSpa  \tNet  ", "NetE\tNetE\tSpar\tNetE", "NetEas \tNetEas \tSpark\tNetEas ", "NetEa \tNetEa \tSpark \tNetEa ", "NetEase\tNetEase\tSpark-\tNetEase"]`

全部位置：
- s35: charvarchar: 49,54,55
- s42a: charvarchar: 51,56,57

### P0-08 rows differ: N != NULL（6 条）

模式计数：s35=3，s42a=3

文件计数：`charvarchar`=6

建议归类：P0 CHAR/VARCHAR 语义差异（补齐/截断/比较/编码），建议按 charvarchar 成组修或写已知差异

样本（每簇最多 3 条）：

- `s35 charvarchar:48`
  - 语句：`select c7, c8, v, s from char_tbl4`
  - Spark 期望原文：`["N      \tN       \tN \tN", "NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tS\tNULL", "Ne     \tNe      \tSp\tNe", "Net    \tNet     \tSpa  \tNet  ", "NetE   \tNetE    \tSpar\tNetE", "NetEa  \tNetEa   \tSpark \tNetEa ", "NetEas \tNetEas  \tSpark\tNetEas ", "NetEase\tNetEase \tSpark-\tNetEase"]`
  - SR 实际：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tS\tNULL", "N\tN\tN \tN", "Ne\tNe\tSp\tNe", "Net  \tNet  \tSpa  \tNet  ", "NetE\tNetE\tSpar\tNetE", "NetEa \tNetEa \tSpark \tNetEa ", "NetEas \tNetEas \tSpark\tNetEas ", "NetEase\tNetEase\tSpark-\tNetEase"]`
- `s35 charvarchar:75`
  - 语句：`select left(c7, 2), left(c8, 2), left(v, 3), left(s, 2) from char_tbl4`
  - Spark 期望原文：`["N \tN \tN \tN", "NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tS\tNULL", "Ne\tNe\tSp\tNe", "Ne\tNe\tSpa\tNe", "Ne\tNe\tSpa\tNe", "Ne\tNe\tSpa\tNe", "Ne\tNe\tSpa\tNe", "Ne\tNe\tSpa\tNe"]`
  - SR 实际：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tS\tNULL", "N\tN\tN \tN", "Ne\tNe\tSp\tNe", "Ne\tNe\tSpa\tNe", "Ne\tNe\tSpa\tNe", "Ne\tNe\tSpa\tNe", "Ne\tNe\tSpa\tNe", "Ne\tNe\tSpa\tNe"]`
- `s35 charvarchar:78`
  - 语句：`select cast(c7 as char(1)), cast(c8 as char(10)), cast(v as char(1)), cast(v as varchar(1)), cast(s as char(5)) from char_tbl4`
  - Spark 期望原文：`["N      \tN       \tN \tN \tN", "NULL\tNULL\tNULL\tNULL\tNULL", "NULL\tNULL\tS\tS\tNULL", "Ne     \tNe      \tSp\tSp\tNe", "Net    \tNet     \tSpa  \tSpa  \tNet  ", "NetE   \tNetE    \tSpar\tSpar\tNetE", "NetEa  \tNetEa   \tSpark \tSpark \tNetEa ", "NetEas \tNetEas  \tSpark\tSpark\tNetEas ", "NetEase\tNetEase \tSpark-\tSpark-\tNetEase"]`
  - SR 实际：`["NULL\tNULL\tNULL\tNULL\tNULL", "NULL\tNULL\tS\tS\tNULL", "N\tN\tN \tN \tN", "Ne\tNe\tSp\tSp\tNe", "Net  \tNet  \tSpa  \tSpa  \tNet  ", "NetE\tNetE\tSpar\tSpar\tNetE", "NetEa \tNetEa \tSpark \tSpark \tNetEa ", "NetEas \tNetEas \tSpark\tSpark\tNetEas ", "NetEase\tNetEase\tSpark-\tSpark-\tNetEase"]`

全部位置：
- s35: charvarchar: 48,75,78
- s42a: charvarchar: 50,77,80

### P0-09 rows differ:  != （4 条）

模式计数：s35=1，s42a=1，s35a=1，s42=1

文件计数：`string-functions`=4

建议归类：P0 二进制/编码函数语义差异（to_binary/hex/unhex/lpad/rpad）：P0 修

样本（每簇最多 3 条）：

- `s35 string-functions:159`
  - 语句：`select to_binary('1', 'hex')`
  - Spark 期望原文：`["\u0001"]`
  - SR 实际：`[""]`
- `s42a string-functions:201`
  - 语句：`select to_binary('1', 'hex')`
  - Spark 期望原文：`["\u0001"]`
  - SR 实际：`[""]`
- `s35a string-functions:159`
  - 语句：`select to_binary('1', 'hex')`
  - Spark 期望原文：`["\u0001"]`
  - SR 实际：`[""]`

全部位置：
- s35: string-functions: 159
- s42a: string-functions: 201
- s35a: string-functions: 159
- s42: string-functions: 201

### P0-10 rows differ: # != （4 条）

模式计数：s35=1，s42a=1，s35a=1，s42=1

文件计数：`string-functions`=4

建议归类：P0 二进制/编码函数语义差异（to_binary/hex/unhex/lpad/rpad）：P0 修

样本（每簇最多 3 条）：

- `s35 string-functions:161`
  - 语句：`select to_binary('123', 'hex')`
  - Spark 期望原文：`["\u0001#"]`
  - SR 实际：`[""]`
- `s42a string-functions:203`
  - 语句：`select to_binary('123', 'hex')`
  - Spark 期望原文：`["\u0001#"]`
  - SR 实际：`[""]`
- `s35a string-functions:161`
  - 语句：`select to_binary('123', 'hex')`
  - Spark 期望原文：`["\u0001#"]`
  - SR 实际：`[""]`

全部位置：
- s35: string-functions: 161
- s42a: string-functions: 203
- s35a: string-functions: 161
- s42: string-functions: 203

### P0-11 rows differ: #E != （4 条）

模式计数：s35=1，s42a=1，s35a=1，s42=1

文件计数：`string-functions`=4

建议归类：P0 二进制/编码函数语义差异（to_binary/hex/unhex/lpad/rpad）：P0 修

样本（每簇最多 3 条）：

- `s35 string-functions:162`
  - 语句：`select to_binary('12345', 'hex')`
  - Spark 期望原文：`["\u0001#E"]`
  - SR 实际：`[""]`
- `s42a string-functions:204`
  - 语句：`select to_binary('12345', 'hex')`
  - Spark 期望原文：`["\u0001#E"]`
  - SR 实际：`[""]`
- `s35a string-functions:162`
  - 语句：`select to_binary('12345', 'hex')`
  - Spark 期望原文：`["\u0001#E"]`
  - SR 实际：`[""]`

全部位置：
- s35: string-functions: 162
- s42a: string-functions: 204
- s35a: string-functions: 162
- s42: string-functions: 204

### P0-12 rows differ:  != NULL（4 条）

模式计数：s35=2，s42a=2

文件计数：`charvarchar`=4

建议归类：P0 CHAR/VARCHAR 语义差异（补齐/截断/比较/编码），建议按 charvarchar 成组修或写已知差异

样本（每簇最多 3 条）：

- `s35 charvarchar:74`
  - 语句：`select substring(c7, 2), substring(c8, 2), substring(v, 3), substring(s, 2) from char_tbl4`
  - Spark 期望原文：`["      \t       \t\t", "NULL\tNULL\t\tNULL", "NULL\tNULL\tNULL\tNULL", "e     \te      \t\te", "et    \tet     \ta  \tet  ", "etE   \tetE    \tar\tetE", "etEa  \tetEa   \tark \tetEa ", "etEas \tetEas  \tark\tetEas ", "etEase\tetEase \tark-\tetEase"]`
  - SR 实际：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\t\tNULL", "\t\t\t", "e\te\t\te", "et  \tet  \ta  \tet  ", "etE\tetE\tar\tetE", "etEa \tetEa \tark \tetEa ", "etEas \tetEas \tark\tetEas ", "etEase\tetEase\tark-\tetEase"]`
- `s35 charvarchar:76`
  - 语句：`select right(c7, 2), right(c8, 2), right(v, 3), right(s, 2) from char_tbl4`
  - Spark 期望原文：`["  \t  \tN \tN", "  \t  \tSp\tNe", "  \t  \ta  \t  ", "  \t  \tpar\ttE", "  \t  \trk \ta ", "NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tS\tNULL", "s \t  \tark\ts ", "se\te \trk-\tse"]`
  - SR 实际：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tS\tNULL", "N\tN\tN \tN", "Ne\tNe\tSp\tNe", "  \t  \ta  \t  ", "tE\ttE\tpar\ttE", "a \ta \trk \ta ", "s \ts \tark\ts ", "se\tse\trk-\tse"]`
- `s42a charvarchar:76`
  - 语句：`select substring(c7, 2), substring(c8, 2), substring(v, 3), substring(s, 2) from char_tbl4`
  - Spark 期望原文：`["      \t       \t\t", "NULL\tNULL\t\tNULL", "NULL\tNULL\tNULL\tNULL", "e     \te      \t\te", "et    \tet     \ta  \tet  ", "etE   \tetE    \tar\tetE", "etEa  \tetEa   \tark \tetEa ", "etEas \tetEas  \tark\tetEas ", "etEase\tetEase \tark-\tetEase"]`
  - SR 实际：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\t\tNULL", "\t\t\t", "e\te\t\te", "et  \tet  \ta  \tet  ", "etE\tetE\tar\tetE", "etEa \tetEa \tark \tetEa ", "etEas \tetEas \tark\tetEas ", "etEase\tetEase\tark-\tetEase"]`

全部位置：
- s35: charvarchar: 74,76
- s42a: charvarchar: 76,78

### P0-13 rows differ: 000000AABB != 202020AABB（4 条）

模式计数：s35=1，s42a=1，s35a=1，s42=1

文件计数：`string-functions`=4

建议归类：P0 二进制/编码函数语义差异（to_binary/hex/unhex/lpad/rpad）：P0 修

样本（每簇最多 3 条）：

- `s35 string-functions:58`
  - 语句：`SELECT hex(lpad(unhex('aabb'), 5))`
  - Spark 期望原文：`["000000AABB"]`
  - SR 实际：`["202020AABB"]`
- `s42a string-functions:66`
  - 语句：`SELECT hex(lpad(unhex('aabb'), 5))`
  - Spark 期望原文：`["000000AABB"]`
  - SR 实际：`["202020AABB"]`
- `s35a string-functions:58`
  - 语句：`SELECT hex(lpad(unhex('aabb'), 5))`
  - Spark 期望原文：`["000000AABB"]`
  - SR 实际：`["202020AABB"]`

全部位置：
- s35: string-functions: 58
- s42a: string-functions: 66
- s35a: string-functions: 58
- s42: string-functions: 66

### P0-14 rows differ: 1969-12-31 16:00:01 != NULL（4 条）

模式计数：s35=1，s42a=1，s35a=1，s42=1

文件计数：`try_datetime_functions`=4

建议归类：P0 结果值不同：待逐类修复，若有意差异写已知差异

样本（每簇最多 3 条）：

- `s35 try_datetime_functions:1`
  - 语句：`select try_to_timestamp(1)`
  - Spark 期望原文：`["1969-12-31 16:00:01"]`
  - SR 实际：`["NULL"]`
- `s42a try_datetime_functions:1`
  - 语句：`select try_to_timestamp(1)`
  - Spark 期望原文：`["1969-12-31 16:00:01"]`
  - SR 实际：`["NULL"]`
- `s35a try_datetime_functions:1`
  - 语句：`select try_to_timestamp(1)`
  - Spark 期望原文：`["1969-12-31 16:00:01"]`
  - SR 实际：`["NULL"]`

全部位置：
- s35: try_datetime_functions: 1
- s42a: try_datetime_functions: 1
- s35a: try_datetime_functions: 1
- s42: try_datetime_functions: 1

### P0-15 rows differ: 2.0, 1.0 != 2, 1（4 条）

模式计数：s35=2，s42a=2

文件计数：`typeCoercion/native/arrayJoin`=4

建议归类：P0 浮点转字符串显示差异：P0 修

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/arrayJoin:6`
  - 语句：`SELECT array_join(array(2.0D, 1.0D), ', ')`
  - Spark 期望原文：`["2.0, 1.0"]`
  - SR 实际：`["2, 1"]`
- `s35 typeCoercion/native/arrayJoin:7`
  - 语句：`SELECT array_join(array(float(2.0), float(1.0)), ', ')`
  - Spark 期望原文：`["2.0, 1.0"]`
  - SR 实际：`["2, 1"]`
- `s42a typeCoercion/native/arrayJoin:6`
  - 语句：`SELECT array_join(array(2.0D, 1.0D), ', ')`
  - Spark 期望原文：`["2.0, 1.0"]`
  - SR 实际：`["2, 1"]`

全部位置：
- s35: typeCoercion/native/arrayJoin: 6,7
- s42a: typeCoercion/native/arrayJoin: 6,7

### P0-16 rows differ: 2017-12-13 != 2017-12-13 00:00:00（4 条）

模式计数：s35=2，s42a=2

文件计数：`typeCoercion/native/dateTimeOperations`=4

建议归类：P0 DATE + INTERVAL 结果类型返回 TIMESTAMP 而非 DATE：P0 修

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/dateTimeOperations:13`
  - 语句：`select cast('2017-12-11 09:30:00' as date) + interval 2 day`
  - Spark 期望原文：`["2017-12-13"]`
  - SR 实际：`["2017-12-13 00:00:00"]`
- `s35 typeCoercion/native/dateTimeOperations:26`
  - 语句：`select interval 2 day + cast('2017-12-11 09:30:00' as date)`
  - Spark 期望原文：`["2017-12-13"]`
  - SR 实际：`["2017-12-13 00:00:00"]`
- `s42a typeCoercion/native/dateTimeOperations:13`
  - 语句：`select cast('2017-12-11 09:30:00' as date) + interval 2 day`
  - Spark 期望原文：`["2017-12-13"]`
  - SR 实际：`["2017-12-13 00:00:00"]`

全部位置：
- s35: typeCoercion/native/dateTimeOperations: 13,26
- s42a: typeCoercion/native/dateTimeOperations: 13,26

### P0-17 rows differ: 7 != NULL（4 条）

模式计数：s35=2，s42a=2

文件计数：`charvarchar`=4

建议归类：P0 CHAR/VARCHAR 语义差异（补齐/截断/比较/编码），建议按 charvarchar 成组修或写已知差异

样本（每簇最多 3 条）：

- `s35 charvarchar:59`
  - 语句：`select char_length(c7), char_length(c8), char_length(v), char_length(s) from char_tbl4`
  - Spark 期望原文：`["7\t8\t2\t1", "7\t8\t2\t2", "7\t8\t4\t4", "7\t8\t5\t5", "7\t8\t5\t7", "7\t8\t6\t6", "7\t8\t6\t7", "NULL\tNULL\t1\tNULL", "NULL\tNULL\tNULL\tNULL"]`
  - SR 实际：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\t1\tNULL", "1\t1\t2\t1", "2\t2\t2\t2", "5\t5\t5\t5", "4\t4\t4\t4", "6\t6\t6\t6", "7\t7\t5\t7", "7\t7\t6\t7"]`
- `s35 charvarchar:60`
  - 语句：`select octet_length(c7), octet_length(c8), octet_length(v), octet_length(s) from char_tbl4`
  - Spark 期望原文：`["7\t8\t2\t1", "7\t8\t2\t2", "7\t8\t4\t4", "7\t8\t5\t5", "7\t8\t5\t7", "7\t8\t6\t6", "7\t8\t6\t7", "NULL\tNULL\t1\tNULL", "NULL\tNULL\tNULL\tNULL"]`
  - SR 实际：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\t1\tNULL", "1\t1\t2\t1", "2\t2\t2\t2", "5\t5\t5\t5", "4\t4\t4\t4", "6\t6\t6\t6", "7\t7\t5\t7", "7\t7\t6\t7"]`
- `s42a charvarchar:61`
  - 语句：`select char_length(c7), char_length(c8), char_length(v), char_length(s) from char_tbl4`
  - Spark 期望原文：`["7\t8\t2\t1", "7\t8\t2\t2", "7\t8\t4\t4", "7\t8\t5\t5", "7\t8\t5\t7", "7\t8\t6\t6", "7\t8\t6\t7", "NULL\tNULL\t1\tNULL", "NULL\tNULL\tNULL\tNULL"]`
  - SR 实际：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\t1\tNULL", "1\t1\t2\t1", "2\t2\t2\t2", "5\t5\t5\t5", "4\t4\t4\t4", "6\t6\t6\t6", "7\t7\t5\t7", "7\t7\t6\t7"]`

全部位置：
- s35: charvarchar: 59,60
- s42a: charvarchar: 61,62

### P0-18 rows differ: AABB000000 != AABB202020（4 条）

模式计数：s35=1，s42a=1，s35a=1，s42=1

文件计数：`string-functions`=4

建议归类：P0 二进制/编码函数语义差异（to_binary/hex/unhex/lpad/rpad）：P0 修

样本（每簇最多 3 条）：

- `s35 string-functions:72`
  - 语句：`SELECT hex(rpad(unhex('aabb'), 5))`
  - Spark 期望原文：`["AABB000000"]`
  - SR 实际：`["AABB202020"]`
- `s42a string-functions:80`
  - 语句：`SELECT hex(rpad(unhex('aabb'), 5))`
  - Spark 期望原文：`["AABB000000"]`
  - SR 实际：`["AABB202020"]`
- `s35a string-functions:72`
  - 语句：`SELECT hex(rpad(unhex('aabb'), 5))`
  - Spark 期望原文：`["AABB000000"]`
  - SR 实际：`["AABB202020"]`

全部位置：
- s35: string-functions: 72
- s42a: string-functions: 80
- s35a: string-functions: 72
- s42: string-functions: 80

### P0-19 rows differ: N N != NULL（4 条）

模式计数：s35=2，s42a=2

文件计数：`charvarchar`=4

建议归类：P0 CHAR/VARCHAR 语义差异（补齐/截断/比较/编码），建议按 charvarchar 成组修或写已知差异

样本（每簇最多 3 条）：

- `s35 charvarchar:62`
  - 语句：`select concat(c7, c8), concat(c7, v), concat(c7, s), concat(v, s) from char_tbl4`
  - Spark 期望原文：`["N      N       \tN      N \tN      N\tN N", "NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tNULL\tNULL", "Ne     Ne      \tNe     Sp\tNe     Ne\tSpNe", "Net    Net     \tNet    Spa  \tNet    Net  \tSpa  Net  ", "NetE   NetE    \tNetE   Spar\tNetE   NetE\tSparNetE", "NetEa  NetEa   \tNetEa  Spark \tNetEa  NetEa \tSpark NetEa ", "NetEas NetEas  \tNetEas Spark\tNetEas NetEas \tSparkNetEas ", "NetEaseNetEase \tNetEaseSpark-\tNetEaseNetEase\tSpark-NetEase"]`
  - SR 实际：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tNULL\tNULL", "NN\tNN \tNN\tN N", "NeNe\tNeSp\tNeNe\tSpNe", "Net  Net  \tNet  Spa  \tNet  Net  \tSpa  Net  ", "NetENetE\tNetESpar\tNetENetE\tSparNetE", "NetEa NetEa \tNetEa Spark \tNetEa NetEa \tSpark NetEa ", "NetEas NetEas \tNetEas Spark\tNetEas NetEas \tSparkNetEas ", "NetEaseNetEase\tNetEaseSpark-\tNetEaseNetEase\tSpark-NetEase"]`
- `s35 charvarchar:69`
  - 语句：`select repeat(c7, 2), repeat(c8, 2), repeat(v, 2), repeat(s, 2) from char_tbl4`
  - Spark 期望原文：`["N      N      \tN       N       \tN N \tNN", "NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tSS\tNULL", "Ne     Ne     \tNe      Ne      \tSpSp\tNeNe", "Net    Net    \tNet     Net     \tSpa  Spa  \tNet  Net  ", "NetE   NetE   \tNetE    NetE    \tSparSpar\tNetENetE", "NetEa  NetEa  \tNetEa   NetEa   \tSpark Spark \tNetEa NetEa ", "NetEas NetEas \tNetEas  NetEas  \tSparkSpark\tNetEas NetEas ", "NetEaseNetEase\tNetEase NetEase \tSpark-Spark-\tNetEaseNetEase"]`
  - SR 实际：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tSS\tNULL", "NN\tNN\tN N \tNN", "NeNe\tNeNe\tSpSp\tNeNe", "Net  Net  \tNet  Net  \tSpa  Spa  \tNet  Net  ", "NetENetE\tNetENetE\tSparSpar\tNetENetE", "NetEa NetEa \tNetEa NetEa \tSpark Spark \tNetEa NetEa ", "NetEas NetEas \tNetEas NetEas \tSparkSpark\tNetEas NetEas ", "NetEaseNetEase\tNetEaseNetEase\tSpark-Spark-\tNetEaseNetEase"]`
- `s42a charvarchar:64`
  - 语句：`select concat(c7, c8), concat(c7, v), concat(c7, s), concat(v, s) from char_tbl4`
  - Spark 期望原文：`["N      N       \tN      N \tN      N\tN N", "NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tNULL\tNULL", "Ne     Ne      \tNe     Sp\tNe     Ne\tSpNe", "Net    Net     \tNet    Spa  \tNet    Net  \tSpa  Net  ", "NetE   NetE    \tNetE   Spar\tNetE   NetE\tSparNetE", "NetEa  NetEa   \tNetEa  Spark \tNetEa  NetEa \tSpark NetEa ", "NetEas NetEas  \tNetEas Spark\tNetEas NetEas \tSparkNetEas ", "NetEaseNetEase \tNetEaseSpark-\tNetEaseNetEase\tSpark-NetEase"]`
  - SR 实际：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tNULL\tNULL", "NN\tNN \tNN\tN N", "NeNe\tNeSp\tNeNe\tSpNe", "Net  Net  \tNet  Spa  \tNet  Net  \tSpa  Net  ", "NetENetE\tNetESpar\tNetENetE\tSparNetE", "NetEa NetEa \tNetEa Spark \tNetEa NetEa \tSpark NetEa ", "NetEas NetEas \tNetEas Spark\tNetEas NetEas \tSparkNetEas ", "NetEaseNetEase\tNetEaseSpark-\tNetEaseNetEase\tSpark-NetEase"]`

全部位置：
- s35: charvarchar: 62,69
- s42a: charvarchar: 64,71

### P0-20 rows differ: columns 3 != 4（4 条）

模式计数：s35=1，s42a=1，s35a=1，s42=1

文件计数：`literals`=4

建议归类：P0 字面量解析/转义语义差异：P0 修

样本（每簇最多 3 条）：

- `s35 literals:31`
  - 语句：`select '\'', '"', '\n', '\r', '\t', 'Z'`
  - Spark 期望原文：`["'\t\"\t", "\t\r\t\t\tZ"]`
  - SR 实际：`["'\t\"\t\\n\t", "\t\\t\tZ"]`
- `s42a literals:31`
  - 语句：`select '\'', '"', '\n', '\r', '\t', 'Z'`
  - Spark 期望原文：`["'\t\"\t", "\t\r\t\t\tZ"]`
  - SR 实际：`["'\t\"\t\\n\t", "\t\\t\tZ"]`
- `s35a literals:31`
  - 语句：`select '\'', '"', '\n', '\r', '\t', 'Z'`
  - Spark 期望原文：`["'\t\"\t", "\t\r\t\t\tZ"]`
  - SR 实际：`["'\t\"\t\\n\t", "\t\\t\tZ"]`

全部位置：
- s35: literals: 31
- s42a: literals: 31
- s35a: literals: 31
- s42: literals: 31

### P0-21 rows differ: rows 2 != 1（4 条）

模式计数：s35=1，s42a=1，s35a=1，s42=1

文件计数：`string-functions`=4

建议归类：P0 二进制/编码函数语义差异（to_binary/hex/unhex/lpad/rpad）：P0 修

样本（每簇最多 3 条）：

- `s35 string-functions:168`
  - 语句：`select to_binary('abc', 'Hex')`
  - Spark 期望原文：`["", "�"]`
  - SR 实际：`[""]`
- `s42a string-functions:210`
  - 语句：`select to_binary('abc', 'Hex')`
  - Spark 期望原文：`["", "�"]`
  - SR 实际：`[""]`
- `s35a string-functions:168`
  - 语句：`select to_binary('abc', 'Hex')`
  - Spark 期望原文：`["", "�"]`
  - SR 实际：`[""]`

全部位置：
- s35: string-functions: 168
- s42a: string-functions: 210
- s35a: string-functions: 168
- s42: string-functions: 210

### P0-22 rows differ: $1996-09-09 10:11:12.4$ != $1996-09-09 10:11:12.400000$（2 条）

模式计数：s35=1，s42a=1

文件计数：`typeCoercion/native/implicitTypeCasts`=2

建议归类：P0 隐式类型转换语义差异：P0 修

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/implicitTypeCasts:22`
  - 语句：`SELECT '$' || timestamp('1996-09-09 10:11:12.4' )|| '$' FROM t`
  - Spark 期望原文：`["$1996-09-09 10:11:12.4$"]`
  - SR 实际：`["$1996-09-09 10:11:12.400000$"]`
- `s42a typeCoercion/native/implicitTypeCasts:22`
  - 语句：`SELECT '$' || timestamp('1996-09-09 10:11:12.4' )|| '$' FROM t`
  - Spark 期望原文：`["$1996-09-09 10:11:12.4$"]`
  - SR 实际：`["$1996-09-09 10:11:12.400000$"]`

全部位置：
- s35: typeCoercion/native/implicitTypeCasts: 22
- s42a: typeCoercion/native/implicitTypeCasts: 22

### P0-23 rows differ: 10 != 0（2 条）

模式计数：s35=1，s42a=1

文件计数：`typeCoercion/native/implicitTypeCasts`=2

建议归类：P0 隐式类型转换语义差异：P0 修

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/implicitTypeCasts:36`
  - 语句：`SELECT hour( '10:11:12') FROM t`
  - Spark 期望原文：`["10"]`
  - SR 实际：`["0"]`
- `s42a typeCoercion/native/implicitTypeCasts:39`
  - 语句：`SELECT hour( '10:11:12') FROM t`
  - Spark 期望原文：`["10"]`
  - SR 实际：`["0"]`

全部位置：
- s35: typeCoercion/native/implicitTypeCasts: 36
- s42a: typeCoercion/native/implicitTypeCasts: 39

### P0-24 rows differ: 11 != 0（2 条）

模式计数：s35=1，s42a=1

文件计数：`typeCoercion/native/implicitTypeCasts`=2

建议归类：P0 隐式类型转换语义差异：P0 修

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/implicitTypeCasts:37`
  - 语句：`SELECT minute( '10:11:12') FROM t`
  - Spark 期望原文：`["11"]`
  - SR 实际：`["0"]`
- `s42a typeCoercion/native/implicitTypeCasts:40`
  - 语句：`SELECT minute( '10:11:12') FROM t`
  - Spark 期望原文：`["11"]`
  - SR 实际：`["0"]`

全部位置：
- s35: typeCoercion/native/implicitTypeCasts: 37
- s42a: typeCoercion/native/implicitTypeCasts: 40

### P0-25 rows differ: 12 != 0（2 条）

模式计数：s35=1，s42a=1

文件计数：`typeCoercion/native/implicitTypeCasts`=2

建议归类：P0 隐式类型转换语义差异：P0 修

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/implicitTypeCasts:38`
  - 语句：`SELECT second( '10:11:12') FROM t`
  - Spark 期望原文：`["12"]`
  - SR 实际：`["0"]`
- `s42a typeCoercion/native/implicitTypeCasts:41`
  - 语句：`SELECT second( '10:11:12') FROM t`
  - Spark 期望原文：`["12"]`
  - SR 实际：`["0"]`

全部位置：
- s35: typeCoercion/native/implicitTypeCasts: 38
- s42a: typeCoercion/native/implicitTypeCasts: 41

### P0-26 rows differ: 167 != 194（2 条）

模式计数：s35=1，s42a=1

文件计数：`charvarchar`=2

建议归类：P0 CHAR/VARCHAR 语义差异（补齐/截断/比较/编码），建议按 charvarchar 成组修或写已知差异

样本（每簇最多 3 条）：

- `s35 charvarchar:83`
  - 语句：`select ascii('§'), ascii('÷'), ascii('×10')`
  - Spark 期望原文：`["167\t247\t215"]`
  - SR 实际：`["194\t195\t195"]`
- `s42a charvarchar:85`
  - 语句：`select ascii('§'), ascii('÷'), ascii('×10')`
  - Spark 期望原文：`["167\t247\t215"]`
  - SR 实际：`["194\t195\t195"]`

全部位置：
- s35: charvarchar: 83
- s42a: charvarchar: 85

### P0-27 rows differ: 1931-01-07 00:30:00 != NULL（2 条）

模式计数：s35=1，s42a=1

文件计数：`timestampNTZ/timestamp-ansi`=2

建议归类：P0 结果值不同：待逐类修复，若有意差异写已知差异

样本（每簇最多 3 条）：

- `s35 timestampNTZ/timestamp-ansi:17`
  - 语句：`select TIMESTAMP_SECONDS(1230219000),TIMESTAMP_SECONDS(-1230219000),TIMESTAMP_SECONDS(null)`
  - Spark 期望原文：`["2008-12-25 07:30:00\t1931-01-07 00:30:00\tNULL"]`
  - SR 实际：`["2008-12-25 07:30:00\tNULL\tNULL"]`
- `s42a timestampNTZ/timestamp-ansi:50`
  - 语句：`select TIMESTAMP_SECONDS(1230219000),TIMESTAMP_SECONDS(-1230219000),TIMESTAMP_SECONDS(null)`
  - Spark 期望原文：`["2008-12-25 07:30:00\t1931-01-07 00:30:00\tNULL"]`
  - SR 实际：`["2008-12-25 07:30:00\tNULL\tNULL"]`

全部位置：
- s35: timestampNTZ/timestamp-ansi: 17
- s42a: timestampNTZ/timestamp-ansi: 50

### P0-28 rows differ: 1969-12-31 16:00:00.123456 != 1969-12-31 16:00:00（2 条）

模式计数：s35=1，s42a=1

文件计数：`timestampNTZ/timestamp-ansi`=2

建议归类：P0 结果值不同：待逐类修复，若有意差异写已知差异

样本（每簇最多 3 条）：

- `s35 timestampNTZ/timestamp-ansi:26`
  - 语句：`select TIMESTAMP_SECONDS(0.1234567d), TIMESTAMP_SECONDS(FLOAT(0.1234567))`
  - Spark 期望原文：`["1969-12-31 16:00:00.123456\t1969-12-31 16:00:00.123456"]`
  - SR 实际：`["1969-12-31 16:00:00\t1969-12-31 16:00:00"]`
- `s42a timestampNTZ/timestamp-ansi:59`
  - 语句：`select TIMESTAMP_SECONDS(0.1234567d), TIMESTAMP_SECONDS(FLOAT(0.1234567))`
  - Spark 期望原文：`["1969-12-31 16:00:00.123456\t1969-12-31 16:00:00.123456"]`
  - SR 实际：`["1969-12-31 16:00:00\t1969-12-31 16:00:00"]`

全部位置：
- s35: timestampNTZ/timestamp-ansi: 26
- s42a: timestampNTZ/timestamp-ansi: 59

### P0-29 rows differ: 1969-12-31 16:00:01.23 != 1969-12-31 16:00:01（2 条）

模式计数：s35=1，s42a=1

文件计数：`timestampNTZ/timestamp-ansi`=2

建议归类：P0 结果值不同：待逐类修复，若有意差异写已知差异

样本（每簇最多 3 条）：

- `s35 timestampNTZ/timestamp-ansi:18`
  - 语句：`select TIMESTAMP_SECONDS(1.23), TIMESTAMP_SECONDS(1.23d), TIMESTAMP_SECONDS(FLOAT(1.23))`
  - Spark 期望原文：`["1969-12-31 16:00:01.23\t1969-12-31 16:00:01.23\t1969-12-31 16:00:01.23"]`
  - SR 实际：`["1969-12-31 16:00:01\t1969-12-31 16:00:01\t1969-12-31 16:00:01"]`
- `s42a timestampNTZ/timestamp-ansi:51`
  - 语句：`select TIMESTAMP_SECONDS(1.23), TIMESTAMP_SECONDS(1.23d), TIMESTAMP_SECONDS(FLOAT(1.23))`
  - Spark 期望原文：`["1969-12-31 16:00:01.23\t1969-12-31 16:00:01.23\t1969-12-31 16:00:01.23"]`
  - SR 实际：`["1969-12-31 16:00:01\t1969-12-31 16:00:01\t1969-12-31 16:00:01"]`

全部位置：
- s35: timestampNTZ/timestamp-ansi: 18
- s42a: timestampNTZ/timestamp-ansi: 51

### P0-30 rows differ: 2.0 != 2（2 条）

模式计数：s35=2

文件计数：`typeCoercion/native/widenSetOperationTypes`=2

建议归类：P0 浮点转字符串显示差异：P0 修

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/widenSetOperationTypes:89`
  - 语句：`SELECT cast(1 as string) FROM t UNION SELECT cast(2 as float) FROM t`
  - Spark 期望原文：`["1", "2.0"]`
  - SR 实际：`["1", "2"]`
- `s35 typeCoercion/native/widenSetOperationTypes:90`
  - 语句：`SELECT cast(1 as string) FROM t UNION SELECT cast(2 as double) FROM t`
  - Spark 期望原文：`["1", "2.0"]`
  - SR 实际：`["1", "2"]`

全部位置：
- s35: typeCoercion/native/widenSetOperationTypes: 89,90

### P0-31 rows differ: 2017-12-09 != 2017-12-09 00:00:00（2 条）

模式计数：s35=1，s42a=1

文件计数：`typeCoercion/native/dateTimeOperations`=2

建议归类：P0 DATE + INTERVAL 结果类型返回 TIMESTAMP 而非 DATE：P0 修

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/dateTimeOperations:39`
  - 语句：`select cast('2017-12-11 09:30:00' as date) - interval 2 day`
  - Spark 期望原文：`["2017-12-09"]`
  - SR 实际：`["2017-12-09 00:00:00"]`
- `s42a typeCoercion/native/dateTimeOperations:39`
  - 语句：`select cast('2017-12-11 09:30:00' as date) - interval 2 day`
  - Spark 期望原文：`["2017-12-09"]`
  - SR 实际：`["2017-12-09 00:00:00"]`

全部位置：
- s35: typeCoercion/native/dateTimeOperations: 39
- s42a: typeCoercion/native/dateTimeOperations: 39

### P0-32 rows differ: 2019-10-06 10:11:12.123 != 2019-10-06 03:11:12.123000（2 条）

模式计数：s35=1，s42a=1

文件计数：`timestampNTZ/timestamp-ansi`=2

建议归类：P0 结果值不同：待逐类修复，若有意差异写已知差异

样本（每簇最多 3 条）：

- `s35 timestampNTZ/timestamp-ansi:41`
  - 语句：`select to_timestamp('2019-10-06 10:11:12.123UTC', 'yyyy-MM-dd HH:mm:ss.SSSSSS[zzz]')`
  - Spark 期望原文：`["2019-10-06 10:11:12.123"]`
  - SR 实际：`["2019-10-06 03:11:12.123000"]`
- `s42a timestampNTZ/timestamp-ansi:74`
  - 语句：`select to_timestamp('2019-10-06 10:11:12.123UTC', 'yyyy-MM-dd HH:mm:ss.SSSSSS[zzz]')`
  - Spark 期望原文：`["2019-10-06 10:11:12.123"]`
  - SR 实际：`["2019-10-06 03:11:12.123000"]`

全部位置：
- s35: timestampNTZ/timestamp-ansi: 41
- s42a: timestampNTZ/timestamp-ansi: 74

### P0-33 rows differ: 2019-10-06 10:11:12.12345 != 2019-10-06 08:11:12.123450（2 条）

模式计数：s35=1，s42a=1

文件计数：`timestampNTZ/timestamp-ansi`=2

建议归类：P0 结果值不同：待逐类修复，若有意差异写已知差异

样本（每簇最多 3 条）：

- `s35 timestampNTZ/timestamp-ansi:43`
  - 语句：`select to_timestamp('2019-10-06 10:11:12.12345CST', 'yyyy-MM-dd HH:mm:ss.SSSSSS[zzz]')`
  - Spark 期望原文：`["2019-10-06 10:11:12.12345"]`
  - SR 实际：`["2019-10-06 08:11:12.123450"]`
- `s42a timestampNTZ/timestamp-ansi:76`
  - 语句：`select to_timestamp('2019-10-06 10:11:12.12345CST', 'yyyy-MM-dd HH:mm:ss.SSSSSS[zzz]')`
  - Spark 期望原文：`["2019-10-06 10:11:12.12345"]`
  - SR 实际：`["2019-10-06 08:11:12.123450"]`

全部位置：
- s35: timestampNTZ/timestamp-ansi: 43
- s42a: timestampNTZ/timestamp-ansi: 76

### P0-34 rows differ: 21 != 26（2 条）

模式计数：s35=1，s42a=1

文件计数：`typeCoercion/native/implicitTypeCasts`=2

建议归类：P0 隐式类型转换语义差异：P0 修

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/implicitTypeCasts:32`
  - 语句：`SELECT length(timestamp('1996-09-10 10:11:12.4')) FROM t`
  - Spark 期望原文：`["21"]`
  - SR 实际：`["26"]`
- `s42a typeCoercion/native/implicitTypeCasts:32`
  - 语句：`SELECT length(timestamp('1996-09-10 10:11:12.4')) FROM t`
  - Spark 期望原文：`["21"]`
  - SR 实际：`["26"]`

全部位置：
- s35: typeCoercion/native/implicitTypeCasts: 32
- s42a: typeCoercion/native/implicitTypeCasts: 32

### P0-35 rows differ: 56 != NULL（2 条）

模式计数：s35=1，s42a=1

文件计数：`charvarchar`=2

建议归类：P0 CHAR/VARCHAR 语义差异（补齐/截断/比较/编码），建议按 charvarchar 成组修或写已知差异

样本（每簇最多 3 条）：

- `s35 charvarchar:58`
  - 语句：`select bit_length(c7), bit_length(c8), bit_length(v), bit_length(s) from char_tbl4`
  - Spark 期望原文：`["56\t64\t16\t16", "56\t64\t16\t8", "56\t64\t32\t32", "56\t64\t40\t40", "56\t64\t40\t56", "56\t64\t48\t48", "56\t64\t48\t56", "NULL\tNULL\t8\tNULL", "NULL\tNULL\tNULL\tNULL"]`
  - SR 实际：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\t8\tNULL", "8\t8\t16\t8", "16\t16\t16\t16", "40\t40\t40\t40", "32\t32\t32\t32", "48\t48\t48\t48", "56\t56\t40\t56", "56\t56\t48\t56"]`
- `s42a charvarchar:60`
  - 语句：`select bit_length(c7), bit_length(c8), bit_length(v), bit_length(s) from char_tbl4`
  - Spark 期望原文：`["56\t64\t16\t16", "56\t64\t16\t8", "56\t64\t32\t32", "56\t64\t40\t40", "56\t64\t40\t56", "56\t64\t48\t48", "56\t64\t48\t56", "NULL\tNULL\t8\tNULL", "NULL\tNULL\tNULL\tNULL"]`
  - SR 实际：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\t8\tNULL", "8\t8\t16\t8", "16\t16\t16\t16", "40\t40\t40\t40", "32\t32\t32\t32", "48\t48\t48\t48", "56\t56\t40\t56", "56\t56\t48\t56"]`

全部位置：
- s35: charvarchar: 58
- s42a: charvarchar: 60

### P0-36 rows differ: Apache != NULL（2 条）

模式计数：s35=1，s42a=1

文件计数：`charvarchar`=2

建议归类：P0 CHAR/VARCHAR 语义差异（补齐/截断/比较/编码），建议按 charvarchar 成组修或写已知差异

样本（每簇最多 3 条）：

- `s35 charvarchar:70`
  - 语句：`select replace(c7, 'Net', 'Apache'), replace(c8, 'Net', 'Apache'), replace(v, 'Spark', 'Kyuubi'), replace(s, 'Net', 'Apache') from char_tbl4`
  - Spark 期望原文：`["Apache    \tApache     \tSpa  \tApache  ", "ApacheE   \tApacheE    \tSpar\tApacheE", "ApacheEa  \tApacheEa   \tKyuubi \tApacheEa ", "ApacheEas \tApacheEas  \tKyuubi\tApacheEas ", "ApacheEase\tApacheEase \tKyuubi-\tApacheEase", "N      \tN       \tN \tN", "NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tS\tNULL", "Ne     \tNe      \tSp\tNe"]`
  - SR 实际：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tS\tNULL", "N\tN\tN \tN", "Ne\tNe\tSp\tNe", "Apache  \tApache  \tSpa  \tApache  ", "ApacheE\tApacheE\tSpar\tApacheE", "ApacheEa \tApacheEa \tKyuubi \tApacheEa ", "ApacheEas \tApacheEas \tKyuubi\tApacheEas ", "ApacheEase\tApacheEase\tKyuubi-\tApacheEase"]`
- `s42a charvarchar:72`
  - 语句：`select replace(c7, 'Net', 'Apache'), replace(c8, 'Net', 'Apache'), replace(v, 'Spark', 'Kyuubi'), replace(s, 'Net', 'Apache') from char_tbl4`
  - Spark 期望原文：`["Apache    \tApache     \tSpa  \tApache  ", "ApacheE   \tApacheE    \tSpar\tApacheE", "ApacheEa  \tApacheEa   \tKyuubi \tApacheEa ", "ApacheEas \tApacheEas  \tKyuubi\tApacheEas ", "ApacheEase\tApacheEase \tKyuubi-\tApacheEase", "N      \tN       \tN \tN", "NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tS\tNULL", "Ne     \tNe      \tSp\tNe"]`
  - SR 实际：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tS\tNULL", "N\tN\tN \tN", "Ne\tNe\tSp\tNe", "Apache  \tApache  \tSpa  \tApache  ", "ApacheE\tApacheE\tSpar\tApacheE", "ApacheEa \tApacheEa \tKyuubi \tApacheEa ", "ApacheEas \tApacheEas \tKyuubi\tApacheEas ", "ApacheEase\tApacheEase\tKyuubi-\tApacheEase"]`

全部位置：
- s35: charvarchar: 70
- s42a: charvarchar: 72

### P0-37 rows differ: N |N != N|N（2 条）

模式计数：s35=1，s42a=1

文件计数：`charvarchar`=2

建议归类：P0 CHAR/VARCHAR 语义差异（补齐/截断/比较/编码），建议按 charvarchar 成组修或写已知差异

样本（每簇最多 3 条）：

- `s35 charvarchar:61`
  - 语句：`select concat_ws('|', c7, c8), concat_ws('|', c7, v), concat_ws('|', c7, s), concat_ws('|', v, s) from char_tbl4`
  - Spark 期望原文：`["\t\t\t", "\tS\t\tS", "N      |N       \tN      |N \tN      |N\tN |N", "Ne     |Ne      \tNe     |Sp\tNe     |Ne\tSp|Ne", "Net    |Net     \tNet    |Spa  \tNet    |Net  \tSpa  |Net  ", "NetE   |NetE    \tNetE   |Spar\tNetE   |NetE\tSpar|NetE", "NetEa  |NetEa   \tNetEa  |Spark \tNetEa  |NetEa \tSpark |NetEa ", "NetEas |NetEas  \tNetEas |Spark\tNetEas |NetEas \tSpark|NetEas ", "NetEase|NetEase \tNetEase|Spark-\tNetEase|NetEase\tSpark-|NetEase"]`
  - SR 实际：`["\t\t\t", "\tS\t\tS", "N|N\tN|N \tN|N\tN |N", "Ne|Ne\tNe|Sp\tNe|Ne\tSp|Ne", "Net  |Net  \tNet  |Spa  \tNet  |Net  \tSpa  |Net  ", "NetE|NetE\tNetE|Spar\tNetE|NetE\tSpar|NetE", "NetEa |NetEa \tNetEa |Spark \tNetEa |NetEa \tSpark |NetEa ", "NetEas |NetEas \tNetEas |Spark\tNetEas |NetEas \tSpark|NetEas ", "NetEase|NetEase\tNetEase|Spark-\tNetEase|NetEase\tSpark-|NetEase"]`
- `s42a charvarchar:63`
  - 语句：`select concat_ws('|', c7, c8), concat_ws('|', c7, v), concat_ws('|', c7, s), concat_ws('|', v, s) from char_tbl4`
  - Spark 期望原文：`["\t\t\t", "\tS\t\tS", "N      |N       \tN      |N \tN      |N\tN |N", "Ne     |Ne      \tNe     |Sp\tNe     |Ne\tSp|Ne", "Net    |Net     \tNet    |Spa  \tNet    |Net  \tSpa  |Net  ", "NetE   |NetE    \tNetE   |Spar\tNetE   |NetE\tSpar|NetE", "NetEa  |NetEa   \tNetEa  |Spark \tNetEa  |NetEa \tSpark |NetEa ", "NetEas |NetEas  \tNetEas |Spark\tNetEas |NetEas \tSpark|NetEas ", "NetEase|NetEase \tNetEase|Spark-\tNetEase|NetEase\tSpark-|NetEase"]`
  - SR 实际：`["\t\t\t", "\tS\t\tS", "N|N\tN|N \tN|N\tN |N", "Ne|Ne\tNe|Sp\tNe|Ne\tSp|Ne", "Net  |Net  \tNet  |Spa  \tNet  |Net  \tSpa  |Net  ", "NetE|NetE\tNetE|Spar\tNetE|NetE\tSpar|NetE", "NetEa |NetEa \tNetEa |Spark \tNetEa |NetEa \tSpark |NetEa ", "NetEas |NetEas \tNetEas |Spark\tNetEas |NetEas \tSpark|NetEas ", "NetEase|NetEase\tNetEase|Spark-\tNetEase|NetEase\tSpark-|NetEase"]`

全部位置：
- s35: charvarchar: 61
- s42a: charvarchar: 63

### P0-38 rows differ: NULL != （2 条）

模式计数：s35=1，s42a=1

文件计数：`typeCoercion/native/stringCastAndExpressions`=2

建议归类：P0 结果值不同：待逐类修复，若有意差异写已知差异

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/stringCastAndExpressions:27`
  - 语句：`select unhex('-123')`
  - Spark 期望原文：`["NULL"]`
  - SR 实际：`[""]`
- `s42a typeCoercion/native/stringCastAndExpressions:27`
  - 语句：`select unhex('-123')`
  - Spark 期望原文：`["NULL"]`
  - SR 实际：`[""]`

全部位置：
- s35: typeCoercion/native/stringCastAndExpressions: 27
- s42a: typeCoercion/native/stringCastAndExpressions: 27

### P0-39 rows differ: NetEa != NetEa（2 条）

模式计数：s35=1，s42a=1

文件计数：`charvarchar`=2

建议归类：P0 CHAR/VARCHAR 语义差异（补齐/截断/比较/编码），建议按 charvarchar 成组修或写已知差异

样本（每簇最多 3 条）：

- `s35 charvarchar:53`
  - 语句：`select c7, c8, v, s from char_tbl4 where v = 'Spark '`
  - Spark 期望原文：`["NetEa  \tNetEa   \tSpark \tNetEa"]`
  - SR 实际：`["NetEa \tNetEa \tSpark \tNetEa "]`
- `s42a charvarchar:55`
  - 语句：`select c7, c8, v, s from char_tbl4 where v = 'Spark '`
  - Spark 期望原文：`["NetEa  \tNetEa   \tSpark \tNetEa"]`
  - SR 实际：`["NetEa \tNetEa \tSpark \tNetEa "]`

全部位置：
- s35: charvarchar: 53
- s42a: charvarchar: 55

### P0-40 rows differ: NetEas != N（2 条）

模式计数：s35=1，s42a=1

文件计数：`charvarchar`=2

建议归类：P0 CHAR/VARCHAR 语义差异（补齐/截断/比较/编码），建议按 charvarchar 成组修或写已知差异

样本（每簇最多 3 条）：

- `s35 charvarchar:51`
  - 语句：`select c7, c8, v, s from char_tbl4 where c7 = s`
  - Spark 期望原文：`["NetEas \tNetEas  \tSpark\tNetEas ", "NetEase\tNetEase \tSpark-\tNetEase"]`
  - SR 实际：`["N\tN\tN \tN", "Ne\tNe\tSp\tNe", "Net  \tNet  \tSpa  \tNet  ", "NetE\tNetE\tSpar\tNetE", "NetEa \tNetEa \tSpark \tNetEa ", "NetEas \tNetEas \tSpark\tNetEas ", "NetEase\tNetEase\tSpark-\tNetEase"]`
- `s42a charvarchar:53`
  - 语句：`select c7, c8, v, s from char_tbl4 where c7 = s`
  - Spark 期望原文：`["NetEas \tNetEas  \tSpark\tNetEas ", "NetEase\tNetEase \tSpark-\tNetEase"]`
  - SR 实际：`["N\tN\tN \tN", "Ne\tNe\tSp\tNe", "Net  \tNet  \tSpa  \tNet  ", "NetE\tNetE\tSpar\tNetE", "NetEa \tNetEa \tSpark \tNetEa ", "NetEas \tNetEas \tSpark\tNetEas ", "NetEase\tNetEase\tSpark-\tNetEase"]`

全部位置：
- s35: charvarchar: 51
- s42a: charvarchar: 53

### P0-41 rows differ: Spark != S"par"k（2 条）

模式计数：s42a=1，s42=1

文件计数：`literals`=2

建议归类：P0 字面量解析/转义语义差异：P0 修

样本（每簇最多 3 条）：

- `s42a literals:59`
  - 语句：`SELECT "S""par""k" AS c1, "S\"par\"k" AS c2, 'S""par""k' AS c3`
  - Spark 期望原文：`["Spark\tS\"par\"k\tS\"\"par\"\"k"]`
  - SR 实际：`["S\"par\"k\tS\"par\"k\tS\"\"par\"\"k"]`
- `s42 literals:59`
  - 语句：`SELECT "S""par""k" AS c1, "S\"par\"k" AS c2, 'S""par""k' AS c3`
  - Spark 期望原文：`["Spark\tS\"par\"k\tS\"\"par\"\"k"]`
  - SR 实际：`["S\"par\"k\tS\"par\"k\tS\"\"par\"\"k"]`

全部位置：
- s42a: literals: 59
- s42: literals: 59

### P0-42 rows differ: Spark != S'par'k（2 条）

模式计数：s42a=1，s42=1

文件计数：`literals`=2

建议归类：P0 字面量解析/转义语义差异：P0 修

样本（每簇最多 3 条）：

- `s42a literals:60`
  - 语句：`SELECT 'S''par''k' AS c1, 'S\'par\'k' AS c2, "S''par''k" AS c3`
  - Spark 期望原文：`["Spark\tS'par'k\tS''par''k"]`
  - SR 实际：`["S'par'k\tS'par'k\tS''par''k"]`
- `s42 literals:60`
  - 语句：`SELECT 'S''par''k' AS c1, 'S\'par\'k' AS c2, "S''par''k" AS c3`
  - Spark 期望原文：`["Spark\tS'par'k\tS''par''k"]`
  - SR 实际：`["S'par'k\tS'par'k\tS''par''k"]`

全部位置：
- s42a: literals: 60
- s42: literals: 60

### P0-43 rows differ: TiAgICAgIA== != Tg==（2 条）

模式计数：s35=1，s42a=1

文件计数：`charvarchar`=2

建议归类：P0 CHAR/VARCHAR 语义差异（补齐/截断/比较/编码），建议按 charvarchar 成组修或写已知差异

样本（每簇最多 3 条）：

- `s35 charvarchar:57`
  - 语句：`select base64(c7), base64(c8), base64(v), ascii(s) from char_tbl4`
  - Spark 期望原文：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tUw==\tNULL", "TiAgICAgIA==\tTiAgICAgICA=\tTiA=\t78", "TmUgICAgIA==\tTmUgICAgICA=\tU3A=\t78", "TmV0ICAgIA==\tTmV0ICAgICA=\tU3BhICA=\t78", "TmV0RSAgIA==\tTmV0RSAgICA=\tU3Bhcg==\t78", "TmV0RWEgIA==\tTmV0RWEgICA=\tU3Bhcmsg\t78", "TmV0RWFzIA==\tTmV0RWFzICA=\tU3Bhcms=\t78", "TmV0RWFzZQ==\tTmV0RWFzZSA=\tU3Bhcmst\t78"]`
  - SR 实际：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tUw==\tNULL", "Tg==\tTg==\tTiA=\t78", "TmU=\tTmU=\tU3A=\t78", "TmV0ICA=\tTmV0ICA=\tU3BhICA=\t78", "TmV0RQ==\tTmV0RQ==\tU3Bhcg==\t78", "TmV0RWEg\tTmV0RWEg\tU3Bhcmsg\t78", "TmV0RWFzIA==\tTmV0RWFzIA==\tU3Bhcms=\t78", "TmV0RWFzZQ==\tTmV0RWFzZQ==\tU3Bhcmst\t78"]`
- `s42a charvarchar:59`
  - 语句：`select base64(c7), base64(c8), base64(v), ascii(s) from char_tbl4`
  - Spark 期望原文：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tUw==\tNULL", "TiAgICAgIA==\tTiAgICAgICA=\tTiA=\t78", "TmUgICAgIA==\tTmUgICAgICA=\tU3A=\t78", "TmV0ICAgIA==\tTmV0ICAgICA=\tU3BhICA=\t78", "TmV0RSAgIA==\tTmV0RSAgICA=\tU3Bhcg==\t78", "TmV0RWEgIA==\tTmV0RWEgICA=\tU3Bhcmsg\t78", "TmV0RWFzIA==\tTmV0RWFzICA=\tU3Bhcms=\t78", "TmV0RWFzZQ==\tTmV0RWFzZSA=\tU3Bhcmst\t78"]`
  - SR 实际：`["NULL\tNULL\tNULL\tNULL", "NULL\tNULL\tUw==\tNULL", "Tg==\tTg==\tTiA=\t78", "TmU=\tTmU=\tU3A=\t78", "TmV0ICA=\tTmV0ICA=\tU3BhICA=\t78", "TmV0RQ==\tTmV0RQ==\tU3Bhcg==\t78", "TmV0RWEg\tTmV0RWEg\tU3Bhcmsg\t78", "TmV0RWFzIA==\tTmV0RWFzIA==\tU3Bhcms=\t78", "TmV0RWFzZQ==\tTmV0RWFzZQ==\tU3Bhcmst\t78"]`

全部位置：
- s35: charvarchar: 57
- s42a: charvarchar: 59

### P0-44 rows differ: false != 0（2 条）

模式计数：s35=1，s42a=1

文件计数：`charvarchar`=2

建议归类：P0 布尔/比较结果值不同：类型提升或比较语义差异，建议修（二元比较、IN、二元运算）

样本（每簇最多 3 条）：

- `s35 charvarchar:63`
  - 语句：`select like(c7, 'Ne     _'), like(c8, 'Ne     _') from char_tbl4`
  - Spark 期望原文：`["NULL\tNULL", "NULL\tNULL", "false\tfalse", "false\tfalse", "false\tfalse", "false\tfalse", "false\tfalse", "false\tfalse", "false\ttrue"]`
  - SR 实际：`["NULL\tNULL", "NULL\tNULL", "0\t0", "0\t0", "0\t0", "0\t0", "0\t0", "0\t0", "0\t0"]`
- `s42a charvarchar:65`
  - 语句：`select like(c7, 'Ne     _'), like(c8, 'Ne     _') from char_tbl4`
  - Spark 期望原文：`["NULL\tNULL", "NULL\tNULL", "false\tfalse", "false\tfalse", "false\tfalse", "false\tfalse", "false\tfalse", "false\tfalse", "false\ttrue"]`
  - SR 实际：`["NULL\tNULL", "NULL\tNULL", "0\t0", "0\t0", "0\t0", "0\t0", "0\t0", "0\t0", "0\t0"]`

全部位置：
- s35: charvarchar: 63
- s42a: charvarchar: 65

### P0-45 rows differ: rows 1 != 0（2 条）

模式计数：s35=1，s42a=1

文件计数：`charvarchar`=2

建议归类：P0 CHAR/VARCHAR 语义差异（补齐/截断/比较/编码），建议按 charvarchar 成组修或写已知差异

样本（每簇最多 3 条）：

- `s35 charvarchar:52`
  - 语句：`select c7, c8, v, s from char_tbl4 where c7 = 'NetEase               '`
  - Spark 期望原文：`["NetEase\tNetEase \tSpark-\tNetEase"]`
  - SR 实际：`[]`
- `s42a charvarchar:54`
  - 语句：`select c7, c8, v, s from char_tbl4 where c7 = 'NetEase               '`
  - Spark 期望原文：`["NetEase\tNetEase \tSpark-\tNetEase"]`
  - SR 实际：`[]`

全部位置：
- s35: charvarchar: 52
- s42a: charvarchar: 54

### P0-46 rows differ: true != 1（2 条）

模式计数：s35=1，s42a=1

文件计数：`charvarchar`=2

建议归类：P0 布尔/比较结果值不同：类型提升或比较语义差异，建议修（二元比较、IN、二元运算）

样本（每簇最多 3 条）：

- `s35 charvarchar:65`
  - 语句：`select c7 = c8, upper(c7) = upper(c8), lower(c7) = lower(c8) from char_tbl4 where s = 'NetEase'`
  - Spark 期望原文：`["true\tfalse\tfalse"]`
  - SR 实际：`["1\t1\t1"]`
- `s42a charvarchar:67`
  - 语句：`select c7 = c8, upper(c7) = upper(c8), lower(c7) = lower(c8) from char_tbl4 where s = 'NetEase'`
  - Spark 期望原文：`["true\tfalse\tfalse"]`
  - SR 实际：`["1\t1\t1"]`

全部位置：
- s35: charvarchar: 65
- s42a: charvarchar: 67

### P0-47 rows differ: true, false != 1, 0（2 条）

模式计数：s35=1，s42a=1

文件计数：`typeCoercion/native/arrayJoin`=2

建议归类：P0 布尔/比较结果值不同：类型提升或比较语义差异，建议修（二元比较、IN、二元运算）

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/arrayJoin:0`
  - 语句：`SELECT array_join(array(true, false), ', ')`
  - Spark 期望原文：`["true, false"]`
  - SR 实际：`["1, 0"]`
- `s42a typeCoercion/native/arrayJoin:0`
  - 语句：`SELECT array_join(array(true, false), ', ')`
  - Spark 期望原文：`["true, false"]`
  - SR 实际：`["1, 0"]`

全部位置：
- s35: typeCoercion/native/arrayJoin: 0
- s42a: typeCoercion/native/arrayJoin: 0

### P0-48 rows differ: [9.223372036854776E18,9.2233 != [9.223372036854776e+18,9.223（1 条）

模式计数：s35=1

文件计数：`typeCoercion/native/concat`=1

建议归类：P0 结果值不同：待逐类修复，若有意差异写已知差异

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/concat:13`
  - 语句：`SELECT     (tinyint_array1 || smallint_array2) ts_array,     (smallint_array1 || int_array2) si_array,     (int_array1 || bigint_array2) ib_array,     (bigint_array1 || decimal_array2) bd_array,     (decimal_array1 || double_array2) dd_array,     (double_array1 || float_array2) df_array,     (string_array1 || data_array2) std_array,     (timestamp_array1 || string_array2) tst_array,     (string_array1 || int_array2) sti_array FROM various_arrays`
  - Spark 期望原文：`["[2,1,3,4]\t[2,1,3,4]\t[2,1,3,4]\t[2,1,9223372036854775808,9223372036854775809]\t[9.223372036854776E18,9.223372036854776E18,3.0,4.0]\t[2.0,1.0,3.0,4.0]\t[\"a\",\"b\",\"2016-03-12\",\"2016-03-11\"]\t[\"2016-11-15 20:54:00\",\"2016-11-12 20:54:00\",\"c\",\"d\"]\t[\"a\",\"b\",\"3\",\"4\"]"]`
  - SR 实际：`["[2,1,3,4]\t[2,1,3,4]\t[2,1,3,4]\t[2,1,9223372036854775808,9223372036854775809]\t[9.223372036854776e+18,9.223372036854776e+18,3,4]\t[2,1,3,4]\t[\"a\",\"b\",\"2016-03-12\",\"2016-03-11\"]\t[\"2016-11-15 20:54:00\",\"2016-11-12 20:54:00\",\"c\",\"d\"]\t[\"a\",\"b\",\"3\",\"4\"]"]`

全部位置：
- s35: typeCoercion/native/concat: 13

## 2. P1 该报错却执行（按 Spark 错误类聚类）

共 648 条，13 簇。每簇列 3 条样本；全部位置见簇尾。

### P1-01 spark error: DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES（272 条）

模式计数：s35=144，s42a=128

文件计数：`typeCoercion/native/booleanEquality`=32，`typeCoercion/native/decimalPrecision`=240

建议归类：P1 类型检查缺失：对标 Spark 二元运算类型检查（decimalPrecision / booleanEquality 成组）

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/booleanEquality:11`
  - 语句：`SELECT true = cast('2017-12-11 09:30:00.0' as timestamp) FROM t`
  - Spark 期望原文：`"ERROR DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES"`
  - SR 实际：`["0"]`
- `s35 typeCoercion/native/booleanEquality:12`
  - 语句：`SELECT true = cast('2017-12-11 09:30:00' as date) FROM t`
  - Spark 期望原文：`"ERROR DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES"`
  - SR 实际：`["0"]`
- `s35 typeCoercion/native/booleanEquality:23`
  - 语句：`SELECT true <=> cast('2017-12-11 09:30:00.0' as timestamp) FROM t`
  - Spark 期望原文：`"ERROR DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES"`
  - SR 实际：`["0"]`

全部位置：
- s35: typeCoercion/native/booleanEquality: 11,12,23,24,35,36,47,48,59,60,71,72,83,84,95,96, typeCoercion/native/decimalPrecision: 561,562,563,564,565,566,567,568,609,610,611,612,613,614,615,616,649,650,651,652,653,654,655,656,697,698,699,700,701,702,703,704,737,738,739,740,741,742,743,744,781,782,783,784,785,786,787,788,789,790,791,792,825,826,827,828,829,830,831,832,869,870,871,872,873,874,875,876,877,878,879,880,913,914,915,916,917,918,919,920,957,958,959,960,961,962,963,964,965,966,967,968,1001,1002,1003,1004,1005,1006,1007,1008,1045,1046,1047,1048,1049,1050,1051,1052,1053,1054,1055,1056,1089,1090,1091,1092,1093,1094,1095,1096,1137,1138,1139,1140,1141,1142,1143,1144
- s42a: typeCoercion/native/booleanEquality: 11,12,23,24,35,36,47,48,59,60,71,72,83,84,95,96, typeCoercion/native/decimalPrecision: 561,562,563,564,565,566,567,568,609,610,611,612,613,614,615,616,649,650,651,652,653,654,655,656,697,698,699,700,701,702,703,704,737,738,739,740,741,742,743,744,785,786,787,788,789,790,791,792,825,826,827,828,829,830,831,832,873,874,875,876,877,878,879,880,913,914,915,916,917,918,919,920,961,962,963,964,965,966,967,968,1001,1002,1003,1004,1005,1006,1007,1008,1049,1050,1051,1052,1053,1054,1055,1056,1089,1090,1091,1092,1093,1094,1095,1096,1137,1138,1139,1140,1141,1142,1143,1144

### P1-02 spark error: DATATYPE_MISMATCH.DATA_DIFF_TYPES（179 条）

模式计数：s35=90，s42a=89

文件计数：`typeCoercion/native/inConversion`=179

建议归类：P1 IN 列表类型兼容检查缺失（inConversion 成组）

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/inConversion:10`
  - 语句：`SELECT cast(1 as tinyint) in (cast(1 as boolean)) FROM t`
  - Spark 期望原文：`"ERROR DATATYPE_MISMATCH.DATA_DIFF_TYPES"`
  - SR 实际：`["1"]`
- `s35 typeCoercion/native/inConversion:11`
  - 语句：`SELECT cast(1 as tinyint) in (cast('2017-12-11 09:30:00.0' as timestamp)) FROM t`
  - Spark 期望原文：`"ERROR DATATYPE_MISMATCH.DATA_DIFF_TYPES"`
  - SR 实际：`["0"]`
- `s35 typeCoercion/native/inConversion:12`
  - 语句：`SELECT cast(1 as tinyint) in (cast('2017-12-11 09:30:00' as date)) FROM t`
  - Spark 期望原文：`"ERROR DATATYPE_MISMATCH.DATA_DIFF_TYPES"`
  - SR 实际：`["0"]`

全部位置：
- s35: typeCoercion/native/inConversion: 10,11,12,22,23,24,34,35,36,46,47,48,58,59,60,70,71,72,82,83,84,94,109,110,111,112,113,114,115,116,119,120,121,122,123,124,125,126,127,130,133,134,135,136,137,138,139,142,154,155,156,166,167,168,178,179,180,190,191,192,202,203,204,214,215,216,238,253,254,255,256,257,258,260,263,264,265,266,267,268,269,270,274,277,278,279,280,281,282,286
- s42a: typeCoercion/native/inConversion: 10,11,12,22,23,24,34,35,36,46,47,48,58,59,60,70,71,72,82,83,84,109,110,111,112,113,114,119,120,121,122,123,124,125,126,127,130,133,134,135,136,137,138,139,142,154,155,156,166,167,168,178,179,180,190,191,192,202,203,204,214,215,216,227,228,253,254,255,256,257,258,263,264,265,266,267,268,269,270,271,274,277,278,279,280,281,282,283,286

### P1-03 spark error: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE（62 条）

模式计数：s35=26，s42a=26，s35a=5，s42=5

文件计数：`literals`=20，`typeCoercion/native/dateTimeOperations`=42

建议归类：P1 一元/算术/日期时间输入类型检查缺失（literals / dateTimeOperations）

样本（每簇最多 3 条）：

- `s35 literals:44`
  - 语句：`select +date '1999-01-01'`
  - Spark 期望原文：`"ERROR DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE"`
  - SR 实际：`["1999-01-01"]`
- `s35 literals:45`
  - 语句：`select +timestamp '1999-01-01'`
  - Spark 期望原文：`"ERROR DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE"`
  - SR 实际：`["1999-01-01 00:00:00"]`
- `s35 literals:47`
  - 语句：`select +map(1, 2)`
  - Spark 期望原文：`"ERROR DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE"`
  - SR 实际：`["{1:2}"]`

全部位置：
- s35: literals: 44,45,47,48,49, typeCoercion/native/dateTimeOperations: 1,2,3,4,5,6,11,14,15,16,17,18,19,24,27,28,29,30,31,32,37
- s42a: literals: 44,45,47,48,49, typeCoercion/native/dateTimeOperations: 1,2,3,4,5,6,11,14,15,16,17,18,19,24,27,28,29,30,31,32,37
- s35a: literals: 44,45,47,48,49
- s42: literals: 44,45,47,48,49

### P1-04 spark error: INCOMPATIBLE_COLUMN_TYPE（56 条）

模式计数：s35=30，s42a=26

文件计数：`typeCoercion/native/widenSetOperationTypes`=56

建议归类：P1 集合运算公共类型兼容检查缺失（widenSetOperationTypes）

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/widenSetOperationTypes:10`
  - 语句：`SELECT cast(1 as tinyint) FROM t UNION SELECT cast(2 as boolean) FROM t`
  - Spark 期望原文：`"ERROR INCOMPATIBLE_COLUMN_TYPE"`
  - SR 实际：`["1", "2"]`
- `s35 typeCoercion/native/widenSetOperationTypes:22`
  - 语句：`SELECT cast(1 as smallint) FROM t UNION SELECT cast(2 as boolean) FROM t`
  - Spark 期望原文：`"ERROR INCOMPATIBLE_COLUMN_TYPE"`
  - SR 实际：`["1"]`
- `s35 typeCoercion/native/widenSetOperationTypes:34`
  - 语句：`SELECT cast(1 as int) FROM t UNION SELECT cast(2 as boolean) FROM t`
  - Spark 期望原文：`"ERROR INCOMPATIBLE_COLUMN_TYPE"`
  - SR 实际：`["1"]`

全部位置：
- s35: typeCoercion/native/widenSetOperationTypes: 10,22,34,36,46,47,48,58,70,71,82,83,84,93,94,104,109,110,111,112,113,114,115,116,124,126,127,135,136,139
- s42a: typeCoercion/native/widenSetOperationTypes: 10,22,34,36,46,47,48,58,70,71,82,83,84,109,110,111,112,113,114,115,124,126,127,135,136,139

### P1-05 spark error: CONVERSION_INVALID_INPUT（36 条）

模式计数：s35=9，s42a=9，s35a=9，s42=9

文件计数：`string-functions`=36

建议归类：P1 to_binary / base64 / hex 严格校验缺失（string-functions）

样本（每簇最多 3 条）：

- `s35 string-functions:144`
  - 语句：`select to_binary(' ab cdef= = ', 'base64')`
  - Spark 期望原文：`"ERROR CONVERSION_INVALID_INPUT"`
  - SR 实际：`["i�\u001dy"]`
- `s35 string-functions:146`
  - 语句：`select to_binary('a', 'base64')`
  - Spark 期望原文：`"ERROR CONVERSION_INVALID_INPUT"`
  - SR 实际：`[""]`
- `s35 string-functions:147`
  - 语句：`select to_binary('a?', 'base64')`
  - Spark 期望原文：`"ERROR CONVERSION_INVALID_INPUT"`
  - SR 实际：`["NULL"]`

全部位置：
- s35: string-functions: 144,146,147,148,149,150,151,163,164
- s42a: string-functions: 186,188,189,190,191,192,193,205,206
- s35a: string-functions: 144,146,147,148,149,150,151,163,164
- s42: string-functions: 186,188,189,190,191,192,193,205,206

### P1-06 spark error: CAST_INVALID_INPUT（22 条）

模式计数：s42a=16，s35a=6

文件计数：`cast`=4，`string-functions`=8，`typeCoercion/native/concat`=1，`typeCoercion/native/stringCastAndExpressions`=4，`typeCoercion/native/widenSetOperationTypes`=5

建议归类：P1 CAST 严格性检查缺失（含 K：集合运算/字符串转数值；cast / string-functions / widenSetOperationTypes）

样本（每簇最多 3 条）：

- `s42a cast:70`
  - 语句：`select cast(cast('inf' as double) as timestamp)`
  - Spark 期望原文：`"ERROR CAST_INVALID_INPUT"`
  - SR 实际：`["NULL"]`
- `s42a cast:71`
  - 语句：`select cast(cast('inf' as float) as timestamp)`
  - Spark 期望原文：`"ERROR CAST_INVALID_INPUT"`
  - SR 实际：`["NULL"]`
- `s42a string-functions:9`
  - 语句：`select left("abcd", -2), left("abcd", 0), left("abcd", 'a')`
  - Spark 期望原文：`"ERROR CAST_INVALID_INPUT"`
  - SR 实际：`["\t\tNULL"]`

全部位置：
- s42a: cast: 70,71, string-functions: 9,12,63,64, typeCoercion/native/concat: 13, typeCoercion/native/stringCastAndExpressions: 21,23,25,28, typeCoercion/native/widenSetOperationTypes: 95,96,116,128,140
- s35a: cast: 70,71, string-functions: 9,12,55,56

### P1-07 spark error: DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION（6 条）

模式计数：s35=1，s42a=2，s35a=1，s42=2

文件计数：`literals`=6

建议归类：P1 字面量精度/范围检查缺失（literals）

样本（每簇最多 3 条）：

- `s35 literals:16`
  - 语句：`select 1234567890123456789012345678901234567890.0`
  - Spark 期望原文：`"ERROR DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION"`
  - SR 实际：`["1.2345678901234568e39"]`
- `s42a literals:16`
  - 语句：`select 1234567890123456789012345678901234567890.0`
  - Spark 期望原文：`"ERROR DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION"`
  - SR 实际：`["1.2345678901234568e39"]`
- `s42a literals:40`
  - 语句：`select 1.20E-38BD`
  - Spark 期望原文：`"ERROR DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION"`
  - SR 实际：`["0.0000000000000000000000000000000000000120"]`

全部位置：
- s35: literals: 16
- s42a: literals: 16,40
- s35a: literals: 16
- s42: literals: 16,40

### P1-08 spark error: INVALID_NUMERIC_LITERAL_RANGE（4 条）

模式计数：s35=1，s42a=1，s35a=1，s42=1

文件计数：`literals`=4

建议归类：P1 字面量精度/范围检查缺失（literals）

样本（每簇最多 3 条）：

- `s35 literals:19`
  - 语句：`select -3.4028235E39f`
  - Spark 期望原文：`"ERROR INVALID_NUMERIC_LITERAL_RANGE"`
  - SR 实际：`["-Infinity"]`
- `s42a literals:19`
  - 语句：`select -3.4028235E39f`
  - Spark 期望原文：`"ERROR INVALID_NUMERIC_LITERAL_RANGE"`
  - SR 实际：`["-Infinity"]`
- `s35a literals:19`
  - 语句：`select -3.4028235E39f`
  - Spark 期望原文：`"ERROR INVALID_NUMERIC_LITERAL_RANGE"`
  - SR 实际：`["-Infinity"]`

全部位置：
- s35: literals: 19
- s42a: literals: 19
- s35a: literals: 19
- s42: literals: 19

### P1-09 spark error: long overflow（4 条）

模式计数：s35=2，s42a=2

文件计数：`timestampNTZ/timestamp-ansi`=4

建议归类：P1 timestamp_seconds 参数检查缺失（timestamp-ansi，可归 R3）

样本（每簇最多 3 条）：

- `s35 timestampNTZ/timestamp-ansi:21`
  - 语句：`select TIMESTAMP_SECONDS(1230219000123123)`
  - Spark 期望原文：`"ERROR long overflow"`
  - SR 实际：`["NULL"]`
- `s35 timestampNTZ/timestamp-ansi:22`
  - 语句：`select TIMESTAMP_SECONDS(-1230219000123123)`
  - Spark 期望原文：`"ERROR long overflow"`
  - SR 实际：`["NULL"]`
- `s42a timestampNTZ/timestamp-ansi:54`
  - 语句：`select TIMESTAMP_SECONDS(1230219000123123)`
  - Spark 期望原文：`"ERROR long overflow"`
  - SR 实际：`["NULL"]`

全部位置：
- s35: timestampNTZ/timestamp-ansi: 21,22
- s42a: timestampNTZ/timestamp-ansi: 54,55

### P1-10 spark error: DATATYPE_MISMATCH.CAST_WITHOUT_SUGGESTION（2 条）

模式计数：s35=1，s42a=1

文件计数：`typeCoercion/native/stringCastAndExpressions`=2

建议归类：P1 不支持的 CAST 目标类型未报错（stringCastAndExpressions）

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/stringCastAndExpressions:12`
  - 语句：`select cast(a as array<string>) from t`
  - Spark 期望原文：`"ERROR DATATYPE_MISMATCH.CAST_WITHOUT_SUGGESTION"`
  - SR 实际：`["NULL"]`
- `s42a typeCoercion/native/stringCastAndExpressions:12`
  - 语句：`select cast(a as array<string>) from t`
  - Spark 期望原文：`"ERROR DATATYPE_MISMATCH.CAST_WITHOUT_SUGGESTION"`
  - SR 实际：`["NULL"]`

全部位置：
- s35: typeCoercion/native/stringCastAndExpressions: 12
- s42a: typeCoercion/native/stringCastAndExpressions: 12

### P1-11 spark error: Rounding necessary（2 条）

模式计数：s35=1，s42a=1

文件计数：`timestampNTZ/timestamp-ansi`=2

建议归类：P1 timestamp_seconds 参数检查缺失（timestamp-ansi，可归 R3）

样本（每簇最多 3 条）：

- `s35 timestampNTZ/timestamp-ansi:25`
  - 语句：`select TIMESTAMP_SECONDS(0.1234567)`
  - Spark 期望原文：`"ERROR Rounding necessary"`
  - SR 实际：`["1969-12-31 16:00:00"]`
- `s42a timestampNTZ/timestamp-ansi:58`
  - 语句：`select TIMESTAMP_SECONDS(0.1234567)`
  - Spark 期望原文：`"ERROR Rounding necessary"`
  - SR 实际：`["1969-12-31 16:00:00"]`

全部位置：
- s35: timestampNTZ/timestamp-ansi: 25
- s42a: timestampNTZ/timestamp-ansi: 58

### P1-12 spark error: _LEGACY_ERROR_TEMP_0061（2 条）

模式计数：s35=1，s35a=1

文件计数：`literals`=2

建议归类：P1 字面量解析错误类（literals）

样本（每簇最多 3 条）：

- `s35 literals:40`
  - 语句：`select 1.20E-38BD`
  - Spark 期望原文：`"ERROR _LEGACY_ERROR_TEMP_0061"`
  - SR 实际：`["0.0000000000000000000000000000000000000120"]`
- `s35a literals:40`
  - 语句：`select 1.20E-38BD`
  - Spark 期望原文：`"ERROR _LEGACY_ERROR_TEMP_0061"`
  - SR 实际：`["0.0000000000000000000000000000000000000120"]`

全部位置：
- s35: literals: 40
- s35a: literals: 40

### P1-13 spark error: DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE（1 条）

模式计数：s42a=1

文件计数：`typeCoercion/native/promoteStrings`=1

建议归类：P1 ANSI 下字符串算术类型检查（promoteStrings）

样本（每簇最多 3 条）：

- `s42a typeCoercion/native/promoteStrings:68`
  - 语句：`SELECT pmod('1', '1')                                        FROM t`
  - Spark 期望原文：`"ERROR DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE"`
  - SR 实际：`["0"]`

全部位置：
- s42a: typeCoercion/native/promoteStrings: 68

## 3. P2 方言报错而 Spark 有结果（按报错正文聚类）

共 118 条，20 簇。每簇列 3 条样本；全部位置见簇尾。

### P2-01 dialect error: Expressions in the PARTITION BY clause must not be constant: N (in count(*) OVER (PARTITION BY N ORD（40 条）

模式计数：s35=20，s42a=20

文件计数：`typeCoercion/native/windowFrameCoercion`=40

建议归类：P2 误报错：允许常量 PARTITION BY（建议修，windowFrameCoercion）

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/windowFrameCoercion:1`
  - 语句：`SELECT COUNT(*) OVER (PARTITION BY 1 ORDER BY cast(1 as tinyint)) FROM t`
  - Spark 期望原文：`["1"]`
  - SR 实际：`"ERROR Getting analyzing error at line 1, column 35. Detail message: Expressions in the PARTITION BY clause must not be constant: 1 (in count(*) OVER (PARTITION BY 1 ORDER BY 1 ASC))."`
- `s35 typeCoercion/native/windowFrameCoercion:2`
  - 语句：`SELECT COUNT(*) OVER (PARTITION BY 1 ORDER BY cast(1 as smallint)) FROM t`
  - Spark 期望原文：`["1"]`
  - SR 实际：`"ERROR Getting analyzing error at line 1, column 35. Detail message: Expressions in the PARTITION BY clause must not be constant: 1 (in count(*) OVER (PARTITION BY 1 ORDER BY 1 ASC))."`
- `s35 typeCoercion/native/windowFrameCoercion:3`
  - 语句：`SELECT COUNT(*) OVER (PARTITION BY 1 ORDER BY cast(1 as int)) FROM t`
  - Spark 期望原文：`["1"]`
  - SR 实际：`"ERROR Getting analyzing error at line 1, column 35. Detail message: Expressions in the PARTITION BY clause must not be constant: 1 (in count(*) OVER (PARTITION BY 1 ORDER BY CAST(coalesce(1) AS INT) ASC))."`

全部位置：
- s35: typeCoercion/native/windowFrameCoercion: 1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,24
- s42a: typeCoercion/native/windowFrameCoercion: 1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,24

### P2-02 dialect error: Unknown table ?.（27 条）

模式计数：s35=15，s42a=12

文件计数：`typeCoercion/native/mapZipWith`=24，`typeCoercion/native/mapconcat`=3

建议归类：P2 连带项：setup 建视图/表失败（map 键 ARRAY 不支持），建议 blocked 或 setup 失败 + unsupported 文档

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/mapZipWith:1`
  - 语句：`SELECT map_zip_with(tinyint_map, smallint_map, (k, v1, v2) -> struct(k, v1, v2)) m FROM various_maps`
  - Spark 期望原文：`["{2:{\"k\":2,\"v1\":1,\"v2\":1}}"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: Unknown table 'sqltest_replay_s35_typecoercion_native_mapzipwith.various_maps'."`
- `s35 typeCoercion/native/mapZipWith:2`
  - 语句：`SELECT map_zip_with(smallint_map, int_map, (k, v1, v2) -> struct(k, v1, v2)) m FROM various_maps`
  - Spark 期望原文：`["{2:{\"k\":2,\"v1\":1,\"v2\":1}}"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: Unknown table 'sqltest_replay_s35_typecoercion_native_mapzipwith.various_maps'."`
- `s35 typeCoercion/native/mapZipWith:3`
  - 语句：`SELECT map_zip_with(int_map, bigint_map, (k, v1, v2) -> struct(k, v1, v2)) m FROM various_maps`
  - Spark 期望原文：`["{2:{\"k\":2,\"v1\":1,\"v2\":1}}"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: Unknown table 'sqltest_replay_s35_typecoercion_native_mapzipwith.various_maps'."`

全部位置：
- s35: typeCoercion/native/mapZipWith: 1,2,3,4,6,7,9,10,11,12,13,14,15, typeCoercion/native/mapconcat: 1,2
- s42a: typeCoercion/native/mapZipWith: 1,2,3,4,5,6,7,8,9,14,15, typeCoercion/native/mapconcat: 1

### P2-03 dialect error: ERROR VectorizedInPredicate value not const backend [id=N] [（11 条）

模式计数：s35=11

文件计数：`typeCoercion/native/inConversion`=11

建议归类：P2 待查：向量化 IN 谓词与 DECIMAL 常量（原生/改写）；建议修复或改写

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/inConversion:151`
  - 语句：`SELECT cast(1 as tinyint) in (cast(1 as tinyint), cast(1 as decimal(10, 0))) FROM t`
  - Spark 期望原文：`["true"]`
  - SR 实际：`"ERROR VectorizedInPredicate value not const backend [id=10001] ["`
- `s35 typeCoercion/native/inConversion:163`
  - 语句：`SELECT cast(1 as smallint) in (cast(1 as smallint), cast(1 as decimal(10, 0))) FROM t`
  - Spark 期望原文：`["true"]`
  - SR 实际：`"ERROR VectorizedInPredicate value not const backend [id=10001] ["`
- `s35 typeCoercion/native/inConversion:175`
  - 语句：`SELECT cast(1 as int) in (cast(1 as int), cast(1 as decimal(10, 0))) FROM t`
  - Spark 期望原文：`["true"]`
  - SR 实际：`"ERROR VectorizedInPredicate value not const backend [id=10001] ["`

全部位置：
- s35: typeCoercion/native/inConversion: 151,163,175,187,217,218,219,220,223,224,235

### P2-04 dialect error: Column ? cannot be resolved.（4 条）

模式计数：s42a=4

文件计数：`timestampNTZ/timestamp-ansi`=4

建议归类：P2 timediff 单位参数未识别（timestamp-ansi，可归 R3）；建议支持或 unsupported

样本（每簇最多 3 条）：

- `s42a timestampNTZ/timestamp-ansi:135`
  - 语句：`select timediff(QUARTER, timestamp'2023-08-10 01:02:03', timestamp'2022-01-14 01:02:03')`
  - Spark 期望原文：`["-6"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: Column 'QUARTER' cannot be resolved."`
- `s42a timestampNTZ/timestamp-ansi:136`
  - 语句：`select timediff(HOUR, timestamp'2022-02-14 01:02:03', timestamp'2022-02-14 12:00:03')`
  - Spark 期望原文：`["10"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: Column 'HOUR' cannot be resolved."`
- `s42a timestampNTZ/timestamp-ansi:137`
  - 语句：`select timediff(DAY, date'2022-02-15', date'2023-02-15')`
  - Spark 期望原文：`["365"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: Column 'DAY' cannot be resolved."`

全部位置：
- s42a: timestampNTZ/timestamp-ansi: 135,136,137,138

### P2-05 dialect error: ERROR Not support cast VARBINARY(-N) to DECIMALV2(N, N). backend [id=N] [（4 条）

模式计数：s35=1，s42a=3

文件计数：`typeCoercion/native/ifCoercion`=4

建议归类：P2 类型合并误选 VARBINARY->DECIMAL：修公共类型推导

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/ifCoercion:105`
  - 语句：`SELECT IF(true, cast('1' as binary), cast('2' as binary)) FROM t`
  - Spark 期望原文：`["1"]`
  - SR 实际：`"ERROR Not support cast VARBINARY(-1) to DECIMALV2(9, 0). backend [id=10001] ["`
- `s42a typeCoercion/native/ifCoercion:93`
  - 语句：`SELECT IF(true, cast(1 as string), cast('2' as binary)) FROM t`
  - Spark 期望原文：`["1"]`
  - SR 实际：`"ERROR Not support cast VARBINARY(-1) to DECIMALV2(9, 0). backend [id=10001] ["`
- `s42a typeCoercion/native/ifCoercion:104`
  - 语句：`SELECT IF(true, cast('1' as binary), cast(2 as string)) FROM t`
  - Spark 期望原文：`["1"]`
  - SR 实际：`"ERROR Not support cast VARBINARY(-1) to DECIMALV2(9, 0). backend [id=10001] ["`

全部位置：
- s35: typeCoercion/native/ifCoercion: 105
- s42a: typeCoercion/native/ifCoercion: 93,104,105

### P2-06 dialect error: ERROR [INVALID_PARAMETER_VALUE.CHARSET] The value of parameter(s) ? in ? is invalid: expects one of （4 条）

模式计数：s42a=2，s42=2

文件计数：`string-functions`=4

建议归类：P2 encode 字符集支持缺失：评估实现或 unsupported 文档

样本（每簇最多 3 条）：

- `s42a string-functions:98`
  - 语句：`select encode('hello', 'WINDOWS-1252')`
  - Spark 期望原文：`["hello"]`
  - SR 实际：`"ERROR [INVALID_PARAMETER_VALUE.CHARSET] The value of parameter(s) `charset` in `encode` is invalid: expects one of the iso-8859-1, us-ascii, utf-16, utf-16be, utf-16le, utf-32, utf-8, but got WINDOWS-1252.: BE:10001"`
- `s42a string-functions:99`
  - 语句：`select encode(scol, ecol) from values('hello', 'WINDOWS-1252') as t(scol, ecol)`
  - Spark 期望原文：`["hello"]`
  - SR 实际：`"ERROR [INVALID_PARAMETER_VALUE.CHARSET] The value of parameter(s) `charset` in `encode` is invalid: expects one of the iso-8859-1, us-ascii, utf-16, utf-16be, utf-16le, utf-32, utf-8, but got WINDOWS-1252.: BE:10001"`
- `s42 string-functions:98`
  - 语句：`select encode('hello', 'WINDOWS-1252')`
  - Spark 期望原文：`["hello"]`
  - SR 实际：`"ERROR [INVALID_PARAMETER_VALUE.CHARSET] The value of parameter(s) `charset` in `encode` is invalid: expects one of the iso-8859-1, us-ascii, utf-16, utf-16be, utf-16le, utf-32, utf-8, but got WINDOWS-1252.: BE:10001"`

全部位置：
- s42a: string-functions: 98,99
- s42: string-functions: 98,99

### P2-07 dialect error: ERROR [MALFORMED_CHARACTER_CODING] Invalid value found when performing ? with US-ASCII: BE:N（4 条）

模式计数：s42a=2，s42=2

文件计数：`string-functions`=4

建议归类：P2 encode 字符集支持缺失：评估实现或 unsupported 文档

样本（每簇最多 3 条）：

- `s42a string-functions:106`
  - 语句：`select encode('渭城朝雨浥轻尘', 'US-ASCII')`
  - Spark 期望原文：`["???????"]`
  - SR 实际：`"ERROR [MALFORMED_CHARACTER_CODING] Invalid value found when performing `encode` with US-ASCII: BE:10001"`
- `s42a string-functions:107`
  - 语句：`select encode(scol, ecol) from values('渭城朝雨浥轻尘', 'US-ASCII') as t(scol, ecol)`
  - Spark 期望原文：`["???????"]`
  - SR 实际：`"ERROR [MALFORMED_CHARACTER_CODING] Invalid value found when performing `encode` with US-ASCII: BE:10001"`
- `s42 string-functions:106`
  - 语句：`select encode('渭城朝雨浥轻尘', 'US-ASCII')`
  - Spark 期望原文：`["???????"]`
  - SR 实际：`"ERROR [MALFORMED_CHARACTER_CODING] Invalid value found when performing `encode` with US-ASCII: BE:10001"`

全部位置：
- s42a: string-functions: 106,107
- s42: string-functions: 106,107

### P2-08 dialect error: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve ? due to data type mismatch: Parameter N re（4 条）

模式计数：s35=4

文件计数：`timestampNTZ/timestamp-ansi`=4

建议归类：P2 方言报错而 Spark 有结果：待定性（低成本实现/误报错修，高成本归 unsupported）

样本（每簇最多 3 条）：

- `s35 timestampNTZ/timestamp-ansi:71`
  - 语句：`select timestamp'2011-11-11 11:11:11' - '2011-11-11 11:11:10'`
  - Spark 期望原文：`["0 00:00:01.000000000"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"('2011-11-11 11:11:11' - '2011-11-11 11:11:10')\" due to data type mismatch: Parameter 2 requires the \"(TIMESTAMP OR TIMESTAMP WITHOUT TIME ZONE)\" type, however \"'2011-11-11 11:11:10'\" has the type \"STRING\".."`
- `s35 timestampNTZ/timestamp-ansi:72`
  - 语句：`select '2011-11-11 11:11:11' - timestamp'2011-11-11 11:11:10'`
  - Spark 期望原文：`["0 00:00:01.000000000"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"('2011-11-11 11:11:11' - '2011-11-11 11:11:10')\" due to data type mismatch: Parameter 1 requires the \"(TIMESTAMP OR TIMESTAMP WITHOUT TIME ZONE)\" type, however \"'2011-11-11 11:11:11'\" has the type \"STRING\".."`
- `s35 timestampNTZ/timestamp-ansi:76`
  - 语句：`select str - timestamp'2011-11-11 11:11:11' from ts_view`
  - Spark 期望原文：`["0 00:00:00.000000000"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"(str - '2011-11-11 11:11:11')\" due to data type mismatch: Parameter 1 requires the \"(TIMESTAMP OR TIMESTAMP WITHOUT TIME ZONE)\" type, however \"str\" has the type \"STRING\".."`

全部位置：
- s35: timestampNTZ/timestamp-ansi: 71,72,76,77

### P2-09 dialect error: ERROR Cannot invoke ? because ? is null（2 条）

模式计数：s35=1，s42a=1

文件计数：`charvarchar`=2

建议归类：P2 方言报错而 Spark 有结果：待定性（低成本实现/误报错修，高成本归 unsupported）

样本（每簇最多 3 条）：

- `s35 charvarchar:21`
  - 语句：`alter table char_tbl1 add columns (d char(5))`
  - Spark 期望原文：`[]`
  - SR 实际：`"ERROR Cannot invoke \"java.util.Map.size()\" because \"m\" is null"`
- `s42a charvarchar:21`
  - 语句：`alter table char_tbl1 add columns (d char(5))`
  - Spark 期望原文：`[]`
  - SR 实际：`"ERROR Cannot invoke \"java.util.Map.size()\" because \"m\" is null"`

全部位置：
- s35: charvarchar: 21
- s42a: charvarchar: 21

### P2-10 dialect error: ERROR [DATETIME_FIELD_OUT_OF_BOUNDS] Invalid value for Year: N: BE:N（2 条）

模式计数：s35=1，s42a=1

文件计数：`timestampNTZ/datetime-special-ansi`=2

建议归类：P2 日期时间解析/转换（可归 R3）

样本（每簇最多 3 条）：

- `s35 timestampNTZ/datetime-special-ansi:1`
  - 语句：`select make_date(999999, 3, 18), make_date(-1, 1, 28)`
  - Spark 期望原文：`["+999999-03-18\t-0001-01-28"]`
  - SR 实际：`"ERROR [DATETIME_FIELD_OUT_OF_BOUNDS] Invalid value for Year: 999999: BE:10001"`
- `s42a timestampNTZ/datetime-special-ansi:1`
  - 语句：`select make_date(999999, 3, 18), make_date(-1, 1, 28)`
  - Spark 期望原文：`["+999999-03-18\t-0001-01-28"]`
  - SR 实际：`"ERROR [DATETIME_FIELD_OUT_OF_BOUNDS] Invalid value for Year: 999999: BE:10001"`

全部位置：
- s35: timestampNTZ/datetime-special-ansi: 1
- s42a: timestampNTZ/datetime-special-ansi: 1

### P2-11 dialect error: Invalid date or timestamp literal: -N-N-N N:N:N.（2 条）

模式计数：s35=1，s42a=1

文件计数：`timestampNTZ/datetime-special-ansi`=2

建议归类：P2 日期时间解析/转换（可归 R3）

样本（每簇最多 3 条）：

- `s35 timestampNTZ/datetime-special-ansi:2`
  - 语句：`select timestamp'-1969-12-31 16:00:00', timestamp'-0015-03-18 16:00:00', timestamp'-000001', timestamp'99999-03-18T12:03:17'`
  - Spark 期望原文：`["-1969-12-31 16:00:00\t-0015-03-18 16:00:00\t-0001-01-01 00:00:00\t+99999-03-18 12:03:17"]`
  - SR 实际：`"ERROR Getting syntax error from line 1, column 7 to line 1, column 16. Detail message: Invalid date or timestamp literal: -1969-12-31 16:00:00."`
- `s42a timestampNTZ/datetime-special-ansi:2`
  - 语句：`select timestamp'-1969-12-31 16:00:00', timestamp'-0015-03-18 16:00:00', timestamp'-000001', timestamp'99999-03-18T12:03:17'`
  - Spark 期望原文：`["-1969-12-31 16:00:00\t-0015-03-18 16:00:00\t-0001-01-01 00:00:00\t+99999-03-18 12:03:17"]`
  - SR 实际：`"ERROR Getting syntax error from line 1, column 7 to line 1, column 16. Detail message: Invalid date or timestamp literal: -1969-12-31 16:00:00."`

全部位置：
- s35: timestampNTZ/datetime-special-ansi: 2
- s42a: timestampNTZ/datetime-special-ansi: 2

### P2-12 dialect error: Invalid date or timestamp literal: N-N-N.（2 条）

模式计数：s35=1，s42a=1

文件计数：`timestampNTZ/datetime-special-ansi`=2

建议归类：P2 日期时间解析/转换（可归 R3）

样本（每簇最多 3 条）：

- `s35 timestampNTZ/datetime-special-ansi:0`
  - 语句：`select date'999999-03-18', date'-0001-1-28', date'0015'`
  - Spark 期望原文：`["+999999-03-18\t-0001-01-28\t0015-01-01"]`
  - SR 实际：`"ERROR Getting syntax error from line 1, column 7 to line 1, column 11. Detail message: Invalid date or timestamp literal: 999999-03-18."`
- `s42a timestampNTZ/datetime-special-ansi:0`
  - 语句：`select date'999999-03-18', date'-0001-1-28', date'0015'`
  - Spark 期望原文：`["+999999-03-18\t-0001-01-28\t0015-01-01"]`
  - SR 实际：`"ERROR Getting syntax error from line 1, column 7 to line 1, column 11. Detail message: Invalid date or timestamp literal: 999999-03-18."`

全部位置：
- s35: timestampNTZ/datetime-special-ansi: 0
- s42a: timestampNTZ/datetime-special-ansi: 0

### P2-13 dialect error: Map key doesn't support type: ARRAY<BIGINT>.（2 条）

模式计数：s35=1，s42a=1

文件计数：`typeCoercion/native/mapZipWith`=2

建议归类：P2 连带项：setup 建视图/表失败（map 键 ARRAY 不支持），建议 blocked 或 setup 失败 + unsupported 文档

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/mapZipWith:0`
  - 语句：`CREATE TEMPORARY VIEW various_maps AS SELECT * FROM VALUES (   map(true, false),   map(2Y, 1Y),   map(2S, 1S),   map(2, 1),   map(2L, 1L),   map(922337203685477897945456575809789456, 922337203685477897945456575809789456),   map(9.22337203685477897945456575809789456, 9.22337203685477897945456575809789456),   map(2.0D, 1.0D),   map(float(2.0), float(1.0)),   map(date '2016-03-14', date '2016-03-13'),   map(timestamp '2016-11-15 20:54:00.000', timestamp '2016-11-12 20:54:00.000'),   map('true', 'fa`
  - Spark 期望原文：`[]`
  - SR 实际：`"ERROR Getting analyzing error from line 17, column 2 to line 17, column 34. Detail message: Map key doesn't support type: ARRAY<BIGINT>."`
- `s42a typeCoercion/native/mapZipWith:0`
  - 语句：`CREATE TEMPORARY VIEW various_maps AS SELECT * FROM VALUES (   map(true, false),   map(2Y, 1Y),   map(2S, 1S),   map(2, 1),   map(2L, 1L),   map(922337203685477897945456575809789456, 922337203685477897945456575809789456),   map(9.22337203685477897945456575809789456, 9.22337203685477897945456575809789456),   map(2.0D, 1.0D),   map(float(2.0), float(1.0)),   map(date '2016-03-14', date '2016-03-13'),   map(timestamp '2016-11-15 20:54:00.000', timestamp '2016-11-12 20:54:00.000'),   map('true', 'fa`
  - Spark 期望原文：`[]`
  - SR 实际：`"ERROR Getting analyzing error from line 17, column 2 to line 17, column 34. Detail message: Map key doesn't support type: ARRAY<BIGINT>."`

全部位置：
- s35: typeCoercion/native/mapZipWith: 0
- s42a: typeCoercion/native/mapZipWith: 0

### P2-14 dialect error: Map key doesn't support type: ARRAY<VARCHAR>.（2 条）

模式计数：s35=1，s42a=1

文件计数：`typeCoercion/native/mapconcat`=2

建议归类：P2 连带项：setup 建视图/表失败（map 键 ARRAY 不支持），建议 blocked 或 setup 失败 + unsupported 文档

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/mapconcat:0`
  - 语句：`CREATE TEMPORARY VIEW various_maps AS SELECT * FROM VALUES (   map(true, false), map(false, true),   map(1Y, 2Y), map(3Y, 4Y),   map(1S, 2S), map(3S, 4S),   map(4, 6), map(7, 8),   map(6L, 7L), map(8L, 9L),   map(9223372036854775809, 9223372036854775808), map(9223372036854775808, 9223372036854775809),     map(1.0D, 2.0D), map(3.0D, 4.0D),   map(float(1.0D), float(2.0D)), map(float(3.0D), float(4.0D)),   map(date '2016-03-14', date '2016-03-13'), map(date '2016-03-12', date '2016-03-11'),   map(t`
  - Spark 期望原文：`[]`
  - SR 实际：`"ERROR Getting analyzing error from line 14, column 2 to line 14, column 38. Detail message: Map key doesn't support type: ARRAY<VARCHAR>."`
- `s42a typeCoercion/native/mapconcat:0`
  - 语句：`CREATE TEMPORARY VIEW various_maps AS SELECT * FROM VALUES (   map(true, false), map(false, true),   map(1Y, 2Y), map(3Y, 4Y),   map(1S, 2S), map(3S, 4S),   map(4, 6), map(7, 8),   map(6L, 7L), map(8L, 9L),   map(9223372036854775809, 9223372036854775808), map(9223372036854775808, 9223372036854775809),     map(1.0D, 2.0D), map(3.0D, 4.0D),   map(float(1.0D), float(2.0D)), map(float(3.0D), float(4.0D)),   map(date '2016-03-14', date '2016-03-13'), map(date '2016-03-12', date '2016-03-11'),   map(t`
  - Spark 期望原文：`[]`
  - SR 实际：`"ERROR Getting analyzing error from line 14, column 2 to line 14, column 38. Detail message: Map key doesn't support type: ARRAY<VARCHAR>."`

全部位置：
- s35: typeCoercion/native/mapconcat: 0
- s42a: typeCoercion/native/mapconcat: 0

### P2-15 dialect error: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve ? due to data type mismatch: The first para（2 条）

模式计数：s42a=2

文件计数：`timestampNTZ/timestamp-ansi`=2

建议归类：P2 方言报错而 Spark 有结果：待定性（低成本实现/误报错修，高成本归 unsupported）

样本（每簇最多 3 条）：

- `s42a timestampNTZ/timestamp-ansi:105`
  - 语句：`select '2011-11-11 11:11:11' - timestamp'2011-11-11 11:11:10'`
  - Spark 期望原文：`["0 00:00:01.000000000"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"('2011-11-11 11:11:11' - '2011-11-11 11:11:10')\" due to data type mismatch: The first parameter requires the \"(TIMESTAMP OR TIMESTAMP WITHOUT TIME ZONE)\" type, however \"'2011-11-11 11:11:11'\" has the type \"STRING\".."`
- `s42a timestampNTZ/timestamp-ansi:109`
  - 语句：`select str - timestamp'2011-11-11 11:11:11' from ts_view`
  - Spark 期望原文：`["0 00:00:00.000000000"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"(str - '2011-11-11 11:11:11')\" due to data type mismatch: The first parameter requires the \"(TIMESTAMP OR TIMESTAMP WITHOUT TIME ZONE)\" type, however \"str\" has the type \"STRING\".."`

全部位置：
- s42a: timestampNTZ/timestamp-ansi: 105,109

### P2-16 dialect error: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve ? due to data type mismatch: The second par（2 条）

模式计数：s42a=2

文件计数：`timestampNTZ/timestamp-ansi`=2

建议归类：P2 方言报错而 Spark 有结果：待定性（低成本实现/误报错修，高成本归 unsupported）

样本（每簇最多 3 条）：

- `s42a timestampNTZ/timestamp-ansi:104`
  - 语句：`select timestamp'2011-11-11 11:11:11' - '2011-11-11 11:11:10'`
  - Spark 期望原文：`["0 00:00:01.000000000"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"('2011-11-11 11:11:11' - '2011-11-11 11:11:10')\" due to data type mismatch: The second parameter requires the \"(TIMESTAMP OR TIMESTAMP WITHOUT TIME ZONE)\" type, however \"'2011-11-11 11:11:10'\" has the type \"STRING\".."`
- `s42a timestampNTZ/timestamp-ansi:110`
  - 语句：`select timestamp'2011-11-11 11:11:11' - str from ts_view`
  - Spark 期望原文：`["0 00:00:00.000000000"]`
  - SR 实际：`"ERROR Getting analyzing error. Detail message: [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"('2011-11-11 11:11:11' - str)\" due to data type mismatch: The second parameter requires the \"(TIMESTAMP OR TIMESTAMP WITHOUT TIME ZONE)\" type, however \"str\" has the type \"STRING\".."`

全部位置：
- s42a: timestampNTZ/timestamp-ansi: 104,110

### P2-17 dialect error: ERROR [INCONSISTENT_BEHAVIOR_CROSS_VERSION.DATETIME_PATTERN_RECOGNITION] You may get a different res（1 条）

模式计数：s35=1

文件计数：`typeCoercion/native/stringCastAndExpressions`=1

建议归类：P2 日期时间解析/转换（可归 R3）

样本（每簇最多 3 条）：

- `s35 typeCoercion/native/stringCastAndExpressions:22`
  - 语句：`select from_unixtime('2018-01-01', a) from t`
  - Spark 期望原文：`["NULL"]`
  - SR 实际：`"ERROR [INCONSISTENT_BEHAVIOR_CROSS_VERSION.DATETIME_PATTERN_RECOGNITION] You may get a different result due to the upgrading to Spark >= 3.0: Fail to recognize 'aa' pattern in the DateTimeFormatter. 1) You can set \"spark.sql.legacy.timeParserPolicy\" to \"LEGACY\" to restore the behavior before Spark 3.0. 2) You can form a valid datetime pattern with the guide from 'https://spark.apache.org/docs/latest/sql"`

全部位置：
- s35: typeCoercion/native/stringCastAndExpressions: 22

### P2-18 dialect error: ERROR can not refresh external table default_catalog.sqltest_replay_s35_charvarchar.char_part, do no（1 条）

模式计数：s35=1

文件计数：`charvarchar`=1

建议归类：P2 方言报错而 Spark 有结果：待定性（低成本实现/误报错修，高成本归 unsupported）

样本（每簇最多 3 条）：

- `s35 charvarchar:43`
  - 语句：`MSCK REPAIR TABLE char_part`
  - Spark 期望原文：`[]`
  - SR 实际：`"ERROR can not refresh external table default_catalog.sqltest_replay_s35_charvarchar.char_part, do not support refresh external table which type is OLAP"`

全部位置：
- s35: charvarchar: 43

### P2-19 dialect error: ERROR can not refresh external table default_catalog.sqltest_replay_s42a_charvarchar.char_part, do n（1 条）

模式计数：s42a=1

文件计数：`charvarchar`=1

建议归类：P2 方言报错而 Spark 有结果：待定性（低成本实现/误报错修，高成本归 unsupported）

样本（每簇最多 3 条）：

- `s42a charvarchar:45`
  - 语句：`MSCK REPAIR TABLE char_part`
  - Spark 期望原文：`[]`
  - SR 实际：`"ERROR can not refresh external table default_catalog.sqltest_replay_s42a_charvarchar.char_part, do not support refresh external table which type is OLAP"`

全部位置：
- s42a: charvarchar: 45

### P2-20 dialect error: avg requires a numeric parameter: avg(?.?.?).（1 条）

模式计数：s42a=1

文件计数：`type-coercion-edge-cases`=1

建议归类：P2 MEAN 参数转换/函数支持：待查

样本（每簇最多 3 条）：

- `s42a type-coercion-edge-cases:1`
  - 语句：`SELECT MEAN(col1) FROM t1`
  - Spark 期望原文：`["NULL"]`
  - SR 实际：`"ERROR Getting analyzing error from line 1, column 7 to line 1, column 16. Detail message: avg requires a numeric parameter: avg(`sqltest_replay_s42a_type_coercion_edge_cases`.`t1`.`col1`)."`

全部位置：
- s42a: type-coercion-edge-cases: 1

## 4. R2 必含遗留项 K：ANSI 下 STRING 与数值的集合运算/IN 类型提升

来源：`audit-b31-fix2.md` 第 1 节 K、`audit-b31-fix3.md` 第 3 节；N18 要求 R2 必含。

问题：ANSI 下 STRING 与数值/日期/布尔做集合运算（UNION/INTERSECT/EXCEPT 等）或 IN 比较时，Spark 按类型提升规则推导公共类型：
STRING 遇整数提升为 BIGINT，遇小数/DECIMAL/FLOAT 提升为 DOUBLE，遇 DATE/BOOLEAN 提升为对应类型；非数字字符串 `'str'` 报 `CAST_INVALID_INPUT`。
方言目前仍按 STRING 处理，且规划器插入的原生 CAST 会把 `'str'` 变成 NULL。只改类型不够：要在分析期把子查询包一层 Spark 严格 CAST 的投影（`analyzeSetOperation` 钩子）。

基线中的具体行：
（s42a；s35 的 union:4/10/11 是对应不同语句的 match 行，不受 K 影响）
- `s42a union:4` 类别 `open:P1`（runs where Spark raises）
  - 语句：`SELECT * FROM   (SELECT * FROM t1 where c1 = 1         UNION ALL         SELECT * FROM t2         UNION ALL         SELECT * FROM t2)`
  - Spark 期望原文：`"ERROR CAST_INVALID_INPUT"`
  - SR 实际：`["1.0\t1", "2.0\t4", "1.0\ta", "1.0\t1", "2.0\t4"]`
- `s42a union:10` 类别 `open:P1`（runs where Spark raises）
  - 语句：`SELECT map(1, 2), 'str' UNION ALL SELECT map(1, 2, 3, NULL), 1`
  - Spark 期望原文：`"ERROR CAST_INVALID_INPUT"`
  - SR 实际：`["{1:2}\tstr", "{1:2,3:null}\t1"]`
- `s42a union:11` 类别 `open:P1`（runs where Spark raises）
  - 语句：`SELECT array(1, 2), 'str' UNION ALL SELECT array(1, 2, 3, NULL), 1`
  - Spark 期望原文：`"ERROR CAST_INVALID_INPUT"`
  - SR 实际：`["[1,2]\tstr", "[1,2,3,null]\t1"]`

相关簇详见第 2 节 P1：`spark error: CAST_INVALID_INPUT`、`spark error: INCOMPATIBLE_COLUMN_TYPE`（含字符串与数值/日期/布尔的集合运算）、
`typeCoercion/native/widenSetOperationTypes` 与 `inConversion`；建议实现 K 时一并覆盖这些 P1 簇及对应 P0（字符串与数值比较/IN 值不同）。

## 5. R1 里归 known 的类型相关项复核

R2 范围内当前 known 类别计数（按类别汇总，含 P3 错误类与命令输出）：

| known 类别 | 条数（四模式合计） |
|---|---:|
| `known:error-class` | 606 |
| `known:after-unsupported-conf` | 75 |
| `known:command-output` | 44 |

- `known:error-class`：主要是类型错误类不同（如 `BINARY_OP_DIFF_TYPES` vs 方言的隐含转换错误、`DATA_DIFF_TYPES`、`INCOMPATIBLE_COLUMN_TYPE`、
  `UNEXPECTED_INPUT_TYPE`、`INVALID_NUMERIC_LITERAL_RANGE` 等），按 N2 Q3 默认接受；只对成组能一处改好的错误类映射（如字面量解析类）再评估。
- `known:after-unsupported-conf`：`decimalArithmeticOperations` 75 条，来自文件内的语义 SET 被拒绝（按 N8 规则后续统一 known）。
- `known:command-output`：`charvarchar` 42 条（`DESC FORMATTED` / `SHOW CREATE TABLE` 输出格式），非类型语义。
- 复核结论：R2 的类型相关 known 未发现需改判的项；K 的单列修复完成后，相关 `error class differs` 行中可成组对齐的再评估。
- M 未覆盖路径（`count(*) FILTER`、`<agg>_if`）是 R1/fix3 known 文档项，非 R2 类型簇；如后续扩展 FILTER 类型检查可一并复核。

