# 第 13 批施工说明:Spark 方言补 P0 函数(to_json、format_number、encode、map_from_entries)

需求负责人 2026-12-13 写。基线是 HEAD `02b5f82829a`(静态分区修复之后),集群当前部署 spifix。

## 0 已定事项

- 人原话:"P0, 在BE新增对应函数， spark_* 对应spark方言生效，做to_json/format_number/encode/map_from_entries";
  对比过 FE 改写后，人定"四个都走 BE"。
- 四个函数一律新增 BE 函数 `spark_*`,只在 Spark 方言下由 FE 改名调用;原生方言里同名函数的行为不变(原生 `to_json`
  仍是 SR 的 JSON 版本，其余三个在原生方言下照旧不存在)。
- 期望值以本机 Spark 3.5.2 / 4.2.0 实测为准(LEGACY、ansi=false、Asia/Shanghai):探针
  `tools/spark-compat/diff/probes/p0_functions.sql`,结果见 `../research/evidence-p0/`(本说明附带的两份原始输出)。
- 已知取舍(写进 docs/en 的已知差异):
  - `to_json` 的第二个参数(options map)不支持，报错。
  - `get_json_object`/`json_tuple` 的嵌套 JSON 仍带空格(已接受差异不变)。目录里 D5 要求三者统一，本批只对齐 `to_json`,
    文档里写明这一处不一致。
  - `encode` 只支持 7 个字符集(下文)。Spark 3.5 接受任意 Java 字符集(如 GBK),方言对其余字符集报错，不静默给出不同结果。
  - `map_from_entries` 只实现 Spark 默认的 `spark.sql.mapKeyDedupPolicy=EXCEPTION`(重复键报错),不支持 LAST_WIN。

## 1 版本模式参数

`to_json`、`format_number`、`encode` 都带最后一个 TINYINT 常量参数:0 = Spark 3.5(Java 17),1 = Spark 4.2(Java 21),
就是 `util/java_double_to_string.h` 的 `DigitMode`,FE 按 `SparkSemantics.digitMode()` 填(视图冻结在分析时的值)。
BE 读取写成共用的 `be/src/exprs/spark_digit_mode.h`(草稿已有，见第 5 节)。

## 2 各函数要求

fn_id 用 400164–400174(已核对 `gensrc/script/*.py` 无占用),都加在 `gensrc/script/spark_functions.py` 末尾。

### 2.1 to_json → `spark_to_json`

- **签名**:400164/400165/400166 `spark_to_json(ANY_STRUCT | ANY_MAP | ANY_ARRAY, TINYINT) -> VARCHAR`,
  实现 `SparkJsonFunctions::to_json`(新文件 `spark_json_functions.{h,cpp}`)。BE 按 `context->get_arg_type(0)`
  的 TypeDescriptor 递归写，不靠列类推断(VARCHAR 与 VARBINARY 列相同)。
- **输出规则**(两版实测一致):
  - 紧凑文本，无空格;struct 的 NULL 字段省略(`{"a":1}`;全 NULL 为 `{}`);数组元素、map 值的 NULL 写 `null`。
  - 整数原样;DOUBLE/FLOAT 按 Java `Double/Float.toString`(按版本模式取位);NaN/±Infinity 写成字符串 `"NaN"`、
    `"Infinity"`、`"-Infinity"`;DECIMAL 按 `BigDecimal.toString`(调整指数 < -6 用科学计数，如 `0E-8`)。
  - 字符串按 Jackson 转义：`"`、`\`、`\b \t \n \f \r`,其余 < 0x20 写 `\u00XX`(大写十六进制);`/` 与非 ASCII 原样。
  - BOOLEAN `true/false`;DATE `"yyyy-MM-dd"`;DATETIME `"yyyy-MM-dd'T'HH:mm:ss.SSSXXX"`,按会话时区取偏移，
    毫秒截断，零偏移写 `Z`;VARBINARY 写 Base64。
  - map 键写成 Spark 内部值的 toString:字符串原样，DATE 写距 epoch 天数(`{"20454":1}`),DATETIME 写 epoch 微秒，
    数值/布尔同上。复杂类型键、JSON 等其余类型报 NotSupported。
  - 输入 NULL → NULL;空数组 `[]`,空 map `{}`。
- **FE**:
  - 解析期 `register("to_json")`:1 个参数 → `sparkFn(FunctionSet.SPARK_TO_JSON, [arg])`;2 个参数 →
    `unsupported("to_json options are not supported in the Spark dialect")`;其他个数报错。
  - 分析期 `SparkFunctionRewriter` 加 `case SPARK_TO_JSON`:参数只有 1 个时，类型须为 STRUCT/MAP/ARRAY/NULL,否则抛
    Spark 的报错 `[DATATYPE_MISMATCH.INVALID_JSON_SCHEMA] ... Input schema "INT" must be a struct, an array or a map.`
    (4.2 文案为 `... a struct, an array, a map or a variant.`);然后追加版本模式字面量，返回 true。
  - `tools/spark-compat/gen_function_catalog.py` 的 EXTRA 去掉 `to_json`,重新生成 `SparkFunctionCatalog.java`。

### 2.2 format_number → `spark_format_number`

- **签名**:400167–400172、400175–400176 `spark_format_number(BIGINT | FLOAT | DOUBLE | DECIMAL128, INT | VARCHAR, TINYINT) -> VARCHAR`,
  实现 `SparkNumberFormatFunctions::format_number`(声明加在现有头文件，实现放新文件 `spark_format_number.cpp`)。
- **语义 = Java `DecimalFormat`(Locale.US,HALF_EVEN)**:
  - 整数形式 `d`:等价模式 `#,###,###,###,###,###,##0` + (`d>0` 时 `.` + d 个 `0`);`d<0` 或任一参数 NULL → NULL;
    d 可逐行变化。
  - 模式串形式：空串等于默认模式 `#,###,###,###,###,###,##0`;否则按 `DecimalFormat.applyPattern` 解析。必须支持：
    `# 0 , .`(按 Java 的 digitLeftCount/zeroDigitCount/digitRightCount 计数规则，含 `##.##` 的修正和 Malformed 校验),
    前后缀字面量与单引号引用,`%`(×100)、`‰`(×1000),`;` 负数子模式(只取其前后缀)。`E`、`¤` 报错"不支持"。
  - 舍入：取十进制数字串后按 HALF_EVEN 截到最大小数位。DECIMAL、BIGINT 精确。DOUBLE 的数字串取 Java 位生成
    (`java_double_digits`,两个版本都用 JDK17 数字串：Java 21 的 DecimalFormat 仍用 FloatingDecimal,见 notes-b13 N5)；截断位正好是末位 `5` 时，按 double 的**精确二进制值**与该数字串比较定方向，
    相等再看奇偶(与 JDK `DigitList.shouldRoundUp` 的 `alreadyRounded`/`valueExactAsDecimal` 等价，需写一个小大整数比较)。
  - DOUBLE、BIGINT 的小数位上限 340(`DOUBLE_FRACTION_DIGITS`),DECIMAL 不封顶(实现可设安全上限并报错，写进文档)。
  - 负数(含 `-0.0`、四舍五入后为 0 的负数)保留负号:`-0`、`-0.00`。NaN → `NaN`,±Infinity → `∞`/`-∞`(带前后缀)。
- **FE**:
  - 解析期 `register("format_number")`:2 个参数 → `sparkFn(FunctionSet.SPARK_FORMAT_NUMBER, args)`。
  - 分析期 case:第 1 参整数类 → cast BIGINT;DOUBLE → 保持;FLOAT → **保持 FLOAT**,由 BE 的 FLOAT 签名(400175/400176)在 C++ 里精确扩宽(FE 把 FLOAT 常量 cast DOUBLE 会折叠成十进制值 0.1,2026-12-13 test/sql 实测，见 notes-b13 N6);
    DECIMAL(非 256)保持，并在 `SparkDecimalFunctions.rectifyFunction` 加分支把参数定为 DECIMAL128(p,s)(同 SPARK_TO_CHAR);
    NULL → DOUBLE;LARGEINT → DECIMAL128(38,0);其余(含字符串)抛 `[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] ...
    Parameter 1 requires the "NUMERIC" type ...`。第 2 参 TINYINT/SMALLINT/INT → INT,字符串 → VARCHAR,NULL → INT,BIGINT、DECIMAL 等其余类型报错(2026-12-13 补测)。
    最后追加版本模式字面量。

### 2.3 encode → `spark_encode`

- **签名**:400173 `spark_encode(VARCHAR, VARCHAR, TINYINT) -> VARBINARY`,实现 `SparkStringFunctions::encode`
  (声明加在现有头文件，实现放新文件 `spark_encode.cpp`)。
- **字符集**:UTF-8、US-ASCII、ISO-8859-1、UTF-16(BOM `FEFF` + 大端)、UTF-16BE、UTF-16LE、UTF-32(大端，无 BOM)。
  - 模式 0(3.5):名字不分大小写，另接受这 7 个的 Java 别名(`utf8`、`ascii`、`latin1`、`iso8859_1`、`utf16`、
    `unicodebigunmarked` 等，列全);无法映射的字符(一个码点)替换成 `?`;其他字符集(如 GBK)报错，文案写明方言只支持这 7 个。
  - 模式 1(4.2):只认 7 个规范名(不分大小写),否则报 `[INVALID_PARAMETER_VALUE.CHARSET] The value of parameter(s)
    \`charset\` in \`encode\` is invalid: expects one of the iso-8859-1, us-ascii, utf-16, utf-16be, utf-16le, utf-32,
    utf-8, but got <名>.`;无法映射报 `[MALFORMED_CHARACTER_CODING] Invalid value found when performing \`encode\` with
    US-ASCII`(字符集名用调用时的规范大写名)。
  - 输入里的非法 UTF-8 字节按 U+FFFD 处理(Spark 字符串不会出现，文档注明);目标为 UTF-8 时直接拷贝。
  - 任一参数 NULL → NULL;字符集参数可以逐行变化。
- **FE**:解析期 `register("encode")`:2 个参数 → `fn("spark_encode", a0, a1, 版本模式字面量)`;第 1 参由 SR 隐式转
  VARCHAR(实测 `encode(12,'utf-8')` 为 `3132`,一致)。

### 2.4 map_from_entries → `spark_map_from_entries`

- **签名**:400174 `spark_map_from_entries(ANY_ARRAY) -> ANY_MAP`,实现 `SparkMapFunctions::map_from_entries`
  (新文件 `spark_map_functions.{h,cpp}`)。
- **语义**:数组 NULL → NULL;任一元素(struct)为 NULL → 整行 NULL;任一键 NULL → `[NULL_MAP_KEY] Cannot use null as
  map key.`;重复键 → `[DUPLICATED_MAP_KEY] Duplicate map key <键> was found, please check the input data. If you want
  to remove the duplicated keys, you can set "spark.sql.mapKeyDedupPolicy" to "LAST_WIN" so that the key inserted at
  last takes precedence.`;空数组 → 空 map;键值顺序保持数组顺序。重复检测用哈希(`fnv_hash` 分桶 + `equals`),不要 O(n²)。
- **FE**:
  - 解析期 `register("map_from_entries")` → `fn("spark_map_from_entries", arg)`。
  - 返回类型推导：在 Spark 包里写推导类,`PolymorphicFunctionAnalyzer` 的 `DEDUCE_RETURN_TYPE_FUNCTIONS` 只加一行注册
    (钩子行，带理由注释)。参数须为 `ARRAY<STRUCT<k, v>>`(恰好 2 个字段),结果 `MAP<k, v>`;否则抛
    `[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] ... Parameter 1 requires the "ARRAY" of pair "STRUCT" type, however ...`。

### 2.5 公共

- `FunctionSet` 加 `SPARK_TO_JSON`、`SPARK_FORMAT_NUMBER`、`SPARK_ENCODE`、`SPARK_MAP_FROM_ENTRIES` 常量。
- 四个函数都不能进 `SparkConstantFunctions` 的常量折叠(结果依赖版本模式和会话时区)。
- 重新生成 `SparkFunctionCatalog.java`,确认四个名字已不在拒绝清单。
- `tools/spark-compat/golden/function_status.csv`:四行改为 `aligned`,证据指向本批测试与探针。
- docs/en `Spark_sql_dialect.md`:四个函数从拒绝移到支持，写出上面的已知取舍;zh/ja 不动。
- 原生文件除钩子行和 `FunctionSet` 常量外 0 行改动。

## 3 测试(先写，撤改后必须变红)

- **BE gtest**(新文件，加进 `be/test/CMakeLists.txt`):`spark_json_functions_test.cpp`、`spark_format_number_test.cpp`、
  `spark_encode_test.cpp`、`spark_map_functions_test.cpp`。用例取自探针的实测值，两种版本模式都要覆盖；重点：
  - to_json:NULL 字段省略、嵌套、转义、Java 浮点(含两模式不同位的值)、BigDecimal 科学计数、时间偏移(含 `Z`、夏令时区)、
    Base64、map 的 DATE/DATETIME 键、const 与 nullable 列;
  - format_number:HALF_EVEN 居中(decimal 2.5/3.5/-0.5/0.125/1.005;double 2.5D/0.125D/1.005D)、`0.1D` 补 20 位、
    `-0`、NaN/∞、大数、模式串(`##.##`、`#,###,###.##`、`0.000`、`''`、`%`、`;` 负子模式、引号)、Malformed 与 `E` 报错、
    逐行变化的 d;
  - encode:7 个字符集、别名、两模式的无法映射与未知字符集、补充平面字符(UTF-16 代理对、ASCII 下一个 `?`)、NULL;
  - map_from_entries:基本、NULL 值、NULL 元素、NULL 数组、空数组、NULL 键与重复键报错(字符串键与整数键)、大数组的哈希路径。
- **FE 单测** `SparkP0FunctionsTest`:3.5 与 4.2 各跑一遍。覆盖：改名后的计划里出现 `spark_*` 和正确的版本模式字面量;
  format_number 各输入类型的 cast 与 DECIMAL(p,s) 保持;to_json options 与标量报错;map_from_entries 非 pair struct
  报错与返回类型;原生方言不受影响。
- **test/sql `test_spark_b13_p0_functions`**:每个函数的主流程、NULL、报错各一组，含表列输入。
- **harness**:部署后对集群跑 `p0_functions` 组，3.5 与 4.2 各一次。差异只允许进 allowlist 并写理由的有：3.5 的 GBK
  (方言报错)、`p0_to_json_decimal` 若因数组类型推导不同而差异(非 to_json 本身)。
- **撤改脚本**:新增 `plan-audit/toggle-fixes-l.py`(L1 to_json、L2 format_number、L3 encode、L4 map_from_entries,
  BE 与 FE 一并撤),`cycle.sh` 的 `revert` 与 `revert-be` 支持 L 项。

## 4 分工与顺序

1. **审计代理**:写代码、测试、文档、toggle 与 cycle 扩展，交付 `audit-b13.md`,最后一节是实施者清单。不编译，不提交。
2. **实施者**清单:
   1. sync;
   2. `be-ut` 本批四个 gtest,再 `revert-be` L1–L4;
   3. `fe-ut SparkP0FunctionsTest` 及受影响的现有类(SparkFunctionCatalog、SparkNumberFormat、PolymorphicFunction 相关),
      再 `revert` L1–L4;
   4. checkstyle;
   5. `build l1fix`;
   6. 写"待部署确认",等人说"同意部署 l1fix";
   7. deploy;
   8. test/sql:本批用例，加 b9、b10、b11 回归和 view_freeze;
   9. harness:`p0_functions` 两个版本，加 json、strings、complex 回归组;
   10. 拆分提交(BE、FE、文档与工具各一),不 push。
3. **需求负责人**:审查，在集群上抽测。

## 5 现成材料

- 期望值探针 `tools/spark-compat/diff/probes/p0_functions.sql`(58 条)和两个版本的原始输出 `../research/evidence-p0/`。
- `to_json` 的 BE 草稿(需求负责人写，未编译、无测试):`be/src/exprs/spark_json_functions.{h,cpp}`、
  `be/src/exprs/spark_digit_mode.h`。审计代理可以采用，但仍须先写测试再接入，并按第 2.1 节逐条核对。
