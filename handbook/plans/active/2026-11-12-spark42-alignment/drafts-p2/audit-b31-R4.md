# 第 31 批 R4 分诊：函数簇（实施会话，基于 b31fix7c 全量回放）

依据 `notes-b31.md` N34。基线：`P/b31/replay-b31fix7c/`（b31fix7c 构建）与提交后的 `expected/*.tsv` / `classify.py`。
范围：函数簇文件 `string-functions`、`array`、`map`、`struct`、`higher-order-functions`、`json-functions`、
`mask-functions`、`math`、`bitwise`、`random`、`url-functions`、`xml-functions`、`regexp-functions`、
`table-valued-functions`、`misc-functions`、`like-all`、`like-any`、`ilike*`、`predicate-functions`、`null-handling`、
`null-propagation`、`csv-functions`、`binary*`、`ceil-floor-with-scale-param`、`conditional-functions`、
`generators`、`inline-table`、`listagg`、`max-min-by-k`、`mode`、`percentiles`、`sql-compatibility-functions`、`transform`。
R1–R3 已覆盖目录及超范围（sketch/variant/collation/udf/oos）不计入。仅只读分析，不改 FE/BE、不 sync。

## 0. 范围与分类计数

| 模式 | match | P0 | P1 | P2 | known | unsupported | blocked | tool | oos |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| s35 | 615 | 5 | 6 | 29 | 41 | 383 | 0 | 1 | 0 |
| s42a | 769 | 21 | 9 | 106 | 124 | 673 | 0 | 1 | 0 |
| s35a | 291 | 1 | 2 | 7 | 13 | 82 | 0 | 1 | 0 |
| s42 | 329 | 1 | 3 | 12 | 38 | 141 | 0 | 1 | 0 |

### 各文件分类计数

| 文件 | 模式 | match | P0 | P1 | P2 | known | unsupported | blocked | tool |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
| `array` | s35 | 54 | 0 | 0 | 3 | 2 | 21 | 0 | 0 |
| `array` | s42a | 59 | 0 | 0 | 3 | 5 | 21 | 0 | 0 |
| `array` | s35a | 54 | 0 | 0 | 3 | 2 | 21 | 0 | 0 |
| `array` | s42 | 59 | 0 | 0 | 3 | 5 | 21 | 0 | 0 |
| `binary` | s42a | 3 | 1 | 0 | 0 | 0 | 4 | 0 | 0 |
| `binary_base64` | s42a | 1 | 3 | 0 | 0 | 0 | 4 | 0 | 0 |
| `binary_basic` | s42a | 0 | 4 | 0 | 0 | 0 | 4 | 0 | 0 |
| `binary_hex` | s42a | 1 | 3 | 0 | 0 | 0 | 4 | 0 | 0 |
| `binary_hex_discrete` | s42a | 0 | 4 | 0 | 0 | 0 | 4 | 0 | 0 |
| `bitwise` | s35 | 4 | 0 | 2 | 0 | 0 | 26 | 0 | 0 |
| `bitwise` | s42a | 18 | 0 | 2 | 0 | 0 | 26 | 0 | 0 |
| `ceil-floor-with-scale-param` | s35 | 22 | 0 | 0 | 0 | 6 | 0 | 0 | 0 |
| `ceil-floor-with-scale-param` | s42a | 26 | 0 | 0 | 0 | 2 | 0 | 0 | 0 |
| `conditional-functions` | s42a | 6 | 0 | 0 | 0 | 8 | 4 | 0 | 0 |
| `conditional-functions` | s35a | 6 | 0 | 0 | 0 | 8 | 0 | 0 | 0 |
| `conditional-functions` | s42 | 6 | 0 | 0 | 0 | 8 | 4 | 0 | 0 |
| `csv-functions` | s35 | 2 | 0 | 0 | 0 | 0 | 16 | 0 | 0 |
| `csv-functions` | s42a | 2 | 0 | 0 | 0 | 0 | 37 | 0 | 0 |
| `generators` | s42a | 23 | 0 | 0 | 10 | 25 | 3 | 0 | 0 |
| `higher-order-functions` | s35 | 15 | 1 | 0 | 4 | 2 | 13 | 0 | 0 |
| `higher-order-functions` | s42a | 15 | 1 | 1 | 9 | 20 | 37 | 0 | 0 |
| `higher-order-functions` | s35a | 15 | 1 | 0 | 4 | 2 | 13 | 0 | 0 |
| `higher-order-functions` | s42 | 15 | 1 | 1 | 9 | 20 | 37 | 0 | 0 |
| `ilike` | s35 | 24 | 0 | 0 | 2 | 0 | 0 | 0 | 0 |
| `ilike` | s42a | 24 | 0 | 0 | 2 | 0 | 0 | 0 | 0 |
| `ilike-all` | s35 | 13 | 0 | 0 | 0 | 0 | 1 | 0 | 0 |
| `ilike-all` | s42a | 13 | 0 | 0 | 0 | 0 | 1 | 0 | 0 |
| `ilike-any` | s35 | 13 | 0 | 0 | 0 | 0 | 1 | 0 | 0 |
| `ilike-any` | s42a | 13 | 0 | 0 | 0 | 0 | 1 | 0 | 0 |
| `inline-table` | s35 | 19 | 0 | 0 | 0 | 4 | 1 | 0 | 0 |
| `inline-table` | s42a | 22 | 0 | 0 | 0 | 4 | 1 | 0 | 0 |
| `json-functions` | s35 | 19 | 2 | 1 | 13 | 3 | 35 | 0 | 0 |
| `json-functions` | s42a | 19 | 2 | 1 | 13 | 3 | 68 | 0 | 0 |
| `like-all` | s35 | 13 | 0 | 0 | 0 | 0 | 1 | 0 | 0 |
| `like-all` | s42a | 13 | 0 | 0 | 0 | 0 | 1 | 0 | 0 |
| `like-any` | s35 | 13 | 0 | 0 | 0 | 0 | 1 | 0 | 0 |
| `like-any` | s42a | 13 | 0 | 0 | 0 | 0 | 1 | 0 | 0 |
| `listagg` | s42a | 2 | 0 | 0 | 26 | 7 | 16 | 0 | 0 |
| `map` | s35 | 8 | 0 | 2 | 0 | 0 | 0 | 0 | 0 |
| `map` | s42a | 8 | 0 | 2 | 0 | 0 | 0 | 0 | 0 |
| `map` | s35a | 8 | 0 | 2 | 0 | 0 | 0 | 0 | 0 |
| `map` | s42 | 8 | 0 | 2 | 0 | 0 | 0 | 0 | 0 |
| `mask-functions` | s35 | 0 | 0 | 0 | 0 | 0 | 57 | 0 | 0 |
| `mask-functions` | s42a | 0 | 0 | 0 | 0 | 0 | 57 | 0 | 0 |
| `math` | s35 | 62 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `math` | s42a | 72 | 0 | 1 | 0 | 0 | 0 | 0 | 0 |
| `math` | s35a | 62 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `math` | s42 | 73 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `max-min-by-k` | s42a | 12 | 0 | 0 | 17 | 3 | 0 | 0 | 0 |
| `misc-functions` | s35 | 7 | 1 | 0 | 0 | 7 | 1 | 0 | 0 |
| `misc-functions` | s42a | 9 | 2 | 1 | 0 | 13 | 1 | 0 | 0 |
| `mode` | s42a | 1 | 0 | 0 | 11 | 2 | 14 | 0 | 0 |
| `null-handling` | s35 | 29 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `null-handling` | s42a | 31 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `null-propagation` | s35 | 4 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `null-propagation` | s42a | 4 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `percentiles` | s35 | 9 | 0 | 0 | 6 | 0 | 26 | 0 | 0 |
| `percentiles` | s42a | 11 | 0 | 0 | 6 | 10 | 26 | 0 | 0 |
| `predicate-functions` | s35 | 53 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `predicate-functions` | s42a | 88 | 0 | 0 | 5 | 0 | 2 | 0 | 0 |
| `random` | s35 | 0 | 0 | 0 | 0 | 0 | 10 | 0 | 0 |
| `random` | s42a | 0 | 0 | 0 | 0 | 0 | 74 | 0 | 0 |
| `regexp-functions` | s35 | 44 | 0 | 1 | 1 | 1 | 22 | 0 | 0 |
| `regexp-functions` | s42a | 44 | 0 | 1 | 1 | 1 | 22 | 0 | 0 |
| `sql-compatibility-functions` | s35 | 13 | 0 | 0 | 0 | 1 | 0 | 0 | 0 |
| `sql-compatibility-functions` | s42a | 14 | 0 | 0 | 0 | 1 | 0 | 0 | 0 |
| `string-functions` | s35 | 146 | 0 | 0 | 0 | 1 | 48 | 0 | 1 |
| `string-functions` | s42a | 168 | 0 | 0 | 0 | 5 | 79 | 0 | 1 |
| `string-functions` | s35a | 146 | 0 | 0 | 0 | 1 | 48 | 0 | 1 |
| `string-functions` | s42 | 168 | 0 | 0 | 0 | 5 | 79 | 0 | 1 |
| `struct` | s35 | 5 | 0 | 0 | 0 | 0 | 4 | 0 | 0 |
| `struct` | s42a | 7 | 0 | 0 | 3 | 0 | 4 | 0 | 0 |
| `table-valued-functions` | s35 | 8 | 0 | 0 | 0 | 2 | 61 | 0 | 0 |
| `table-valued-functions` | s42a | 8 | 0 | 0 | 0 | 3 | 62 | 0 | 0 |
| `transform` | s35 | 3 | 0 | 0 | 0 | 11 | 38 | 0 | 0 |
| `transform` | s42a | 3 | 0 | 0 | 0 | 11 | 38 | 0 | 0 |
| `url-functions` | s35 | 13 | 1 | 0 | 0 | 1 | 0 | 0 | 0 |
| `url-functions` | s42a | 13 | 1 | 0 | 0 | 1 | 4 | 0 | 0 |
| `xml-functions` | s42a | 3 | 0 | 0 | 0 | 0 | 53 | 0 | 0 |

## 1. P0 结果不同（按差异签名聚类）

共 28 条，17 簇。每簇 3 条样本；全部位置见簇尾。

### rows differ: NULL != 1（7 条）

模式计数：s35=3，s42a=4
文件计数：`json-functions`=4，`misc-functions`=3
建议：P0 结果不同：按簇定性修（静默错值/显示差异/类型转换）

样本（每簇最多 3 条）：
- `s35 json-functions:50`
  - 语句：`select json_array_length('')`
  - Spark 期望原文：`["NULL"]`
  - SR 实际：`["1"]`
- `s35 misc-functions:7`
  - 语句：`SELECT assert_true(true), assert_true(boolean(1))`
  - Spark 期望原文：`["NULL\tNULL"]`
  - SR 实际：`["1\t1"]`
- `s35 json-functions:56`
  - 语句：`select json_array_length('{"key":"not a json array"}')`
  - Spark 期望原文：`["NULL"]`
  - SR 实际：`["1"]`
全部位置：
- s35: json-functions: 50,56; misc-functions: 7
- s42a: json-functions: 50,56; misc-functions: 7,25

### rows differ: {10:5,12:6,8:4} != {2:1,4:2,6:3}（4 条）

模式计数：s35=1，s42a=1，s35a=1，s42=1
文件计数：`higher-order-functions`=4
建议：P0 结果不同：按簇定性修（静默错值/显示差异/类型转换）

样本（每簇最多 3 条）：
- `s35 higher-order-functions:28`
  - 语句：`select transform_keys(ys, (k, v) -> k + v) as v from nested`
  - Spark 期望原文：`["{10:5,12:6,8:4}", "{2:1,4:2,6:3}"]`
  - SR 实际：`["{2:1,4:2,6:3}", "{8:4,10:5,12:6}"]`
- `s42a higher-order-functions:28`
  - 语句：`select transform_keys(ys, (k, v) -> k + v) as v from nested`
  - Spark 期望原文：`["{10:5,12:6,8:4}", "{2:1,4:2,6:3}"]`
  - SR 实际：`["{2:1,4:2,6:3}", "{8:4,10:5,12:6}"]`
- `s35a higher-order-functions:28`
  - 语句：`select transform_keys(ys, (k, v) -> k + v) as v from nested`
  - Spark 期望原文：`["{10:5,12:6,8:4}", "{2:1,4:2,6:3}"]`
  - SR 实际：`["{2:1,4:2,6:3}", "{8:4,10:5,12:6}"]`
全部位置：
- s35: higher-order-functions: 28
- s42a: higher-order-functions: 28
- s35a: higher-order-functions: 28
- s42: higher-order-functions: 28

### rows differ: [] != （2 条）

模式计数：s42a=2
文件计数：`binary_basic`=1，`binary_hex_discrete`=1
建议：P0 结果不同：按簇定性修（静默错值/显示差异/类型转换）

样本（每簇最多 3 条）：
- `s42a binary_basic:0`
  - 语句：`SELECT X''`
  - Spark 期望原文：`["[]"]`
  - SR 实际：`[""]`
- `s42a binary_hex_discrete:0`
  - 语句：`SELECT X''`
  - Spark 期望原文：`["[]"]`
  - SR 实际：`[""]`
全部位置：
- s42a: binary_basic: 0; binary_hex_discrete: 0

### rows differ: inva+lid%3A%2F%2Fuser%3Apass != inva%20lid%3A%2F%2Fuser%3Apa（2 条）

模式计数：s35=1，s42a=1
文件计数：`url-functions`=2
建议：P0 结果不同：按簇定性修（静默错值/显示差异/类型转换）

样本（每簇最多 3 条）：
- `s35 url-functions:9`
  - 语句：`select url_encode('inva lid://user:pass@host/file\\;param?query\\;p2')`
  - Spark 期望原文：`["inva+lid%3A%2F%2Fuser%3Apass%40host%2Ffile%5C%3Bparam%3Fquery%5C%3Bp2"]`
  - SR 实际：`["inva%20lid%3A%2F%2Fuser%3Apass%40host%2Ffile%5C%3Bparam%3Fquery%5C%3Bp2"]`
- `s42a url-functions:9`
  - 语句：`select url_encode('inva lid://user:pass@host/file\\;param?query\\;p2')`
  - Spark 期望原文：`["inva+lid%3A%2F%2Fuser%3Apass%40host%2Ffile%5C%3Bparam%3Fquery%5C%3Bp2"]`
  - SR 实际：`["inva%20lid%3A%2F%2Fuser%3Apass%40host%2Ffile%5C%3Bparam%3Fquery%5C%3Bp2"]`
全部位置：
- s35: url-functions: 9
- s42a: url-functions: 9

### rows differ: 4561736F6E2059616F2032303138 != Eason Yao 2018-11-17:13:33:3（1 条）

模式计数：s42a=1
文件计数：`binary_hex`=1
建议：P0 结果不同：按簇定性修（静默错值/显示差异/类型转换）

样本（每簇最多 3 条）：
- `s42a binary_hex:1`
  - 语句：`SELECT X'4561736F6E2059616F20323031382D31312D31373A31333A33333A3333'`
  - Spark 期望原文：`["4561736F6E2059616F20323031382D31312D31373A31333A33333A3333"]`
  - SR 实际：`["Eason Yao 2018-11-17:13:33:33"]`
全部位置：
- s42a: binary_hex: 1

### rows differ: 537061726B != Spark（1 条）

模式计数：s42a=1
文件计数：`binary_hex`=1
建议：P0 结果不同：按簇定性修（静默错值/显示差异/类型转换）

样本（每簇最多 3 条）：
- `s42a binary_hex:2`
  - 语句：`SELECT CAST('Spark' as BINARY)`
  - Spark 期望原文：`["537061726B"]`
  - SR 实际：`["Spark"]`
全部位置：
- s42a: binary_hex: 2

### rows differ: RWFzb24gWWFvIDIwMTgtMTEtMTc6 != Eason Yao 2018-11-17:13:33:3（1 条）

模式计数：s42a=1
文件计数：`binary_base64`=1
建议：P0 结果不同：按簇定性修（静默错值/显示差异/类型转换）

样本（每簇最多 3 条）：
- `s42a binary_base64:1`
  - 语句：`SELECT X'4561736F6E2059616F20323031382D31312D31373A31333A33333A3333'`
  - Spark 期望原文：`["RWFzb24gWWFvIDIwMTgtMTEtMTc6MTM6MzM6MzM"]`
  - SR 实际：`["Eason Yao 2018-11-17:13:33:33"]`
全部位置：
- s42a: binary_base64: 1

### rows differ: U3Bhcms != Spark（1 条）

模式计数：s42a=1
文件计数：`binary_base64`=1
建议：P0 结果不同：按簇定性修（静默错值/显示差异/类型转换）

样本（每簇最多 3 条）：
- `s42a binary_base64:2`
  - 语句：`SELECT CAST('Spark' as BINARY)`
  - Spark 期望原文：`["U3Bhcms"]`
  - SR 实际：`["Spark"]`
全部位置：
- s42a: binary_base64: 2

### rows differ: [,4561736F6E2059616F20323031 != ["","4561736f6e2059616f20323（1 条）

模式计数：s42a=1
文件计数：`binary_hex`=1
建议：P0 结果不同：按簇定性修（静默错值/显示差异/类型转换）

样本（每簇最多 3 条）：
- `s42a binary_hex:3`
  - 语句：`SELECT array( X'', X'4561736F6E2059616F20323031382D31312D31373A31333A33333A3333', CAST('Spark' as BINARY))`
  - Spark 期望原文：`["[,4561736F6E2059616F20323031382D31312D31373A31333A33333A3333,537061726B]"]`
  - SR 实际：`["[\"\",\"4561736f6e2059616f20323031382d31312d31373a31333a33333a3333\",\"537061726b\"]"]`
全部位置：
- s42a: binary_hex: 3

### rows differ: [,Eason Yao 2018-11-17:13:33 != ["","4561736f6e2059616f20323（1 条）

模式计数：s42a=1
文件计数：`binary`=1
建议：P0 结果不同：按簇定性修（静默错值/显示差异/类型转换）

样本（每簇最多 3 条）：
- `s42a binary:3`
  - 语句：`SELECT array( X'', X'4561736F6E2059616F20323031382D31312D31373A31333A33333A3333', CAST('Spark' as BINARY))`
  - Spark 期望原文：`["[,Eason Yao 2018-11-17:13:33:33,Spark]"]`
  - SR 实际：`["[\"\",\"4561736f6e2059616f20323031382d31312d31373a31333a33333a3333\",\"537061726b\"]"]`
全部位置：
- s42a: binary: 3

### rows differ: [,RWFzb24gWWFvIDIwMTgtMTEtMT != ["","4561736f6e2059616f20323（1 条）

模式计数：s42a=1
文件计数：`binary_base64`=1
建议：P0 结果不同：按簇定性修（静默错值/显示差异/类型转换）

样本（每簇最多 3 条）：
- `s42a binary_base64:3`
  - 语句：`SELECT array( X'', X'4561736F6E2059616F20323031382D31312D31373A31333A33333A3333', CAST('Spark' as BINARY))`
  - Spark 期望原文：`["[,RWFzb24gWWFvIDIwMTgtMTEtMTc6MTM6MzM6MzM,U3Bhcms]"]`
  - SR 实际：`["[\"\",\"4561736f6e2059616f20323031382d31312d31373a31333a33333a3333\",\"537061726b\"]"]`
全部位置：
- s42a: binary_base64: 3

### rows differ: [45 61 73 6F 6E 20 59 61 6F  != Eason Yao 2018-11-17:13:33:3（1 条）

模式计数：s42a=1
文件计数：`binary_hex_discrete`=1
建议：P0 结果不同：按簇定性修（静默错值/显示差异/类型转换）

样本（每簇最多 3 条）：
- `s42a binary_hex_discrete:1`
  - 语句：`SELECT X'4561736F6E2059616F20323031382D31312D31373A31333A33333A3333'`
  - Spark 期望原文：`["[45 61 73 6F 6E 20 59 61 6F 20 32 30 31 38 2D 31 31 2D 31 37 3A 31 33 3A 33 33 3A 33 33]"]`
  - SR 实际：`["Eason Yao 2018-11-17:13:33:33"]`
全部位置：
- s42a: binary_hex_discrete: 1

### rows differ: [53 70 61 72 6B] != Spark（1 条）

模式计数：s42a=1
文件计数：`binary_hex_discrete`=1
建议：P0 结果不同：按簇定性修（静默错值/显示差异/类型转换）

样本（每簇最多 3 条）：
- `s42a binary_hex_discrete:2`
  - 语句：`SELECT CAST('Spark' as BINARY)`
  - Spark 期望原文：`["[53 70 61 72 6B]"]`
  - SR 实际：`["Spark"]`
全部位置：
- s42a: binary_hex_discrete: 2

### rows differ: [69, 97, 115, 111, 110, 32,  != Eason Yao 2018-11-17:13:33:3（1 条）

模式计数：s42a=1
文件计数：`binary_basic`=1
建议：P0 结果不同：按簇定性修（静默错值/显示差异/类型转换）

样本（每簇最多 3 条）：
- `s42a binary_basic:1`
  - 语句：`SELECT X'4561736F6E2059616F20323031382D31312D31373A31333A33333A3333'`
  - Spark 期望原文：`["[69, 97, 115, 111, 110, 32, 89, 97, 111, 32, 50, 48, 49, 56, 45, 49, 49, 45, 49, 55, 58, 49, 51, 58, 51, 51, 58, 51, 51]"]`
  - SR 实际：`["Eason Yao 2018-11-17:13:33:33"]`
全部位置：
- s42a: binary_basic: 1

### rows differ: [83, 112, 97, 114, 107] != Spark（1 条）

模式计数：s42a=1
文件计数：`binary_basic`=1
建议：P0 结果不同：按簇定性修（静默错值/显示差异/类型转换）

样本（每簇最多 3 条）：
- `s42a binary_basic:2`
  - 语句：`SELECT CAST('Spark' as BINARY)`
  - Spark 期望原文：`["[83, 112, 97, 114, 107]"]`
  - SR 实际：`["Spark"]`
全部位置：
- s42a: binary_basic: 2

### rows differ: [[],[45 61 73 6F 6E 20 59 61 != ["","4561736f6e2059616f20323（1 条）

模式计数：s42a=1
文件计数：`binary_hex_discrete`=1
建议：P0 结果不同：按簇定性修（静默错值/显示差异/类型转换）

样本（每簇最多 3 条）：
- `s42a binary_hex_discrete:3`
  - 语句：`SELECT array( X'', X'4561736F6E2059616F20323031382D31312D31373A31333A33333A3333', CAST('Spark' as BINARY))`
  - Spark 期望原文：`["[[],[45 61 73 6F 6E 20 59 61 6F 20 32 30 31 38 2D 31 31 2D 31 37 3A 31 33 3A 33 33 3A 33 33],[53 70 61 72 6B]]"]`
  - SR 实际：`["[\"\",\"4561736f6e2059616f20323031382d31312d31373a31333a33333a3333\",\"537061726b\"]"]`
全部位置：
- s42a: binary_hex_discrete: 3

### rows differ: [[],[69, 97, 115, 111, 110,  != ["","4561736f6e2059616f20323（1 条）

模式计数：s42a=1
文件计数：`binary_basic`=1
建议：P0 结果不同：按簇定性修（静默错值/显示差异/类型转换）

样本（每簇最多 3 条）：
- `s42a binary_basic:3`
  - 语句：`SELECT array( X'', X'4561736F6E2059616F20323031382D31312D31373A31333A33333A3333', CAST('Spark' as BINARY))`
  - Spark 期望原文：`["[[],[69, 97, 115, 111, 110, 32, 89, 97, 111, 32, 50, 48, 49, 56, 45, 49, 49, 45, 49, 55, 58, 49, 51, 58, 51, 51, 58, 51, 51],[83, 112, 97, 114, 107]]"]`
  - SR 实际：`["[\"\",\"4561736f6e2059616f20323031382d31312d31373a31333a33333a3333\",\"537061726b\"]"]`
全部位置：
- s42a: binary_basic: 3

## 2. P1 Spark 报错而方言有结果（按 Spark 错误类聚类）

共 20 条，7 簇。每簇 3 条样本；全部位置见簇尾。

### spark error: DATATYPE_MISMATCH.MAP_FUNCTION_DIFF_TYPES（8 条）

模式计数：s35=2，s42a=2，s35a=2，s42=2
文件计数：`map`=8
建议：P1 Spark 报错而方言返回结果：按簇定性补类型/参数校验

样本（每簇最多 3 条）：
- `s35 map:8`
  - 语句：`select map_contains_key(map('1', 'a', '2', 'b'), 1)`
  - Spark 期望原文：`ERROR DATATYPE_MISMATCH.MAP_FUNCTION_DIFF_TYPES`
  - SR 实际：`["1"]`
- `s35 map:9`
  - 语句：`select map_contains_key(map(1, 'a', 2, 'b'), '1')`
  - Spark 期望原文：`ERROR DATATYPE_MISMATCH.MAP_FUNCTION_DIFF_TYPES`
  - SR 实际：`["1"]`
- `s42a map:8`
  - 语句：`select map_contains_key(map('1', 'a', '2', 'b'), 1)`
  - Spark 期望原文：`ERROR DATATYPE_MISMATCH.MAP_FUNCTION_DIFF_TYPES`
  - SR 实际：`["1"]`
全部位置：
- s35: map: 8,9
- s42a: map: 8,9
- s35a: map: 8,9
- s42: map: 8,9

### spark error: DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE（4 条）

模式计数：s35=1，s42a=2，s42=1
文件计数：`higher-order-functions`=2，`json-functions`=2
建议：P1 Spark 报错而方言返回结果：按簇定性补类型/参数校验

样本（每簇最多 3 条）：
- `s35 json-functions:48`
  - 语句：`select json_array_length(2)`
  - Spark 期望原文：`ERROR DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE`
  - SR 实际：`["1"]`
- `s42a higher-order-functions:58`
  - 语句：`select map_filter(map('a', 1, 'b', 2), array(true)) as map_filter_array_literal`
  - Spark 期望原文：`ERROR DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE`
  - SR 实际：`["{\"a\":1}"]`
- `s42a json-functions:48`
  - 语句：`select json_array_length(2)`
  - Spark 期望原文：`ERROR DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE`
  - SR 实际：`["1"]`
全部位置：
- s35: json-functions: 48
- s42a: higher-order-functions: 58; json-functions: 48
- s42: higher-order-functions: 58

### spark error: INVALID_PARAMETER_VALUE.BIT_POSITION_RANGE（2 条）

模式计数：s42a=2
文件计数：`bitwise`=2
建议：P1 Spark 报错而方言返回结果：按簇定性补类型/参数校验

样本（每簇最多 3 条）：
- `s42a bitwise:30`
  - 语句：`select getbit(11L, -1)`
  - Spark 期望原文：`ERROR INVALID_PARAMETER_VALUE.BIT_POSITION_RANGE`
  - SR 实际：`["0"]`
- `s42a bitwise:31`
  - 语句：`select getbit(11L, 64)`
  - Spark 期望原文：`ERROR INVALID_PARAMETER_VALUE.BIT_POSITION_RANGE`
  - SR 实际：`["1"]`
全部位置：
- s42a: bitwise: 30,31

### spark error: INVALID_PARAMETER_VALUE.PATTERN（2 条）

模式计数：s35=1，s42a=1
文件计数：`regexp-functions`=2
建议：P1 Spark 报错而方言返回结果：按簇定性补类型/参数校验

样本（每簇最多 3 条）：
- `s35 regexp-functions:31`
  - 语句：`SELECT regexp_extract_all('abc', col0, 1) FROM VALUES('], [') AS t(col0)`
  - Spark 期望原文：`ERROR INVALID_PARAMETER_VALUE.PATTERN`
  - SR 实际：`["NULL"]`
- `s42a regexp-functions:31`
  - 语句：`SELECT regexp_extract_all('abc', col0, 1) FROM VALUES('], [') AS t(col0)`
  - Spark 期望原文：`ERROR INVALID_PARAMETER_VALUE.PATTERN`
  - SR 实际：`["NULL"]`
全部位置：
- s35: regexp-functions: 31
- s42a: regexp-functions: 31

### spark error: Invalid bit position（2 条）

模式计数：s35=2
文件计数：`bitwise`=2
建议：P1 Spark 报错而方言返回结果：按簇定性补类型/参数校验

样本（每簇最多 3 条）：
- `s35 bitwise:30`
  - 语句：`select getbit(11L, -1)`
  - Spark 期望原文：`ERROR Invalid bit position: -1 is less than zero`
  - SR 实际：`["0"]`
- `s35 bitwise:31`
  - 语句：`select getbit(11L, 64)`
  - Spark 期望原文：`ERROR Invalid bit position: 64 exceeds the bit upper limit`
  - SR 实际：`["1"]`
全部位置：
- s35: bitwise: 30,31

### spark error: CAST_INVALID_INPUT（1 条）

模式计数：s42a=1
文件计数：`math`=1
建议：P1 Spark 报错而方言返回结果：按簇定性补类型/参数校验

样本（每簇最多 3 条）：
- `s42a math:71`
  - 语句：`SELECT POSITIVE("invalid")`
  - Spark 期望原文：`ERROR CAST_INVALID_INPUT`
  - SR 实际：`["NULL"]`
全部位置：
- s42a: math: 71

### spark error: USER_RAISED_EXCEPTION（1 条）

模式计数：s42a=1
文件计数：`misc-functions`=1
建议：P1 Spark 报错而方言返回结果：按簇定性补类型/参数校验

样本（每簇最多 3 条）：
- `s42a misc-functions:19`
  - 语句：`SELECT raise_error(NULL)`
  - Spark 期望原文：`ERROR USER_RAISED_EXCEPTION`
  - SR 实际：`["NULL"]`
全部位置：
- s42a: misc-functions: 19

## 3. P2 方言报错而 Spark 有结果（按报错正文聚类）

共 154 条，32 簇。每簇 3 条样本；全部位置见簇尾。

### dialect error: [PARSE_SYNTAX_ERROR] Syntax error at or near ? (no viable alternative at input ?).（33 条）

模式计数：s42a=33
文件计数：`listagg`=22，`mode`=11
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a listagg:9`
  - 语句：`SELECT listagg(col1) WITHIN GROUP (ORDER BY col1) FROM df`
  - Spark 期望原文：`["aabb"]`
  - SR 实际：`ERROR Getting syntax error at line 1, column 34. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near '(' (no viable alternative at input 'GROUP (').`
- `s42a mode:13`
  - 语句：`SELECT   mode() WITHIN GROUP (ORDER BY col),   mode() WITHIN GROUP (ORDER BY col DESC) FROM VALUES (null), (null), (null) AS tab(col)`
  - Spark 期望原文：`["NULL\tNULL"]`
  - SR 实际：`ERROR Getting syntax error at line 2, column 22. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near '(' (no viable alternative at input 'GROUP (').`
- `s42a listagg:10`
  - 语句：`SELECT listagg(col1) WITHIN GROUP (ORDER BY col1 DESC) FROM df`
  - Spark 期望原文：`["bbaa"]`
  - SR 实际：`ERROR Getting syntax error at line 1, column 34. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near '(' (no viable alternative at input 'GROUP (').`
全部位置：
- s42a: listagg: 9,10,11,12,13,15,16,17,22,23,24,25,26,27,28,29,30,31,32,33,34,35; mode: 13,14,15,16,17,18,19,20,21,26,27

### dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: json_object_keys(varchar).（22 条）

模式计数：s35=11，s42a=11
文件计数：`json-functions`=22
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s35 json-functions:61`
  - 语句：`select json_object_keys('')`
  - Spark 期望原文：`["NULL"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 26. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: json_object_keys(varchar).`
- `s35 json-functions:62`
  - 语句：`select json_object_keys('{}')`
  - Spark 期望原文：`["[]"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 28. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: json_object_keys(varchar).`
- `s35 json-functions:63`
  - 语句：`select json_object_keys('{"key": 1}')`
  - Spark 期望原文：`["[\"key\"]"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 36. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: json_object_keys(varchar).`
全部位置：
- s35: json-functions: 61,62,63,64,65,66,67,68,69,70,71
- s42a: json-functions: 61,62,63,64,65,66,67,68,69,70,71

### dialect error: ERROR Vectorized engine does not support the operator, node_type: N backend [id=N] [（16 条）

模式计数：s35=4，s42a=4，s35a=4，s42=4
文件计数：`higher-order-functions`=16
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s35 higher-order-functions:4`
  - 语句：`select transform(ys, y -> y * y) as v from nested`
  - Spark 期望原文：`["[1024,9409]", "[144]", "[5929,5776]"]`
  - SR 实际：`ERROR Vectorized engine does not support the operator, node_type: 1 backend [id=10001] [`
- `s35 higher-order-functions:5`
  - 语句：`select transform(ys, (y, i) -> y + i) as v from nested`
  - Spark 期望原文：`["[12]", "[32,98]", "[77,-75]"]`
  - SR 实际：`ERROR Vectorized engine does not support the operator, node_type: 1 backend [id=10001] [`
- `s35 higher-order-functions:32`
  - 语句：`select transform(ys, all -> all * all) as v from values (array(32, 97)) as t(ys)`
  - Spark 期望原文：`["[1024,9409]"]`
  - SR 实际：`ERROR Vectorized engine does not support the operator, node_type: 1 backend [id=10001] [`
全部位置：
- s35: higher-order-functions: 4,5,32,33
- s42a: higher-order-functions: 4,5,32,33
- s35a: higher-order-functions: 4,5,32,33
- s42: higher-order-functions: 4,5,32,33

### dialect error: Unknown table ?.（12 条）

模式计数：s35=6，s42a=6
文件计数：`percentiles`=12
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s35 percentiles:24`
  - 语句：`SELECT   percentile_cont(0.25) WITHIN GROUP (ORDER BY dt),   percentile_cont(0.25) WITHIN GROUP (ORDER BY dt DESC) FROM intervals`
  - Spark 期望原文：`["0-10\t2-6"]`
  - SR 实际：`ERROR Getting analyzing error. Detail message: Unknown table 'sqltest_replay_s35_percentiles.intervals'.`
- `s35 percentiles:25`
  - 语句：`SELECT   k,   percentile_cont(0.25) WITHIN GROUP (ORDER BY ym),   percentile_cont(0.25) WITHIN GROUP (ORDER BY ym DESC) FROM intervals GROUP BY k ORDER BY k`
  - Spark 期望原文：`["0\t0 00:00:10.000000000\t0 00:00:30.000000000", "1\t0 00:00:12.500000000\t0 00:00:17.500000000", "2\t0 00:00:17.500000000\t0 00:00:26.250000000", "3\t0 00:01:00.000000000\t0 00:01:00.000000000", "4\tNULL\tNULL"]`
  - SR 实际：`ERROR Getting analyzing error. Detail message: Unknown table 'sqltest_replay_s35_percentiles.intervals'.`
- `s35 percentiles:26`
  - 语句：`SELECT   k,   percentile_cont(0.25) WITHIN GROUP (ORDER BY dt2),   percentile_cont(0.25) WITHIN GROUP (ORDER BY dt2 DESC) FROM intervals GROUP BY k ORDER BY k`
  - Spark 期望原文：`["0\t0 00:10:00.000000000\t0 00:30:00.000000000", "1\t0 00:12:30.000000000\t0 00:17:30.000000000", "2\t0 00:17:30.000000000\t0 00:26:15.000000000", "3\t0 01:00:00.000000000\t0 01:00:00.000000000", "4\tNULL\tNULL"]`
  - SR 实际：`ERROR Getting analyzing error. Detail message: Unknown table 'sqltest_replay_s35_percentiles.intervals'.`
全部位置：
- s35: percentiles: 24,25,26,30,31,32
- s42a: percentiles: 36,37,38,42,43,44

### dialect error: array subscript must have type integer.（12 条）

模式计数：s35=3，s42a=3，s35a=3，s42=3
文件计数：`array`=12
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s35 array:18`
  - 语句：`select elt(null, '123', '456')`
  - Spark 期望原文：`["NULL"]`
  - SR 实际：`ERROR Getting analyzing error at line 1, column 11. Detail message: array subscript must have type integer.`
- `s35 array:19`
  - 语句：`select elt(null, '123', null)`
  - Spark 期望原文：`["NULL"]`
  - SR 实际：`ERROR Getting analyzing error at line 1, column 11. Detail message: array subscript must have type integer.`
- `s35 array:37`
  - 语句：`select get(array(1, 2, 3), null)`
  - Spark 期望原文：`["NULL"]`
  - SR 实际：`ERROR Getting analyzing error at line 1, column 27. Detail message: array subscript must have type integer.`
全部位置：
- s35: array: 18,19,37
- s42a: array: 18,19,37
- s35a: array: 18,19,37
- s42: array: 18,19,37

### dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: max_by(varchar, int(N), int(N)).（7 条）

模式计数：s42a=7
文件计数：`max-min-by-k`=7
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a max-min-by-k:1`
  - 语句：`SELECT max_by(name, score, 3) FROM basic_data`
  - Spark 期望原文：`["[\"Dave\",\"Bob\",\"Eve\"]"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 28. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: max_by(varchar, int(11), int(11)).`
- `s42a max-min-by-k:3`
  - 语句：`SELECT max_by(name, score, 1) FROM basic_data`
  - Spark 期望原文：`["[\"Dave\"]"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 28. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: max_by(varchar, int(11), int(11)).`
- `s42a max-min-by-k:5`
  - 语句：`SELECT max_by(name, score, 10) FROM basic_data`
  - Spark 期望原文：`["[\"Dave\",\"Bob\",\"Eve\",\"Alice\",\"Carol\"]"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 29. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: max_by(varchar, int(11), int(11)).`
全部位置：
- s42a: max-min-by-k: 1,3,5,8,11,14,22

### dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: min_by(varchar, int(N), int(N)).（6 条）

模式计数：s42a=6
文件计数：`max-min-by-k`=6
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a max-min-by-k:2`
  - 语句：`SELECT min_by(name, score, 3) FROM basic_data`
  - Spark 期望原文：`["[\"Carol\",\"Alice\",\"Eve\"]"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 28. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: min_by(varchar, int(11), int(11)).`
- `s42a max-min-by-k:4`
  - 语句：`SELECT min_by(name, score, 1) FROM basic_data`
  - Spark 期望原文：`["[\"Carol\"]"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 28. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: min_by(varchar, int(11), int(11)).`
- `s42a max-min-by-k:6`
  - 语句：`SELECT min_by(name, score, 10) FROM basic_data`
  - Spark 期望原文：`["[\"Carol\",\"Alice\",\"Eve\",\"Bob\",\"Dave\"]"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 29. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: min_by(varchar, int(11), int(11)).`
全部位置：
- s42a: max-min-by-k: 2,4,6,9,12,15

### dialect error: [SYNTAX_DISCONTINUED.BANG_EQUALS_NOT] Support of the clause or keyword: ! has been discontinued in t（5 条）

模式计数：s42a=5
文件计数：`predicate-functions`=5
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a predicate-functions:89`
  - 语句：`select 1 ! between 0 and 2`
  - Spark 期望原文：`["false"]`
  - SR 实际：`ERROR Getting analyzing error at line 1, column 9. Detail message: [SYNTAX_DISCONTINUED.BANG_EQUALS_NOT] Support of the clause or keyword: ! has been discontinued in this context. The '!' keyword is only supported as an alias for the prefix operator 'NOT'. Use the 'NOT' keyword instead for infix clauses such as `NOT LIKE`, `NOT IN`, `NOT BETWEEN`, etc. To re-enable the '!' keyword, set "spark.sql.legacy`
- `s42a predicate-functions:90`
  - 语句：`select 1 ! in (3, 4)`
  - Spark 期望原文：`["true"]`
  - SR 实际：`ERROR Getting analyzing error at line 1, column 9. Detail message: [SYNTAX_DISCONTINUED.BANG_EQUALS_NOT] Support of the clause or keyword: ! has been discontinued in this context. The '!' keyword is only supported as an alias for the prefix operator 'NOT'. Use the 'NOT' keyword instead for infix clauses such as `NOT LIKE`, `NOT IN`, `NOT BETWEEN`, etc. To re-enable the '!' keyword, set "spark.sql.legacy`
- `s42a predicate-functions:91`
  - 语句：`select 'hello' ! like 'world'`
  - Spark 期望原文：`["true"]`
  - SR 实际：`ERROR Getting analyzing error at line 1, column 15. Detail message: [SYNTAX_DISCONTINUED.BANG_EQUALS_NOT] Support of the clause or keyword: ! has been discontinued in this context. The '!' keyword is only supported as an alias for the prefix operator 'NOT'. Use the 'NOT' keyword instead for infix clauses such as `NOT LIKE`, `NOT IN`, `NOT BETWEEN`, etc. To re-enable the '!' keyword, set "spark.sql.legac`
全部位置：
- s42a: predicate-functions: 89,90,91,92,93

### dialect error: ERROR table function not support null parameter（4 条）

模式计数：s42a=4
文件计数：`generators`=4
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a generators:9`
  - 语句：`SELECT explode(cast (null as array<int>))`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR table function not support null parameter`
- `s42a generators:18`
  - 语句：`SELECT explode_outer(cast (null as array<int>))`
  - Spark 期望原文：`["NULL"]`
  - SR 实际：`ERROR table function not support null parameter`
- `s42a generators:27`
  - 语句：`SELECT posexplode(cast (null as array<int>))`
  - Spark 期望原文：`[]`
  - SR 实际：`ERROR table function not support null parameter`
全部位置：
- s42a: generators: 9,18,27,36

### dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: ilike(varchar, varchar).（4 条）

模式计数：s35=2，s42a=2
文件计数：`ilike`=4
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s35 ilike:15`
  - 语句：`select ilike('\__', '\\\__')`
  - Spark 期望原文：`["true"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 27. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: ilike(varchar, varchar).`
- `s35 ilike:16`
  - 语句：`select ilike('\\\__', '%\\%\%')`
  - Spark 期望原文：`["false"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 30. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: ilike(varchar, varchar).`
- `s42a ilike:15`
  - 语句：`select ilike('\__', '\\\__')`
  - Spark 期望原文：`["true"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 27. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: ilike(varchar, varchar).`
全部位置：
- s35: ilike: 15,16
- s42a: ilike: 15,16

### dialect error: Column ? cannot be resolved.（2 条）

模式计数：s42a=2
文件计数：`struct`=2
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a struct:11`
  - 语句：`SELECT STRUCT(1 AS a) AS b, b AS c GROUP BY b`
  - Spark 期望原文：`["{\"a\":1}\t{\"a\":1}"]`
  - SR 实际：`ERROR Getting analyzing error. Detail message: Column 'b' cannot be resolved.`
- `s42a struct:12`
  - 语句：`SELECT STRUCT(col1 AS a) AS b, b AS c FROM VALUES(1) GROUP BY b`
  - Spark 期望原文：`["{\"a\":1}\t{\"a\":1}"]`
  - SR 实际：`ERROR Getting analyzing error. Detail message: Column 'b' cannot be resolved.`
全部位置：
- s42a: struct: 11,12

### dialect error: ERROR Invalid regex expression: (?=[^ ]*[a-z])(?=[^ ]*[N-N])[^ ]+ backend [id=N] [（2 条）

模式计数：s35=1，s42a=1
文件计数：`regexp-functions`=2
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s35 regexp-functions:52`
  - 语句：`SELECT regexp_count('passwd7 plain A1234 a1234', '(?=[^ ]*[a-z])(?=[^ ]*[0-9])[^ ]+')`
  - Spark 期望原文：`["2"]`
  - SR 实际：`ERROR Invalid regex expression: (?=[^ ]*[a-z])(?=[^ ]*[0-9])[^ ]+ backend [id=10001] [`
- `s42a regexp-functions:52`
  - 语句：`SELECT regexp_count('passwd7 plain A1234 a1234', '(?=[^ ]*[a-z])(?=[^ ]*[0-9])[^ ]+')`
  - Spark 期望原文：`["2"]`
  - SR 实际：`ERROR Invalid regex expression: (?=[^ ]*[a-z])(?=[^ ]*[0-9])[^ ]+ backend [id=10001] [`
全部位置：
- s35: regexp-functions: 52
- s42a: regexp-functions: 52

### dialect error: Map key doesn't support type: struct<? int(N), ? int(N)>.（2 条）

模式计数：s35=1，s42a=1
文件计数：`json-functions`=2
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s35 json-functions:3`
  - 语句：`select to_json(map(named_struct('a', 1, 'b', 2), named_struct('a', 1, 'b', 2)))`
  - Spark 期望原文：`["{\"[1,2]\":{\"a\":1,\"b\":2}}"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 15 to line 1, column 77. Detail message: Map key doesn't support type: struct<`a` int(11), `b` int(11)>.`
- `s42a json-functions:3`
  - 语句：`select to_json(map(named_struct('a', 1, 'b', 2), named_struct('a', 1, 'b', 2)))`
  - Spark 期望原文：`["{\"[1,2]\":{\"a\":1,\"b\":2}}"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 15 to line 1, column 77. Detail message: Map key doesn't support type: struct<`a` int(11), `b` int(11)>.`
全部位置：
- s35: json-functions: 3
- s42a: json-functions: 3

### dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: inline(array<struct<? int(N), ? varchar>>)（2 条）

模式计数：s42a=2
文件计数：`generators`=2
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a generators:37`
  - 语句：`SELECT inline(array(struct(1, 'a')))`
  - Spark 期望原文：`["1\ta"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 35. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: inline(array<struct<`col1` int(11), `col2` varchar>>).`
- `s42a generators:39`
  - 语句：`SELECT inline(array(struct(a, 'a'), struct(a, 'b'))) FROM testData`
  - Spark 期望原文：`["1\ta", "1\ta", "1\tb", "1\tb", "2\ta", "2\ta", "2\tb", "2\tb", "3\ta", "3\ta", "3\ta", "3\tb", "3\tb", "3\tb", "NULL\ta", "NULL\ta", "NULL\tb", "NULL\tb"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 51. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: inline(array<struct<`a` int(11), `col2` varchar>>).`
全部位置：
- s42a: generators: 37,39

### dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: inline_outer(array<struct<? int(N), ? varc（2 条）

模式计数：s42a=2
文件计数：`generators`=2
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a generators:44`
  - 语句：`SELECT inline_outer(array(struct(1, 'a')))`
  - Spark 期望原文：`["1\ta"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 41. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: inline_outer(array<struct<`col1` int(11), `col2` varchar>>).`
- `s42a generators:46`
  - 语句：`SELECT inline_outer(array(struct(a, 'a'), struct(a, 'b'))) FROM testData`
  - Spark 期望原文：`["1\ta", "1\ta", "1\tb", "1\tb", "2\ta", "2\ta", "2\tb", "2\tb", "3\ta", "3\ta", "3\ta", "3\tb", "3\tb", "3\tb", "NULL\ta", "NULL\ta", "NULL\tb", "NULL\tb"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 57. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: inline_outer(array<struct<`a` int(11), `col2` varchar>>).`
全部位置：
- s42a: generators: 44,46

### dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: json_object_keys(NULL_TYPE).（2 条）

模式计数：s35=1，s42a=1
文件计数：`json-functions`=2
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s35 json-functions:59`
  - 语句：`select json_object_keys(null)`
  - Spark 期望原文：`["NULL"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 28. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: json_object_keys(NULL_TYPE).`
- `s42a json-functions:59`
  - 语句：`select json_object_keys(null)`
  - Spark 期望原文：`["NULL"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 28. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: json_object_keys(NULL_TYPE).`
全部位置：
- s35: json-functions: 59
- s42a: json-functions: 59

### dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: transform_values(map<varchar,int(N)>, arra（2 条）

模式计数：s42a=1，s42=1
文件计数：`higher-order-functions`=2
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a higher-order-functions:78`
  - 语句：`select transform_values(map('a', 1, 'b', 2), array('new_value')) as transform_values_array_literal`
  - Spark 期望原文：`["{\"a\":[\"new_value\"],\"b\":[\"new_value\"]}"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 63. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: transform_values(map<varchar,int(11)>, array<varchar>).`
- `s42 higher-order-functions:78`
  - 语句：`select transform_values(map('a', 1, 'b', 2), array('new_value')) as transform_values_array_literal`
  - Spark 期望原文：`["{\"a\":[\"new_value\"],\"b\":[\"new_value\"]}"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 63. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: transform_values(map<varchar,int(11)>, array<varchar>).`
全部位置：
- s42a: higher-order-functions: 78
- s42: higher-order-functions: 78

### dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: transform_values(map<varchar,int(N)>, int(（2 条）

模式计数：s42a=1，s42=1
文件计数：`higher-order-functions`=2
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a higher-order-functions:75`
  - 语句：`select transform_values(map('a', 1, 'b', 2), 999) as transform_values_int_literal`
  - Spark 期望原文：`["{\"a\":999,\"b\":999}"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 48. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: transform_values(map<varchar,int(11)>, int(11)).`
- `s42 higher-order-functions:75`
  - 语句：`select transform_values(map('a', 1, 'b', 2), 999) as transform_values_int_literal`
  - Spark 期望原文：`["{\"a\":999,\"b\":999}"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 48. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: transform_values(map<varchar,int(11)>, int(11)).`
全部位置：
- s42a: higher-order-functions: 75
- s42: higher-order-functions: 75

### dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: transform_values(map<varchar,int(N)>, map<（2 条）

模式计数：s42a=1，s42=1
文件计数：`higher-order-functions`=2
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a higher-order-functions:76`
  - 语句：`select transform_values(map('a', 1, 'b', 2), map('new', 'value')) as transform_values_map_literal`
  - Spark 期望原文：`["{\"a\":{\"new\":\"value\"},\"b\":{\"new\":\"value\"}}"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 64. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: transform_values(map<varchar,int(11)>, map<varchar,varchar>).`
- `s42 higher-order-functions:76`
  - 语句：`select transform_values(map('a', 1, 'b', 2), map('new', 'value')) as transform_values_map_literal`
  - Spark 期望原文：`["{\"a\":{\"new\":\"value\"},\"b\":{\"new\":\"value\"}}"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 64. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: transform_values(map<varchar,int(11)>, map<varchar,varchar>).`
全部位置：
- s42a: higher-order-functions: 76
- s42: higher-order-functions: 76

### dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: transform_values(map<varchar,int(N)>, stru（2 条）

模式计数：s42a=1，s42=1
文件计数：`higher-order-functions`=2
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a higher-order-functions:77`
  - 语句：`select transform_values(map('a', 1, 'b', 2), struct('val', 999)) as transform_values_struct_literal`
  - Spark 期望原文：`["{\"a\":{\"col1\":\"val\",\"col2\":999},\"b\":{\"col1\":\"val\",\"col2\":999}}"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 63. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: transform_values(map<varchar,int(11)>, struct<`col1` varchar, `col2` int(11)>).`
- `s42 higher-order-functions:77`
  - 语句：`select transform_values(map('a', 1, 'b', 2), struct('val', 999)) as transform_values_struct_literal`
  - Spark 期望原文：`["{\"a\":{\"col1\":\"val\",\"col2\":999},\"b\":{\"col1\":\"val\",\"col2\":999}}"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 63. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: transform_values(map<varchar,int(11)>, struct<`col1` varchar, `col2` int(11)>).`
全部位置：
- s42a: higher-order-functions: 77
- s42: higher-order-functions: 77

### dialect error: array_sort should have only one input.（2 条）

模式计数：s42a=1，s42=1
文件计数：`higher-order-functions`=2
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a higher-order-functions:39`
  - 语句：`select array_sort(array(3, 1, 2), 1) as array_sort_int_literal`
  - Spark 期望原文：`["[3,1,2]"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 35. Detail message: array_sort should have only one input.`
- `s42 higher-order-functions:39`
  - 语句：`select array_sort(array(3, 1, 2), 1) as array_sort_int_literal`
  - Spark 期望原文：`["[3,1,2]"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 35. Detail message: array_sort should have only one input.`
全部位置：
- s42a: higher-order-functions: 39
- s42: higher-order-functions: 39

### dialect error: No matching function with signature: max_by(varchar, decimal(N, N), int(N))..（1 条）

模式计数：s42a=1
文件计数：`max-min-by-k`=1
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a max-min-by-k:17`
  - 语句：`SELECT max_by(name, score, 2) FROM typed_data`
  - Spark 期望原文：`["[\"b\",\"a\"]"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 28. Detail message: No matching function with signature: max_by(varchar, decimal(2, 1), int(11))..`
全部位置：
- s42a: max-min-by-k: 17

### dialect error: No matching function with signature: min_by(varchar, decimal(N, N), int(N))..（1 条）

模式计数：s42a=1
文件计数：`max-min-by-k`=1
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a max-min-by-k:18`
  - 语句：`SELECT min_by(name, score, 2) FROM typed_data`
  - Spark 期望原文：`["[\"c\",\"a\"]"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 28. Detail message: No matching function with signature: min_by(varchar, decimal(2, 1), int(11))..`
全部位置：
- s42a: max-min-by-k: 18

### dialect error: [PARSE_SYNTAX_ERROR] Syntax error at or near ? (mismatched input ? expecting {?, ?}).（1 条）

模式计数：s42a=1
文件计数：`listagg`=1
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a listagg:38`
  - 语句：`SELECT grp, hex(listagg(DISTINCT col, X'2C') WITHIN GROUP (ORDER BY col)) FROM VALUES (1, X'AA'), (1, X'BB'), (1, X'AA'), (2, X'CC'), (2, X'CC') AS t(grp, col) GROUP BY grp`
  - Spark 期望原文：`["1\tAA2CBB", "2\tCC"]`
  - SR 实际：`ERROR Getting syntax error at line 1, column 45. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'WITHIN' (mismatched input 'WITHIN' expecting {')', ','}).`
全部位置：
- s42a: listagg: 38

### dialect error: [PARSE_SYNTAX_ERROR] Syntax error at or near ? (no viable alternative at input ?2C?).（1 条）

模式计数：s42a=1
文件计数：`listagg`=1
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a listagg:36`
  - 语句：`WITH t(col) AS (SELECT listagg(DISTINCT col1, X'2C') WITHIN GROUP (ORDER BY col1) FROM (VALUES (X'DEAD'), (X'BEEF'), (X'DEAD'), (X'CAFE'))) SELECT len(col), regexp_count(hex(col), hex(X'DEAD')), regexp_count(hex(col), hex(X'BEEF')), regexp_count(hex(col), hex(X'CAFE')) FROM t`
  - Spark 期望原文：`["8\t1\t1\t1"]`
  - SR 实际：`ERROR Getting syntax error at line 1, column 66. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near '(' (no viable alternative at input 'WITH t(col) AS (SELECT listagg(DISTINCT col1, X'2C') WITHIN GROUP (').`
全部位置：
- s42a: listagg: 36

### dialect error: [PARSE_SYNTAX_ERROR] Syntax error at or near ? (no viable alternative at input ?7C?).（1 条）

模式计数：s42a=1
文件计数：`listagg`=1
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a listagg:37`
  - 语句：`WITH t(col) AS (SELECT listagg(DISTINCT col1, X'7C') WITHIN GROUP (ORDER BY col1) FROM (VALUES (X'BB'), (X'AA'), (NULL), (X'BB'))) SELECT len(col), regexp_count(hex(col), hex(X'AA')), regexp_count(hex(col), hex(X'BB')) FROM t`
  - Spark 期望原文：`["3\t1\t1"]`
  - SR 实际：`ERROR Getting syntax error at line 1, column 66. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near '(' (no viable alternative at input 'WITH t(col) AS (SELECT listagg(DISTINCT col1, X'7C') WITHIN GROUP (').`
全部位置：
- s42a: listagg: 37

### dialect error: [PARSE_SYNTAX_ERROR] Syntax error at or near ? (no viable alternative at input ?|?).（1 条）

模式计数：s42a=1
文件计数：`listagg`=1
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a listagg:14`
  - 语句：`WITH t(col) AS (SELECT listagg(col1, '|') WITHIN GROUP (ORDER BY col2 DESC) FROM df) SELECT (col == 'b|a|b|a') || (col == 'b|b|a|a') FROM t`
  - Spark 期望原文：`["truefalse"]`
  - SR 实际：`ERROR Getting syntax error at line 1, column 55. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near '(' (no viable alternative at input 'WITH t(col) AS (SELECT listagg(col1, '|') WITHIN GROUP (').`
全部位置：
- s42a: listagg: 14

### dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: inline(array<struct<? NULL_TYPE, ? varchar（1 条）

模式计数：s42a=1
文件计数：`generators`=1
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a generators:38`
  - 语句：`SELECT inline(array(struct(null, 'a'), struct(null, 'b')))`
  - Spark 期望原文：`["NULL\ta", "NULL\tb"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 57. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: inline(array<struct<`col1` NULL_TYPE, `col2` varchar>>).`
全部位置：
- s42a: generators: 38

### dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: inline_outer(array<struct<? NULL_TYPE, ? v（1 条）

模式计数：s42a=1
文件计数：`generators`=1
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a generators:45`
  - 语句：`SELECT inline_outer(array(struct(null, 'a'), struct(null, 'b')))`
  - Spark 期望原文：`["NULL\ta", "NULL\tb"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 63. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: inline_outer(array<struct<`col1` NULL_TYPE, `col2` varchar>>).`
全部位置：
- s42a: generators: 45

### dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: max(struct<? int(N)>).（1 条）

模式计数：s42a=1
文件计数：`struct`=1
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a struct:13`
  - 语句：`SELECT MAX(STRUCT(1 AS a)), 2 AS b, b AS c GROUP BY b`
  - Spark 期望原文：`["{\"a\":1}\t2\t2"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 25. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: max(struct<`a` int(11)>).`
全部位置：
- s42a: struct: 13

### dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: max_by(varchar, date, int(N)).（1 条）

模式计数：s42a=1
文件计数：`max-min-by-k`=1
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a max-min-by-k:20`
  - 语句：`SELECT max_by(event, event_date, 2) FROM date_data`
  - Spark 期望原文：`["[\"event2\",\"event3\"]"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: max_by(varchar, date, int(11)).`
全部位置：
- s42a: max-min-by-k: 20

### dialect error: [UNRESOLVED_ROUTINE] No matching function with signature: min_by(varchar, date, int(N)).（1 条）

模式计数：s42a=1
文件计数：`max-min-by-k`=1
建议：P2 方言报错而 Spark 有结果：按簇定性（低成本实现/误报错修，高成本归 unsupported/文档）

样本（每簇最多 3 条）：
- `s42a max-min-by-k:21`
  - 语句：`SELECT min_by(event, event_date, 2) FROM date_data`
  - Spark 期望原文：`["[\"event1\",\"event3\"]"]`
  - SR 实际：`ERROR Getting analyzing error from line 1, column 7 to line 1, column 34. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: min_by(varchar, date, int(11)).`
全部位置：
- s42a: max-min-by-k: 21

## 4. 观察与建议

- `listagg` 的 P2 最大簇为 `WITHIN GROUP` 解析失败（33 条），属语法/函数解析缺失；`json_object_keys`（11 条）、`max_by`/`min_by`（共 17 条）为未实现函数，`percentiles` 的 6 条 Unknown table 来自 setup 连带，建议按 blocked/setup 处理。
- `higher-order-functions` 的 `transform_keys` 结果不同（P0）在四个模式均存在，需对照 Spark 映射键处理；`transform` 的 Vectorized engine 报错（P2 共 12 条）为方言执行路径问题。
- `json-functions` 的 `json_array_length` 空串/非数组返回 NULL/1 的差异（P0 4 条）与 `json_object_keys` 缺失可一并归 JSON 函数簇评估。
- `binary*` 仅在 s42a 出现 P0（15 条），为 BINARY 显示/字面量结果格式差异；`url-functions:9` 为 `url_encode` 的 `+`/`%20` 编码差异。
- `map_contains_key` 类型不匹配（P1 8 条跨四模式）与 `bitwise.getbit` 越界（P1 8 条）为类型检查/边界校验；`elt(null,...)` 在 array 文件报 `array subscript must have type integer`（P2 12 条）为 null 索引处理。
- 本轮只读，所有分类待需求负责人审查后交审计代理；未改 FE/BE、未 sync。

