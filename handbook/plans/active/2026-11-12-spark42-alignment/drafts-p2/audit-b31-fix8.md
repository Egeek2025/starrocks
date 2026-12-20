# 第 31 批 fix8:R3 的 P2 + R4 的 P0/P1(+ R4 P2 的 json_object_keys)(审计代理,2026-12-20)

- 依据:`audit-b31-R3.md` 第 3 节、`audit-b31-R4.md` 第 1–3 节。
- 起点：直接在 port41 工作树改,HEAD `5ba982a1b14`;未编译、未提交。
- 撤改项:P31-58..69。
- 实测：每一簇都在本机 Spark 3.5.2(JDK 17)和 4.2.0(JDK 21)上、ANSI 开和关各跑一次。
- 集群核对(当前部署 b31fix7c):新写法先用原生 StarRocks 等价表达式跑过，分析期才有的检查除外。临时库 `b31tmp_f8` 已 `drop database force`,复查 `show databases like 'b31tmp%'` 为空。

## 1. R4 P0(28 条 / 17 簇)

| 簇 | 条数 | 定性 | 处理 |
|---|---|---|---|
| `json_array_length('')`、`('{"key":..}')` 为 NULL;`assert_true(true)` 为 NULL | 7 | 缺陷 | P31-60、P31-58 |
| `transform_keys` 行文本 `{10:5,12:6,8:4}` 与 `{8:4,10:5,12:6}` | 4 | 显示约定，不是值的差异：spark-sql CLI(HiveResult)把 map 的项按文本排序后输出;两边的 map 内容相同 | 建议 harness 比较 map 时按项排序后再比;方言不改 |
| `url_encode` 空格编成 `+` | 2 | 缺陷：Spark 用 java.net.URLEncoder | P31-59 |
| binary*(`X''`、`X'45..'`、`CAST('Spark' AS BINARY)`、BINARY 的 array) | 15 | 已知差异:`spark.sql.binaryOutputStyle`(4.2)是 Spark 客户端的显示选项;array<binary> 按 JSON 十六进制显示 | 新增文档条目 |

## 2. R4 P1(20 条 / 7 簇),全部修复

| 簇 | 条数 | 处理 |
|---|---|---|
| map_contains_key 的 MAP_FUNCTION_DIFF_TYPES | 8 | P31-62:用 TypeCoercion.findTightestCommonType 检查(任何 ANSI 设置下都是这条规则);NULL 键报 NULL_TYPE |
| json_array_length(2) 的 UNEXPECTED_INPUT_TYPE | 2 | P31-60 |
| map_filter(map, array(true)) 的 UNEXPECTED_INPUT_TYPE | 2 | P31-68:第二个参数不是 lambda 时，在 Spark 里它是 lambda 的函数体，必须是 BOOLEAN |
| getbit 越界(4.2 为 BIT_POSITION_RANGE,3.5 为 "Invalid bit position") | 4 | P31-61:上限按值的类型取，8/16/32/64 位;列形式的位置也覆盖 |
| regexp_extract_all 的非法 pattern(列) | 2 | P31-65:列 pattern 在运行期报错，常量 pattern 在分析期用 Java 编译检查 |
| POSITIVE("invalid") ANSI 下 CAST_INVALID_INPUT | 1 | P31-63:STRING 按 Spark 的规则转 DOUBLE,ANSI 下严格转换(negative 同样处理) |
| raise_error(NULL) 的 USER_RAISED_EXCEPTION | 1 | P31-58:NULL 消息显示为 `null`;4.2 加 `[USER_RAISED_EXCEPTION] ... SQLSTATE: P0001`,所以 misc-functions:20 `raise_error(1)` 的错误类也会对上 |

## 3. R3 P2(176 条 / 13 簇)

| 簇 | 条数 | 处理 |
|---|---|---|
| P2-01 extract 的 Unknown table | 134 | unsupported:setup 里的 `interval 10 year 20 month` 是 INTERVAL 值，文档"Unsupported"一节已有(INTERVAL values) |
| P2-02/05/06:date/timestamp 减 STRING(ANSI) | 18 | P31-64:误报错，改为 unsupported("Spark interval result is not supported yet")。ANSI 下 Spark 把 STRING 转成另一边的类型，结果是 interval;非 ANSI 下两边都报错，与 Spark 一致 |
| P2-03/04/08 年份超出 1..9999 | 14 | known(已有条目) |
| P2-07 `col.a` 取 NULL 值的字段(4.2) | 2 | 新增已知差异(列解析在原生代码里) |
| P2-09/10 to_timestamp_ltz/ntz 带格式 | 4 | P31-66,走 spark_to_timestamp |
| P2-11 `col[0]`、`col['key']` 取 NULL 值的下标(4.2) | 2 | P31-67:返回 NULL;3.5 Spark 报 INVALID_EXTRACT_BASE_FIELD_TYPE,方言保留原有报错 |
| P2-12 CREATE TABLE 第一列是 STRUCT | 1 | known(已有条目"The first column of a CREATE TABLE") |
| P2-13 LEGACY 下 `yyyy-dd-DDD` 在 ANSI 中报错 | 1 | known,在 fix7 的条目里补了 ANSI 下的说明 |
| datetime-parsing-invalid:0 long overflow | 4 | known(fix7 已写) |

## 4. R4 P2 中量大的三簇

- **json_object_keys(22 条)**:P31-69,已实现。
  - 写法是 `CAST(json_keys(parse_json(x)) AS ARRAY<STRING>)`:非对象、空串、解析失败都返回 NULL,`{}` 返回 `[]`。参数必须是 STRING。
  - 已知差异(写入文档):键会排序并去重;对象后面还有文本时返回 NULL。
  - 本组用例的键恰好都已有序，所以全部能对上。
- **listagg / mode WITHIN GROUP(33 条)**:留给 fix9。
  - 要改 Spark 语法 `fe-grammar-spark/.../SparkSqlBaseParser.g4`:`functionCall` 后面要接 `WITHIN GROUP (ORDER BY ...)`,现在只有 percentile 支持这一写法。
  - 还要实现的语义:listagg 的分隔符(默认空串)、DISTINCT、NULL 跳过、全为 NULL 时返回 NULL;mode() 按 ORDER BY 方向打破平局。
  - 成本高于"低成本"一档。
- **transform 的 "Vectorized engine does not support the operator"(16 条)**:留给 fix9。
  - 集群实测：原生 `array_map(y -> y * y, ys)` 正常;方言 `transform(ys, y -> y + 1)` 的计划是 `array_map[... cast(y as BIGINT) + 1 ...; result: ARRAY<INVALID_TYPE>]`。
  - 也就是说，方言对 lambda 函数体做了算术改写，改写之后 array_map 的返回类型没有重新推导，成了 INVALID_TYPE。
  - `transform(ys, y -> y)`、`filter(ys, y -> y > 40)` 正常。
  - 要改 lambda 内的方言算术改写，或改写后重新推导高阶函数的类型，属于分析器层面的改动，需要单独诊断。

## 5. 实测要点

**json_array_length**:
- `''`、`'{"key":"x"}'`、`'[1,2'`、`'1'`、`'"a"'` 都返回 NULL;`'[1,[2]]'` 为 2,`'  [1] '` 为 1,`'[]'` 为 0;
- 两个版本、两种 ANSI 设置结果相同;
- 集群上 `if(starts_with(ltrim(x), '['), json_length(x), NULL)` 的结果与此一致。

**assert_true**:
- 4.2 的消息为 `'false' is not true!`、`'NULL' is not true!`、`custom`,带 USER_RAISED_EXCEPTION;
- 3.5 是 RuntimeException,NULL 的消息为 `'null' is not true!`;
- typeof 为 void。
- 写法 `raise_error(if(x, NULL, msg))`:集群上 x 为真时返回 NULL,为假或 NULL 时报错。

**url_encode**:
- 用全部可打印 ASCII 字符比对：只有空格(`+` 与 `%20`)、`*`、`~` 三处不同;
- 集群上做三次替换后与 Spark 一致。

**getbit**:
- 上限按类型:tinyint 8、smallint 16、int 32、bigint 64;
- 位置是列时也报错，位置为 NULL 时返回 NULL;`getbit(1.5, 1)` 报 UNEXPECTED_INPUT_TYPE;
- 集群上 64 报错,1 和 NULL 正常。

**map_contains_key**:
- `map<string>` 配 int 键报错;`map<int>` 配 bigint 键、`map<double>` 配 int 键可以通过;NULL 键报 NULL_TYPE。

**regexp**:
- `('], [')` 和 `('(')`:常量与列在两个版本中都报 INVALID_PARAMETER_VALUE.PATTERN;
- 集群上 `VALUES` 列配 CASE + raise_error 时报错,`'b'` 返回 `["b"]`;
- 原生函数遇到非法 pattern 的列会返回 NULL。

**positive('invalid')**:ANSI 下 CAST_INVALID_INPUT,非 ANSI 下 NULL;`positive('1.5')` 为 1.5,类型 double。

**date - '2001-09-28'**(ANSI)为 `3 00:00:00`。

**to_timestamp_ltz/ntz**:
- 2016-12-31 00:00:00 / 2016-12-31 10:11:00;
- 非 ANSI 下 'x' 为 NULL,ANSI 下报 CANNOT_PARSE_TIMESTAMP。

**json_object_keys**:
- `'{"b":1,"a":2}'` 为 `["b","a"]`(方言 `["a","b"]`),`'{"a":1,"a":2}'` 为 `["a","a"]`,`'{"k":1} x'` 为 `["k"]`;
- 200 报 UNEXPECTED_INPUT_TYPE。

## 6. 改动的旧用例(附实测证据)

- `SparkFunctionAlignmentGuardTest#testSparkNameStarRocksDoesNotHaveKeepsTheResolverError`:
  - 原来用 `json_object_keys` 作为"StarRocks 没有的 Spark 函数"的例子，现在它是改写函数了，所以换成 `inline_outer`。
  - inline_outer 在 Spark 3.5.2 的函数清单里;集群上方言对它的报错是 "No matching function with signature: inline_outer(...)",与 R4 P2 的现象一致。
  - Spark 对 `json_object_keys('{"key": 1}')` 的结果是 `["key"]`,见第 5 节。
- `SparkFunctionAlignment.PROVEN_EQUIVALENT` 去掉了 assert_true、raise_error、url_encode。这三个函数现在由方言改写，处置互斥测试要求每个名字只有一种处置。

## 7. 测试、撤改项与检查

- **单元测试**:`SparkB31Fix8Test`,共 11 个用例，覆盖 P31-58..69,都在分析期断言。
- **T 文件**:`test/sql/test_spark_b31_fix8/T`,末尾切回 `starrocks`。
  - 非 ANSI 段：两个版本都实测过;
  - ANSI 段与 3.5 段：期望逐条核对过;
  - assert_true 在 3.5 下的消息差异写进了注释。
- **撤改项**:`toggle-fixes-p31.py` 新增 P31-58..69,新增文件常量 MATHAGG。
  - P31-65 的 CASE 那一行一开始与 P31-47 的 on 串重复，已改写成不同的行。
- **checkstyle**:用仓库 `fe/checkstyle.xml`,对改动和新增的 13 个 Java 文件跑过，无违规;没有超过 120 字符的新增行。
- **撤改检查**:P31-1..69 整体与逐项 off→on 后 sha 不变，每项 off 都会改变 sha。

## 8. 留给 fix9

- listagg / mode 的 WITHIN GROUP(33 条);
- transform 的 lambda 算术改写导致 INVALID_TYPE(16 条);
- harness 侧:map 显示时按项排序(transform_keys 4 条);
- R4 P2 的其余各簇。

## 9. fe-ut 跟进(N36):P31-68 误拦了合法的 lambda

**现象**:`SparkB31Fix8Test.mapFilterNeedsABooleanBody` 中,`map_filter(map, (k, v) -> v > 1)` 报了 UNEXPECTED_INPUT_TYPE ... ARRAY<BOOLEAN>。

**根因：检查发生在原生改写之后**
- `ExpressionAnalyzer#rewriteHighOrderFunction` 先把 `map_filter(m, (k, v) -> e)` 改写成 `map_filter(m, map_values(map_apply((k, v) -> e, m)))`,之后才进入方言的 `rewriteFunctionCall`(`SparkExpressionAnalysis#analyzeFunctionArguments`)。
- 检查看到的第二个参数因此已经不是 lambda,而是 ARRAY<BOOLEAN>。

**修法**
- 识别 `map_values(map_apply(lambda, m))` 这种原生改写形态，判定 lambda 的函数体类型(即数组的元素类型)。
- BOOLEAN 或 NULL 放行;其他类型报 UNEXPECTED_INPUT_TYPE,报错文本里的 lambdafunction 是 lambda 函数体。
- 不是 lambda 的写法，仍按原有规则检查。

**实测**(3.5.2/4.2.0,ANSI 开/关四组结果一致)
| 写法 | Spark | 方言(集群，原先) |
|---|---|---|
| `(k, v) -> v`,v 为 INT | UNEXPECTED_INPUT_TYPE,`lambdafunction(namedlambdavariable(), ...)` 的类型为 "INT" | `{"a":1,"b":2}`,把非 0 当作真 |
| `(k, v) -> v > 1` | `{"b":2}` | — |
| `(k, v) -> null` | `{}` | `{}` |
| `(k, v) -> 'true'` | 报错，类型 STRING | — |
| 非 lambda 的 `true` | `{"a":1,"b":2}` | 报 "second input TRUE should be an array or a lambda function" |

非 lambda 的 BOOLEAN 这一写法这次没改，记进 fix9 清单。

**测试**
- Fix8Test 增加:`(k, v) -> null` 应成功,`(k, v) -> v` 应失败。
- T 文件补了三条。

**本机检查**:checkstyle 无违规;P31-1..69 整体与逐项 off→on 后 sha 都不变。
