# 第 13 批审计:Spark 方言补 P0 函数(to_json、format_number、encode、map_from_entries)

审计代理 2026-12-13 写。施工说明 `batch13-p0-functions.md`(权威),工作树 `port41`,基线 HEAD `3d9c84dd083`。
**没有编译、没有跑任何测试**(本机无编译环境),也没有提交。下面"期望"都是按代码推出来的，第一次 be-ut / fe-ut 时以实测为准。

## 1. 结论

- 四个 BE 函数 `spark_to_json`、`spark_format_number`、`spark_encode`、`spark_map_from_entries` 和对应的 FE 改写都已写完;
  fn_id 400164–400174 加在 `gensrc/script/spark_functions.py` 末尾。本机用 `gen_functions.py` 试生成过一次(只写到
  scratchpad):11 个 id 不重复，新模块 `SparkJsonFunctions.inc`(3 条)、`SparkMapFunctions.inc`(1 条)正确分派。
- 测试先写好了:4 个 BE gtest 文件(43 例)、FE `SparkP0FunctionsTest`(12 例，每例 3.5/4.2 各跑)、test/sql
  `test_spark_b13_p0_functions`。期望值取自 `research/evidence-p0/spark-{3.5.2,4.2.0}-LEGACY.txt`,用例里注明了探针名;
  少数不在探针里的值(JDK 规则推出的)在注释里写了"not measured"。
- `format_number` 的逻辑另写了一个 Python 镜像(只在 scratchpad,不入库)对 58 条探针里全部 format_number 期望值和
  若干模式串规则跑过，全部一致(见第 6 节)。
- 撤改脚本 `plan-audit/toggle-fixes-l.py`(L1–L4,每项 BE 与 FE 一起撤),本机跑过一次 off→on 往返，五个文件 sha1 复原;
  `cycle.sh` 的 `revert`、`revert-be`、sync 前缀已接受 L 项。
- 待确认 6 条(第 7 节),最大的编译风险在 BE 新文件(第 8 节)。

## 2. 改动清单

BE(`be/src/exprs`,10 个):

| 文件 | 内容 |
|---|---|
| `spark_digit_mode.h`(草稿，未改) | 读版本模式常量 `spark_version_mode` |
| `spark_json_functions.{h,cpp}`(草稿，改两处) | `SparkJsonFunctions::to_json` |
| `spark_format_number.cpp`(新) | `SparkNumberFormatFunctions::format_number`:DecimalFormat 移植 |
| `spark_encode.cpp`(新) | `SparkStringFunctions::encode` |
| `spark_map_functions.{h,cpp}`(新) | `SparkMapFunctions::map_from_entries` |
| `spark_number_format_functions.h` | 加 `format_number` 声明 |
| `spark_string_functions.h` | 加 `encode` 声明 |
| `CMakeLists.txt` | 加 4 个 cpp |

gensrc(3 个):`spark_functions.py`(11 行签名);`gen_functions.py`(modules 加 `SparkJsonFunctions`、`SparkMapFunctions`,
放在 `StringFunctions` 后、`JsonFunctions`/`MapFunctions` 前，原因见 3.5);`Makefile`(输出清单加两个 .inc)。

BE 测试(5 个):`be/test/exprs/spark_{json_functions,format_number,encode,map_functions}_test.cpp`、`be/test/CMakeLists.txt`。

FE(`fe/fe-core/src/main/java/com/starrocks`,8 个):

| 文件 | 性质 | 内容 |
|---|---|---|
| `catalog/FunctionSet.java` | 原生，常量 | 4 个 `SPARK_*` 常量 |
| `sql/analyzer/PolymorphicFunctionAnalyzer.java` | 原生，钩子 | 1 行 import + 1 行 `.put(SPARK_MAP_FROM_ENTRIES, new SparkMapFromEntriesDeduce())`,带理由注释 |
| `connector/parser/spark/function/SparkP0Functions.java` | 新 | 解析期 `register` 四个名字 |
| `connector/parser/spark/function/SparkMapFromEntriesDeduce.java` | 新 | map_from_entries 返回类型推导与报错 |
| `connector/parser/spark/function/Spark2SRFunctionCallTransformer.java` | Spark | 静态块加 `SparkP0Functions.registerAll()` |
| `connector/parser/spark/function/SparkFunctionRewriter.java` | Spark | `case SPARK_TO_JSON`、`case SPARK_FORMAT_NUMBER` 与三个私有方法 |
| `connector/parser/spark/SparkDecimalFunctions.java` | Spark | `rectifyFunction` 加 SPARK_FORMAT_NUMBER 分支 |
| `connector/parser/spark/function/SparkFunctionCatalog.java` | 生成物 | 手工删掉 4 个条目(见 3.5) |

FE 测试(2 个):新 `SparkP0FunctionsTest.java`;`SparkFunctionDispositionTest.java` 的 `SPARK_MAPPED` 加
`to_json -> spark_to_json`(to_json 是两边共有的名字，归到"spark_* 映射"一类)。

工具与文档:`tools/spark-compat/gen_function_catalog.py`(EXTRA 去掉 to_json)、`tools/spark-compat/golden/function_status.csv`
(四行改为 `aligned,fe+be,13,measured+test`,文件保持 CRLF)、`docs/en/sql-reference/Spark_sql_dialect.md`(+9 行)。

test/sql:`test/sql/test_spark_b13_p0_functions/{T,R}/test_spark_b13_p0_functions`(62 条语句)。

审计材料:`plan-audit/toggle-fixes-l.py`(新)、`cycle/cycle.sh`(revert / revert-be / PREFIXES 接受 L)、本报告。

原生文件除钩子行和 `FunctionSet` 常量外 0 行改动。`gensrc/script/gen_functions.py`、`Makefile` 也是原生文件，但新增 BE
模块只能这样注册(往批加 `SparkMathFunctions`/`SparkStringFunctions` 时同样改过这两处，modules 里有注释)。

## 3. 实现要点与施工说明逐条对照

### 3.1 to_json(施工说明 2.1)

| 要求 | 做法 |
|---|---|
| 400164/5/6 `(ANY_STRUCT|ANY_MAP|ANY_ARRAY, TINYINT) -> VARCHAR` | 已加 |
| 按 `get_arg_type(0)` 递归写 | `SparkJsonWriter::write_value` 按 TypeDescriptor 分派 |
| 紧凑、struct NULL 字段省略、数组/map 值 NULL 写 null | `write_struct` 跳过 NULL;`write` 对 NULL 写 `null` |
| 整数原样;DOUBLE/FLOAT 按版本取位;NaN/±Inf 写字符串 | `java_double_to_chars`/`java_float_to_chars(mode)`;非有限值加引号 |
| DECIMAL = BigDecimal.toString | `append_java_big_decimal`:调整指数 < -6 用科学计数(`0E-8`) |
| Jackson 转义 | `append_json_string`:`" \ \b \t \n \f \r`,其余 < 0x20 写 `\u00XX` 大写 |
| BOOLEAN、DATE、DATETIME(会话时区偏移、毫秒截断、零偏移 Z)、VARBINARY Base64 | 已做;重复墙钟取较早偏移 |
| map 键:字符串原样、DATE 天数、DATETIME epoch 微秒、数值/布尔同上;其余 NotSupported | `append_map_key` |
| 输入 NULL → NULL;空数组 `[]`、空 map `{}` | 已做 |
| FE 解析期:1 参 → sparkFn;2 参 → unsupported;其他个数报错 | `SparkP0Functions.toJson` |
| FE 分析期:STRUCT/MAP/ARRAY/NULL,否则 INVALID_JSON_SCHEMA(3.5/4.2 两种文案);追加模式 | `SparkFunctionRewriter.rewriteToJson`;参数已有 2 个(视图定义)时不动 |
| EXTRA 去掉 to_json,重新生成目录 | 见 3.5 |

### 3.2 format_number(施工说明 2.2)

| 要求 | 做法 |
|---|---|
| 400167–400172 六个签名，另加 400175–400176(FLOAT,需求负责人 N6) | 已加，都指向同一个 C++ 函数，运行时按参数类型分派 `format_number_impl<ValueType, FormatType>` |
| 整数 d:默认模式 + d 个 0;d<0 或 NULL → NULL;逐行 | `integer_pattern(d)` 直接给出 applyPattern 的结果(minInt 1、分组 3、min/maxFrac = d),不拼模式串(d 很大时 Spark 会拼出超长串);缓存上一个 d |
| 模式串:空串 = 默认;applyPattern 计数规则、`##.##` 修正、Malformed、前后缀与引号、`%`/`‰`、`;` 负子模式;`E`/`¤` 报错 | `apply_pattern` 逐行移植 JDK 17 `DecimalFormat.applyPattern`(含 groupingCount 是 byte 的回绕、第二子模式只取前后缀、相同前后缀时按 `'-` + 正前缀处理、`expandAffix`);`E`、`¤` 报 NotSupported;报错文案用 JDK 原文(`Malformed pattern "#,"` 等);缓存上一个模式串 |
| HALF_EVEN;DECIMAL/BIGINT 精确;DOUBLE 用 Java 位，末位 5 时按二进制精确值定方向 | `round_fixed_point` 移植 `DigitList.set(fixedPoint)`/`round`/`shouldRoundUp`;DOUBLE 的平局由 `compare_binary_with_digits`(小大整数 `SmallBigInt`:mantissa·2^e 与 N·10^k 化成整数比较)决定，等价于 JDK 的 alreadyRounded/valueExactAsDecimal |
| DOUBLE/BIGINT 小数位上限 340;DECIMAL 不封顶(可设安全上限) | DOUBLE/BIGINT 按 NumberFormat 的 340/309 截;DECIMAL 设上限 10000,超过报错，写进 docs |
| 负数保留负号(-0、-0.00);NaN、∞ | 负号在乘数之前取(含 -0.0);NaN 不带前后缀;∞ 带前后缀 |
| FE:整数 → BIGINT,FLOAT/DOUBLE → DOUBLE,DECIMAL 保持并在 rectifyFunction 定成 DECIMAL128(p,s),NULL → DOUBLE,LARGEINT → DECIMAL128(38,0),其余报 NUMERIC 错;第 2 参整数 → INT、字符串 → VARCHAR、NULL → INT、其余报错;追加模式 | `rewriteFormatNumber`;DECIMAL32/64 也在改写里显式 cast 成 DECIMAL128(p,s);报错文案按版本("Parameter 1" / "The first parameter",用已有的 `parameterLabel`)。`SparkDecimalFunctions.rectifyFunction` 新分支照 `spark_cast_integral` 的写法按 DECIMAL128(p,s) 重新解析一次再定参数类型 |

### 3.3 encode(施工说明 2.3)

| 要求 | 做法 |
|---|---|
| 400173 `(VARCHAR, VARCHAR, TINYINT) -> VARBINARY` | 已加 |
| 7 个字符集;UTF-16 带 FEFF 大端;UTF-32 大端无 BOM | 已做;空串在所有字符集下都是空(Java 只在有字符时写 BOM) |
| 模式 0:不分大小写、Java 别名(列全)、无法映射的一个码点 → `?`、其他字符集报错并写明只支持 7 个 | 别名表取 JDK 17 `sun.nio.cs` 的 7 个字符集全部别名(43 个);补充平面字符算一个 `?` |
| 模式 1:只认 7 个规范名;INVALID_PARAMETER_VALUE.CHARSET / MALFORMED_CHARACTER_CODING(规范大写名) | 文案照 4.2 实测(不带 SQLSTATE) |
| 非法 UTF-8 → U+FFFD;目标 UTF-8 直接拷贝 | 已做 |
| NULL → NULL;字符集逐行 | 已做，缓存上一个名字;NULL 行不查字符集 |
| FE:`fn("spark_encode", a0, a1, 模式)` | `SparkP0Functions.encode`,模式取解析期快照 `SparkSemantics.current()` |

### 3.4 map_from_entries(施工说明 2.4)

| 要求 | 做法 |
|---|---|
| 400174 `(ANY_ARRAY) -> ANY_MAP` | 已加 |
| 数组 NULL → NULL;任一元素 NULL → 整行 NULL;NULL 键、重复键报错;空数组空 map;保序 | 先扫整行有无 NULL 元素(Spark 也是先查 NULL 元素再建 map,所以 NULL 元素压过前面的 NULL 键);再逐个查 NULL 键与重复键 |
| 重复检测用 `fnv_hash` 分桶 + `equals` | 整列键一次 `fnv_hash`,每行一个 `unordered_multimap`,与 `MapColumn::remove_duplicated_keys` 同法 |
| 报错文案 | 照实测;重复键的文本:字符串原样、整数/布尔、DOUBLE/FLOAT 用 Java toString(JDK17 位)、DATE 用天数，其余用 SR 的 debug 文本 |
| FE 解析期 `fn(...)`;推导类在 Spark 包，原生只加一行注册;非 pair struct 报错 | `SparkMapFromEntriesDeduce`;键/值列不是 nullable 时包一层(map 列要求) |

### 3.5 公共

- FunctionSet 4 个常量：已加。
- 常量折叠:`SparkConstantFunctions` 是白名单，四个函数都没加;FE 测试 `testToJsonIsNotFoldedInTheFrontend`、
  `testFormatNumberIsNotFoldedInTheFrontend` 检查计划里仍是 `spark_*` 调用。
- `SparkFunctionCatalog.java`:本机找不到 `func_mapping.csv`(全盘查过),没法跑生成器;按施工说明第 5 步的兜底，手工删掉
  `encode`、`format_number`、`map_from_entries`、`to_json` 四个条目，其余不动;生成器的 EXTRA 已去掉 `to_json`。另外这四个名字
  都有了 `register`,生成器的 `adapter_names` 也会把它们排除，下次有 csv 重新生成时结果一致。
- BE 模块分派:`gen_functions.py` 按子串匹配模块名,`JsonFunctions` 是 `SparkJsonFunctions` 的子串、`MapFunctions` 是
  `SparkMapFunctions` 的子串，所以新模块必须排在它们前面;每个新 cpp 末尾 include 自己的 `.inc`(`format_number`、`encode`
  的 .inc 仍由原来的 `spark_number_format_functions.cpp`、`spark_string_functions.cpp` 包含，声明都在头文件里)。

## 4. 对草稿的修改

`spark_digit_mode.h`、`spark_json_functions.h` 按 2.1 核对无误，未改。`spark_json_functions.cpp` 两处:

1. 常量输入：草稿把常量的那一行写进 `ColumnBuilder` 再 `ConstColumn::create(builder.build(false), n)`;常量是 NULL 时
   `build(false)` 给的是 1 行的 NullableColumn,包成常量列不是标准的常量 NULL。改为：常量 NULL 直接
   `create_const_null_column(n)`,否则写一次放进 1 行 BinaryColumn 再包成常量。非常量路径不变。
2. 文件末尾加 `#include "gen_cpp/opcode/SparkJsonFunctions.inc"`(注册必须)。

其余逐条核对(转义表、BigDecimal 科学计数阈值、时间偏移与 Z、Base64、map 键、struct NULL 字段、非有限值加引号)与 2.1 一致。

## 5. 测试与撤改

### 5.1 BE gtest(43 例)

- `SparkJsonFunctionsTest`(15):structLeavesNullFieldsOut、mapWritesNullValues、arrayWritesNullElements、
  stringsAreEscapedLikeJackson、numbersAreJavaText、doublesAndFloats、doubleDigitsFollowTheVersionMode、
  decimalsAreBigDecimalText、datesAndTimestamps、booleanAndBinary、nestedValues、mapKeysAreInternalValues、columnRows、
  constantInput、versionModeMustBeAKnownConstant。两模式不同位的值用 `2707772172257312768.0` 与 `1.0E23`,期望取自
  `spark_string_functions_test` 已实测固定的 Java 17/21 文本(p0 探针里两版本 to_json 结果完全相同，没有能区分模式的值)。
  UTC 的 `Z` 和 America/New_York 的夏令时偏移、DATETIME 键是按同一模式推出的，注释写了 not measured。
- `SparkFormatNumberTest`(13):p0_fmt_* 全部期望值，加 JDK 规则用例(0.0005D→0.001、9.995D→9.99、`#%`、`‰`、`;`
  负子模式、引号、`#,##0.`、`.##`、`#.##`、多个分组只认最后一段)、Malformed/E/¤ 报错、NULL 值不检查模式、340/10000 上限。
- `SparkEncodeTest`(9):p0_encode_* 两模式全部期望值，加别名、补充平面字符、UnicodeLittle 不在 7 个之内、逐行字符集、常量。
- `SparkMapFunctionsTest`(6):p0_mfe_* 期望值，加"NULL 元素压过 NULL 键"、跨行同键不算重复、5000 元素的哈希路径。

### 5.2 FE `SparkP0FunctionsTest`(12 例，每例 3.5 与 4.2 各跑)

to_json:改名、模式字面量(3.5 为 0、4.2 为 1,TINYINT)、签名参数是复杂类型;options 报错;`to_json(1)` 的两版文案;不折叠。
format_number:TINYINT/SMALLINT/INT/BIGINT → BIGINT、FLOAT/DOUBLE/NULL → DOUBLE、DECIMAL 字面量与 decimal(9,3) 列 →
DECIMAL128(p,s)(列上是显式 cast)、decimal(38,8);d 的 INT/BIGINT/TINYINT/NULL → INT、模式串 VARCHAR、列模式;字符串/布尔/
DATE 值与布尔/DOUBLE d 的两版报错;不折叠。encode:改名、模式、VARBINARY、数字参数隐式转字符串、列参数。
map_from_entries:具名与位置 struct 的 MAP 类型(含数组值);非 pair 报错。原生方言 to_json 仍返回 JSON。

### 5.3 test/sql `test_spark_b13_p0_functions`

3.5 段覆盖四个函数的主流程、NULL、报错和表列输入(t13 = diff_t 的 1–5 行);3.5 下建视图 v13,切到 4.2 后读视图，证明视图
冻结模式 0(`encode('aé','US-ASCII')` 在视图里仍是 `613F`,直接查询报 MALFORMED_CHARACTER_CODING);4.2 段覆盖文案不同的报错;
最后原生方言 to_json。R 文件是按代码和 SR 输出格式推出来的，没跑过(见第 9 节 R1)。

### 5.4 撤改(toggle-fixes-l.py)

每项把 BE 函数改成开头直接返回 NotSupported,同时把 `SparkP0Functions` 里对应规则改成返回 null(调用退回原生解析):

| 项 | BE 变红 | FE 变红 |
|---|---|---|
| L1 to_json | SparkJsonFunctionsTest 除 versionModeMustBeAKnownConstant 外全部 | testToJson* 四例(原生 to_json 返回 JSON 或报 No matching function) |
| L2 format_number | SparkFormatNumberTest 全部(invalidPatternsRaise 里期望成功的 null_value 一段也失败) | testFormatNumber* 四例 |
| L3 encode | SparkEncodeTest 全部 | testEncodeRunsTheSparkFunctionWithTheVersionMode |
| L4 map_from_entries | SparkMapFunctionsTest 全部(nullEntriesAndEmptyArrays 第一次调用即失败) | testMapFromEntries* 两例 |

testTheDefaultDialectKeepsItsFunctions 在任何撤改下都是绿的(预期)。撤改态能编译：提前返回放在运行时条件后面，后面的代码仍可达。

## 6. format_number 的 Python 镜像核对

`scratchpad/fmt_mirror.py`(不入库)按同一算法写了 applyPattern、DigitList 舍入、subformat;DOUBLE 的数字串用 Python `repr`
(最短位，对这些探针值与 JDK 17 相同),二进制比较用 `fractions.Fraction`。结果:p0_fmt_* 的 35 个期望值全部一致;gtest 里
"not measured" 的模式串用例也都与镜像一致。镜像只证明 C++ 的算法设计无误，不代替编译后的 gtest。

## 7. 待需求负责人确认

1. **`to_json(NULL)`(无类型 NULL)**:施工说明写"类型须为 STRUCT/MAP/ARRAY/NULL",我照做：无类型 NULL 先 cast 成
   `ARRAY<BOOLEAN>`,结果 NULL。但按 Spark 源码 `StructsToJson.checkInputDataTypes`,NullType 不在允许之列,Spark 很可能报
   INVALID_JSON_SCHEMA(探针里没有这条)。如要与 Spark 一致，删掉 `rewriteToJson` 里的 `type.isNull()` 两处即可。
2. **map_from_entries 的报错文案不分版本**:推导类拿不到 Spark 版本，统一用 3.5 的 "Parameter 1 requires ...";4.2 实测是
   "The first parameter requires ..."。错误类相同(harness 只比错误类)。另外 `PolymorphicFunctionAnalyzer` 会把推导类的报错
   末尾的句号换成 " in the function [spark_map_from_entries]",文案尾部与 Spark 不同。若要两版文案都对，可把检查移到分析期
   (把解析期改成 `sparkFn` 并在 `SparkFunctionRewriter` 加一个只检查不改写的 case),需要拍板。
3. **format_number 第二参数是 BIGINT 时 cast 成 INT**(照施工说明)。Spark 的 `TypeCollection(IntegerType, StringType)` 不会把
   BIGINT 隐式窄化成 INT,很可能报 UNEXPECTED_INPUT_TYPE(探针里没有)。现在的做法在 d 超出 INT 时由 cast 得到 NULL,结果为 NULL。
4. **DECIMAL 的小数位上限 10000**:超过时报错 `format_number: N decimal places of a DECIMAL exceed the limit 10000 of the Spark
   dialect`(Spark 会照常输出)。数值是我定的，已写进 docs。
5. **encode 在 3.5 对非 7 个字符集的报错用 NotSupported(无错误类)**:Spark 3.5 对未知字符集也是无类的 Java 异常(`no-such-charset`),
   对 GBK 则返回 D6D0;方言两者都报 "the charset X is not supported in the Spark dialect"。若 harness 要求错误类，需要定一个类名。
6. **reject 组探针与 allowlist**:`tools/spark-compat/diff/probes/reject.sql` 里的 `reject_format_number`、`reject_encode`、
   `reject_map_from_entries`(和 `_bad` 变体)以及 allowlist 里对应的"有意拒绝"条目，本批之后会变成一致或换成别的差异，这些条目
   会过期。本批没有改 probes 和 allowlist(不在施工范围),由需求负责人决定是否清理;第 9 节的 harness 回归不含 reject 组。

### 7.1 需求负责人裁定(2026-12-13)

依据：补测的 Spark 实测 `research/evidence-p0/confirm-spark-{3.5.2,4.2.0}-LEGACY.txt`,已并入探针 `p0_functions.sql`
(`p0_to_json_untyped_null`、`p0_fmt_bigint_d`、`p0_fmt_decimal_d`)。

1. `to_json(NULL)`:两版实测都返回 NULL,现实现正确，不改。
2. map_from_entries 文案不分版本：接受(错误类一致),写成已知差异，不移到分析期。
3. format_number 第二参数:两版实测 BIGINT、DECIMAL 都报 `DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE`。需求负责人已改
   `SparkFunctionRewriter.rewriteFormatNumber`:只接受 TINYINT/SMALLINT/INT/NULL(转 INT)与字符串，其余报错;
   `SparkP0FunctionsTest.testFormatNumberTakesAnIntOrAPattern` 的 bigint 用例换成 smallint,
   `testFormatNumberRejectsANonNumericValue` 加了 BIGINT 与 2.7 两条报错断言。
4. DECIMAL 小数位上限 10000:接受。
5. 3.5 下非 7 个字符集的 encode 报错无错误类：接受(Spark 3.5 对未知字符集同样无类)。
6. reject 组：需求负责人已删 `probes/reject.sql` 里 6 条(format_number、encode、map_from_entries 及 `_bad`)和
   `allowlist.csv` 里对应 24 行;新探针 `p0_functions` 覆盖。harness 回归可以带 reject 组。
7. FLOAT 的 format_number(人在实施会话里定"加 BE FLOAT 签名",2026-12-13):test/sql 在集群上得 `0.1000000000`,
   Spark 是 `0.1000000015`。原因是 FE 把 FLOAT 常量 cast DOUBLE 时折叠成十进制 0.1(原生方言同样)。需求负责人已改：
   `spark_functions.py` 加 400175/400176 `(FLOAT, INT|VARCHAR, TINYINT)`;BE `format_number` 加 `TYPE_FLOAT` 分支，
   `static_cast<double>` 精确扩宽后走 `format_double`;FE `rewriteFormatNumber` 对 FLOAT 不再 cast;
   gtest 新增 `SparkFormatNumberTest.floatArguments`(FLOAT 列，两种模式);`SparkP0FunctionsTest` 的 FLOAT 断言改为
   参数与签名都是 FLOAT(含 `te` 列)。toggle L2 锚点不变。R 文件不改。
8. 视图里的 format_number(test_spark_b13_p0_functions 在 l1fix2 上失败,`select ... from v13` 报
   `spark_format_number expects an INT or VARCHAR second argument`):视图存的是改写后调用的 StarRocks SQL,字面量
   不带类型，回读时 `0.1D` 成了 DECIMAL、Spark 的 INT `2` 成了 TINYINT,绑到 DECIMAL 签名且 d 是 TINYINT。集群上
   `explain verbose select f from v14` 实测 `args: DECIMAL128,TINYINT,TINYINT`,直接查询、子查询、CTE 都是
   `DOUBLE,INT,TINYINT`。需求负责人已改 `rewriteFormatNumber`:BIGINT/FLOAT/DOUBLE 值与 INT d 若是已带目标类型的字面量，
   也包一层显式 CAST(`storedTypedCastTo`),视图 SQL 会打印出来;新增 `SparkP0FunctionsTest.testFormatNumberInAViewKeepsTheArgumentTypes`
   (存储定义在 Spark 与 StarRocks 方言回读，四种参数的类型与签名)。遗留：同一机制下 `to_json` 的复杂类型字面量
   (如 `array(1e20D)`)在视图里会按 DECIMAL 回读，本批不改，记入第 9 节风险。
9. 需求负责人代码审查(2026-12-14,另派独立评审只读核对 BE):结论可提交，顺手改两处——
   `spark_map_functions.cpp` 的重复键检查原来整列共用一个 `unordered_multimap` 并逐行 `clear()`,大行之后的每个小行
   都要清一遍大桶数组(倾斜数据会很慢),改为 16 个 entry 以内两两比较、更长的行用按行大小 `reserve` 的局部 map,报错
   顺序不变，新增 `SparkMapFunctionsTest.pairwiseAndHashedRowsInOneColumn`;`spark_encode.cpp`、`spark_format_number.cpp`
   在 0 行的块上不再按"全常量"算一行(否则常量的非法字符集/模式会报错),新增 `emptyChunkWithAConstantBadCharset`、
   `emptyChunkWithAConstantBadPattern`。FE 侧未发现问题;`function_status.csv` 的 format_number 说明补了 FLOAT 等。

## 8. 编译风险(没编译过，实施者第一次构建时重点看)

BE:
- `spark_format_number.cpp`:`std::bit_cast`(需要 C++20,树里已有测试用过)、`std::u32string` 与 `U"''"` 字面量、
  `unsigned __int128`、模板 `format_number_impl<ValueType, FormatType>` 里 `if constexpr` 分支对 `ColumnViewer<TYPE_DECIMAL128>`
  的 `value()` 返回类型(按 to_char 的用法是 int128_t);`std::min` 两边都是 `int64_t`。
- `spark_map_functions.cpp`:`MapColumn::create(MutableColumnPtr&&, MutableColumnPtr&&, UInt32Column::MutablePtr&&)` 走可变参
  模板(与 `map_from_arrays` 同写法);`NullableColumn::create(...)` 赋给 `MutableColumnPtr`;`keys->equals(...)` 返回 int。
- `spark_encode.cpp`:`find_charset(const CharsetName (&table)[N], ...)` 数组引用模板;`ColumnBuilder<TYPE_VARBINARY>`。
- `spark_json_functions.cpp`(草稿部分):cctz `lookup(civil_second).pre`、`time_point<seconds>`;`LargeBinaryColumn` 分支。
- 新增 .inc:`SparkJsonFunctions.inc`、`SparkMapFunctions.inc` 由 gensrc 生成;如果构建用的是旧的生成目录而没重跑 gensrc,
  会报找不到头文件(Makefile 依赖 `gen_functions.py`,改过后应自动重跑)。
- gtest:`Datum(DatumStruct{...})`(DatumStruct 与 DatumArray 是同一类型)、`ColumnHelper::create_column(struct/array/map 类型, true)`
  后 `append_datum`;`TypeDescriptor(TYPE_X)` 构造;`status().message().find(...)`(string_view)。

FE:
- `SparkFunctionRewriter` 里 `new SemanticException(format, args...)`、`formatType.isVarchar()`、`TypeFactory.createDecimalV3Type`;
  `rewriteFormatNumber` 的 if 链保证 `number` 明确赋值(第一分支 throw)。
- `PolymorphicFunctionAnalyzer` 新 import 的顺序(checkstyle 的 import 分组)。
- `SparkP0FunctionsTest` 用到 `Type.isDouble/isVarchar/isJsonType/isBinaryType/isIntegerType`、`Function.signatureString`,都核对过存在。

最可能测不过的地方(按把握从低到高):
1. test/sql 的 R 文件(输出格式是推的:map_keys/map_values 的数组打印、`∞` 的字节、原生 to_json 的 JSON 空格、视图冻结)。
2. FE `testFormatNumberCastsTheValueToTheSparkFormatType` 的 DECIMAL 部分：取决于 DecimalV3 解析路径确实绑定 DECIMAL128 重载
   (rectifyFunction 里重新解析了一次，但第一次解析若在进入 DecimalV3 路径前就失败会直接报 No matching function)。
3. FE 报错文案断言里 `sqlOf` 的写法(字符串字面量带不带引号);我已把这类断言拆成不依赖它的片段。
4. BE `datesAndTimestamps` 依赖测试环境有 America/New_York 时区数据。

## 9. 风险与遗留

- R1:test/sql R 文件没跑过。和期望不符时贴出实际结果，由需求负责人对照探针判断是实现问题还是 R 文件推错，不要直接改 R。
- R2:harness `p0_functions` 允许进 allowlist 的只有施工说明列的两条(3.5 GBK;4.2 的 `p0_to_json_decimal` 若因数组类型推导不同)。
  另外按第 7 节:3.5 的 `p0_encode_bad_charset` 两边都报错但文案不同;`p0_to_json_options`、`p0_mfe_*` 报错文案尾部可能不同。
  harness 只比错误类时这些不算差异。
- R3:`format_number` 的 DOUBLE 在 4.2 用最短位(施工说明定的)。JDK 21 的 `DigitList` 是否也换成了最短位我没有查证;探针里两版本
  结果相同，不影响本批期望。
- R4:map_from_entries 的 DOUBLE 键:Spark 把 -0.0 规范成 0.0、NaN 互等;SR 的 `equals` 对 NaN 的处理未核对，极端情况下重复键判定
  可能不同。
- R5:视图存的是改写后调用的 StarRocks SQL,字面量回读按原生类型。format_number 已加显式 CAST(7.1 第 8 条);
  `to_json` 的数组/结构字面量里的 DOUBLE 在视图中会回读成 DECIMAL(如 `to_json(array(1e20D))`),输出可能不同，本批未改。
- R6:`format_long` 的整数位一律封顶 309;JDK 在 `Long.MIN_VALUE` 或乘数(`%`、`‰`)使 long 溢出时走 BigInteger 路径、
  不封顶。只有模式里整数位 `0` 超过 309 个时才会不同，不改(需求负责人审查，2026-12-14)。

## 10. 实施者清单(第 13 批，构建名 l1fix)

所有命令在 dev03 上执行，工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41`,目录是其中的 `$PLAN`
(`PLAN=handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2`)。只用固定入口。任何一步和期望不符，贴出原文并写 STOP。

### 10.1 sync

```bash
cd $PLAN
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:SYNC OK。本批新增或改动、在同步前缀内的文件 29 个:be/src/exprs 10(含草稿 3 个)、be/test 5、
#   fe/fe-core 10(main 8、test 2)、gensrc/script 3、toggle-fixes-l.py 1。总数还包含 SYNC_BASE 之后往批的文件，贴出 files 数
```

### 10.2 be-ut(绿)

```bash
./cycle/cycle.sh be-ut "SparkJsonFunctionsTest.*:SparkFormatNumberTest.*:SparkEncodeTest.*:SparkMapFunctionsTest.*:SparkNumberFormatTest.*:SparkStringFunctionsTest.*" l1-be-green
# 期望:全部 PASSED,本批 43 例(Json 15、FormatNumber 13、Encode 9、Map 6)。编译失败时贴出前 30 行错误，不要自己改代码
```

### 10.3 revert-be(先红，四项各撤一次)

```bash
./cycle/cycle.sh revert-be "SparkJsonFunctionsTest.*" L1
./cycle/cycle.sh revert-be "SparkFormatNumberTest.*" L2
./cycle/cycle.sh revert-be "SparkEncodeTest.*" L3
./cycle/cycle.sh revert-be "SparkMapFunctionsTest.*" L4
# 期望：每轮 REVERT-BE OK。贴出每轮 be-ut-revert-be.log 里 FAILED 的用例名，与第 5.4 节的表对照
```

### 10.4 fe-ut(绿)

```bash
./cycle/cycle.sh fe-ut "SparkP0FunctionsTest,SparkFunctionDispositionTest,SparkFunctionAlignmentTest,SparkFunctionAlignmentGuardTest,SparkFunctionSemanticsTest,SparkDecimalFunctionAlignmentTest,SparkVersion42PlanTest,SparkFunctionTest,DecimalV3FunctionAnalyzerTest,AnalyzeFunctionTest" l1-green
# 期望:0 failures、0 errors;SparkP0FunctionsTest 12 例。某个类名不存在(Tests run 0)就贴出来，不要自己换类名
```

### 10.5 revert(先红，四项各撤一次)

```bash
for l in L1 L2 L3 L4; do ./cycle/cycle.sh revert "SparkP0FunctionsTest" "$l" || break; done
# 期望：每轮 RED SparkP0FunctionsTest 和 REVERT OK;贴出每轮 Tests run 行和失败的用例名，与第 5.4 节的表对照
```

### 10.6 wide

```bash
./cycle/cycle.sh fe-ut "**/connector/parser/spark/**/*Test,**/sql/analyzer/**/*Test,**/sql/plan/*Test" l1-wide
# 期望:0 failures、0 errors。与上一批 wide 基线比，新增失败逐条贴出;基线里已有的标"基线已有"
```

### 10.7 checkstyle

```bash
./cycle/cycle.sh checkstyle
# 期望:rc=0,0 violations
```

### 10.8 构建 l1fix

```bash
./cycle/cycle.sh build l1fix
# 期望：打印三个 sha 前缀;fe-core 与 starrocks_be 都变了(本批 FE、BE 都改)
```

### 10.9 待部署确认

在 `progress-b13.md` 末尾写"待部署确认 l1fix",贴出 10.8 的 sha。等需求负责人回复"同意部署 l1fix"。

### 10.10 deploy

```bash
./cycle/cycle.sh deploy l1fix
./cycle/cycle.sh status
# 期望：集群上的 sha 与 stage/l1fix 一致;FE、BE 进程启动时间晚于制品。贴出 sha 和进程两行
```

### 10.11 test/sql

```bash
./cycle/cycle.sh sql sql/test_spark_b13_p0_functions
./cycle/cycle.sh sql sql/test_spark_b9_agg_pushdown
./cycle/cycle.sh sql sql/test_spark_b9_rounding
./cycle/cycle.sh sql sql/test_spark_ansi_scan_pushdown
./cycle/cycle.sh sql sql/test_spark_split_part
./cycle/cycle.sh sql sql/test_spark_b11_temp_table
./cycle/cycle.sh sql sql/test_spark_ansi_view_freeze
# 期望：都是 Ran 1,OK。test_spark_b13_p0_functions 与期望不符时见第 9 节 R1:贴出实际结果，不要改 R 文件
```

b9 两个、b10 的两个守卫用例(`test_spark_ansi_scan_pushdown`、`test_spark_split_part`)、b11 的临时表用例和 view_freeze。

### 10.12 harness

用往批相同的 harness 入口，对集群跑 `p0_functions` 组 3.5 与 4.2 各一次(run.py `--only p0_functions --spark-version 3.5`、
`--spark-version 4.2`),再跑 `json`、`strings`、`complex` 回归组。期望:p0_functions 的差异只有第 9 节 R2 列的几条，逐条贴出;
回归组与上一批基线相比新增差异为 0。

### 10.13 拆分提交(不 push)

1. `[Feature] Run to_json, format_number, encode and map_from_entries on Spark backend functions (BE)`:
   `be/src/exprs` 的 10 个文件、`be/test` 的 5 个、`gensrc/script` 的 3 个。
2. `[Feature] Translate to_json, format_number, encode and map_from_entries in the Spark dialect (FE)`:
   `fe/fe-core` 的 10 个文件、`tools/spark-compat/gen_function_catalog.py`、`tools/spark-compat/golden/function_status.csv`、
   `test/sql/test_spark_b13_p0_functions/{T,R}`。
3. `[Doc] Document to_json, format_number, encode and map_from_entries of the Spark dialect`:只含
   `docs/en/sql-reference/Spark_sql_dialect.md`。
4. 审计材料(`toggle-fixes-l.py`、`cycle.sh`、本报告)怎么处理由需求负责人决定。工作树里与本批无关的未跟踪文件(`BE`、
   `drafts-p2/b12/...` 等)不要带上。
