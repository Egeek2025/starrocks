# 二期第 3 批:T3(ANSI 报错变体)+ T1(开关统一)

需求负责人 2026-11-13 按 HEAD `216ff3f5205` 核对。`$PLAN = handbook/plans/active/2026-11-12-spark42-alignment/`。

**期望值**(都是实测原文，在 `$PLAN/research/evidence-p2/`):
- `t3.sql`(52 条):在 Spark 3.5.2、4.2.0 × ansi=false/true 下的输出为 `out-t3-{35,42}-{false,true}.txt`;
- `t3b.sql`(15 条):try_* 的版本差异与聚合溢出，输出为 `out-t3b-*`;
- SR 现状:`out-t3-sr42-{false,true}.txt`。

**代码事实**:由 researcher 逐条核对到行号，摘要在 §2。

## 1. 范围与需求负责人定的事项

**做**(规格 §7 T3、T1,按实测修正如下):

1. **报错格式**:错误文本统一为 `[ERROR_CLASS] 简短说明`,错误类一律用 4.2 的名字(规格 §2)。实测两版只在两处不同,都按 4.2:
   - `%`、`pmod` 除零:3.5 是 `DIVIDE_BY_ZERO`,4.2 是 `REMAINDER_BY_ZERO`;
   - DECIMAL 溢出:4.2 是 `NUMERIC_VALUE_OUT_OF_RANGE.WITH_SUGGESTION`。harness 只比第一段，不受影响。
   现有的 `Spark ANSI mode: invalid value ...` 文本改成 `[CAST_INVALID_INPUT] ...`,断言旧文本的测试(`spark_string_functions_test.cpp:100`、`SparkParserTest.java:153`)同步改掉。
2. **整数算术的宽度与回绕**:这一项在第 2 批登记为 `phase2-T3:`,本批做。
   - Spark 方言里，整数 `+ - *` 的结果类型等于两侧较宽的那个类型，不再扩宽。实测 `typeof(2147483647 + 1)`=int,`typeof(tinyint + tinyint)`=tinyint。
   - LEGACY 下溢出按二进制补码回绕，例如 `2147483647+1`=-2147483648,`cast(127 as tinyint)+cast(1 as tinyint)`=-128。
   - ANSI 下溢出报错:INT/BIGINT 报 `ARITHMETIC_OVERFLOW`,TINYINT/SMALLINT 报 `BINARY_ARITHMETIC_OVERFLOW`(实测第 7 条)。
   - 为保证回绕是确定的，不依赖 C++ 有符号溢出这种未定义行为，Spark 方言下整数 `+ - *` 在三种模式下都走新函数 `spark_add/subtract/multiply(a, b, eval_mode)`,用 `__builtin_*_overflow` 实现。浮点数和 DECIMAL 仍走原生算术。性能要求见 §5。
3. **一元负号与 abs**:`-x` 现在被解析成 `(-1)*x`(`SparkExprBuilder.java:336-341`)。对整数，在 ANSI 下改走 `spark_negate`,LEGACY 下要回绕，实测 `-(-2147483648)`=-2147483648。`abs` 在 Spark 方言改走 `spark_abs`:LEGACY 下 `abs(INT_MIN)`=INT_MIN(实测),ANSI 下报 `ARITHMETIC_OVERFLOW`。`SparkFunctionAlignment.java:107` 里那条 accepted 说明删掉。
4. **除法类**:
   - `/`(DOUBLE、DECIMAL):ANSI 下除零报 `DIVIDE_BY_ZERO`;
   - `div`:除零报 `DIVIDE_BY_ZERO`,`MIN div -1` 报 `ARITHMETIC_OVERFLOW`,LEGACY 下实测结果是 `-9223372036854775808`;
   - `%`、`pmod`:除零报 `REMAINDER_BY_ZERO`;
   - LEGACY 下除零都返回 NULL。
5. **DECIMAL**:运算结果超出精度，以及 CAST 超出精度，都报 `NUMERIC_VALUE_OUT_OF_RANGE`,例如实测第 15、16 条。
6. **字符串转换**:新增 `spark_string_to_{double,float,decimal,date,timestamp,boolean}(s, eval_mode)`,ANSI 下非法输入报 `CAST_INVALID_INPUT`。已有的 `spark_string_to_int/bigint[_ansi]` 保留，只改报错文本。第 2 批 `castTo` 里"本批先用显式 CastExpr"的那几类目标，改成用这些新函数。用户直接写的 `CAST(str AS <t>)` 也要在 ANSI 下报错(实测第 17–23 条)。`'1.5'` 转 int:LEGACY 下得 1,ANSI 下报错。
7. **数值转窄类型**:新增 `spark_cast_integral`,ANSI 下溢出报 `CAST_OVERFLOW`。LEGACY 下整数转窄整数回绕(`cast(300 as tinyint)`=44),浮点转整数饱和(`cast(3e10 as int)`=2147483647)。浮点转 float 溢出两种模式都是 `inf`,不报错。
8. **聚合**:
   - 整数 `sum` 在 ANSI 下溢出报 `ARITHMETIC_OVERFLOW`,LEGACY 下回绕(实测得 -9223372036854775808);
   - DECIMAL 的 `sum`、`avg` 溢出：ANSI 下报 `NUMERIC_VALUE_OUT_OF_RANGE`,LEGACY 下得 NULL;
   - **整数 `avg` 两种模式都不报错**,结果是 double,规格写的"整数 avg 溢出报错"不成立;
   - 现有的 `spark_sum/spark_avg` 只支持 DECIMAL(`aggregate_resolver_others.cpp:58-80`),本批加整数版的 `spark_sum` 和 `eval_mode` 参数。
9. **集合越界**(ANSI 下;map 缺 key 两种模式都返回 NULL):
   - `arr[i]` 报 `INVALID_ARRAY_INDEX`;
   - `element_at(arr, i)` 报 `INVALID_ARRAY_INDEX_IN_ELEMENT_AT`;
   - `elt` 报 `INVALID_ARRAY_INDEX`;
   - `element_at(arr, 0)` 两种模式都报 `INVALID_INDEX_OF_ZERO`。
10. **日期时间**:ANSI 下:
    - `to_date`、`to_timestamp` 解析失败报 `CAST_INVALID_INPUT`(实测不是规格写的 `CANNOT_PARSE_TIMESTAMP`);
    - `unix_timestamp`、`to_unix_timestamp` 报 `CANNOT_PARSE_TIMESTAMP`;
    - `make_date` 报 `DATETIME_FIELD_OUT_OF_BOUNDS`。
11. **其他函数**:ANSI 下 `parse_url` 报 `INVALID_URL`;`conv` 溢出、`round` 用负 scale 溢出都报 `ARITHMETIC_OVERFLOW`。LEGACY 下的实测值:`conv` 得 `'18446744073709551615'`,`round(2147483647,-1)` 得 -2147483646(注意这是回绕后的值)。
12. **try_\***:一律等于对应报错变体的 `eval_mode=2`(TRY),出错返回 NULL。**按版本开放**,实测(`out-t3b-*`):
    - 3.5 有:`try_add/subtract/multiply/divide/sum/avg/element_at/to_number/to_timestamp`;
    - 3.5 没有、4.2 才有:`try_mod/parse_url/make_timestamp/to_date`。3.5 快照下要像现在一样报"不支持"。
    - `try_divide`(N-S9,`SparkMathAggFunctions.java:128`)和 `try_mod`(alias 到 `mod`,`:82`)现在都受 sql_mode 除零位影响，在 ANSI 下会报错，本批一并修掉。
    - `try_avg` 两种模式都不报错(实测),保持现状。
13. **T1 开关统一**:删掉 `applyAnsiSqlMode`(`SparkConfMapper.java:224-240`)和它的调用(`SparkSetStmt.java:118-121`);SET(`:160-163`)和 RESET(`:218`)都只写 `spark_ansi_enabled`。`SparkCommandSetTest.testAnsiModeSetsSqlModeBits`(`:186-196`)改写为：两种 SET 写法下 `select 1/0` 都报 `[DIVIDE_BY_ZERO]`,且 sql_mode 位不变。**T1 放在本批最后一个 WP 做**,即所有报错变体都已就位之后。

**不做**:
- `x IN ()`:两版 Spark 的 SQL 语法都不接受空列表，实测第 44、45 条都是 ParseException;SR 的 Spark 语法(`SparkSqlBaseParser.g4:919-921`)也一样，所以这个情形在 SQL 里写不出来。规格 §7 T3 第 5 条和用户故事 13 作废，二期结束时报给人。
- DECIMAL 结果精度(`phase2-later`)、惰性求值(第 4 批)、视图固化(第 5 批)。
- 3.5 下 `sum` 溢出、`elt`、`parse_url` 等的错误类：在 3.5 实测里被 Py4J 包住了，看不到错误类，一律按 4.2 的错误类处理。

## 2. 代码事实(HEAD `216ff3f5205`)

- **sql_mode 位**:`SqlModeHelper.java:85`(`ERROR_FOR_DIVISION_BY_ZERO = 1<<26`)、`:94`(`ERROR_IF_OVERFLOW = 1<<35`)。这两位通过 `SessionVariable.java:6407-6411` 传给 BE。BE 读取的地方有 `arithmetic_expr.cpp:156,231,245-247,304-308,331-335,352-354`、`math_functions.h:508`、`decimal_cast_expr.h`、`decimal_binary_function.h`。FE 常量折叠在 `ScalarOperatorFunctions.java:1217-1224`(`handleDivisionByZero`)也读这一位。**删掉 T1 之后，这些路径在 Spark 方言 ANSI 下都不会再报错**,所以本批的报错变体必须覆盖到它们原来管的范围:整数和 DECIMAL 的溢出、除零、MOD。
- **BE 报错写法**:返回 `Status::InvalidArgument(msg)`,客户端看到的是 `msg: BE:<id>`,不带 `UDF ERROR:` 前缀。`set_error` 只登记到 process_status(`function_context.cpp:149-158`,`function_call_expr.cpp:211-218`,`pipeline_driver_executor.cpp:190-199`)。这是代码推断,**本批第一个 WP 先在 e2e 上实测一条，把客户端看到的原文写进进度**,再决定要不要调用 `set_error`。
- **常量参数**:现有 Spark 函数都是在 eval 时判断参数是不是常量，例如 `spark_string_functions.cpp:248-260`、`spark_number_format_functions.cpp:693-700`;`collect_set` 在 finalize 时读(`array_agg.h:692-707`)。`eval_mode` 照这个做法，在 eval 时读常量列，规格里写的"在 prepare 中读"不强求。
- **文件**:没有 `spark_math_functions.*` 这个文件，数学类函数放在 `math_functions.{h,cpp}`(`spark_pmod` 在 `math_functions.cpp:609-730`),或者新建 `spark_math_functions.{h,cpp}`,二选一;新建的话要接进 CMakeLists。公共辅助新建 `be/src/exprs/spark_errors.h`。
- **fn_id**:Spark 段目前最大是 400087(`functions.py:1690`),新函数从 400088 起顺排，第 1545 行过时的段注释顺手改掉。
- **数组下标**:Spark 方言里有 4 处构造，规格写的是 6 处:`SparkExprBuilder.java:742`(下标)、`SparkStringFunctions.java:188`(elt)、`SparkCollectionFunctions.java:197`(element_at/try_element_at)、`:207`(get)。字段名是 `checkIsOutOfBounds`(`CollectionElementExpr.java:24`),对应 thrift 的 `check_is_out_of_bounds`(`Exprs.thrift:242`)。BE 的报错文本在 `array_element_expr.cpp:57-76`。要让 Spark 方言用上 Spark 的错误类，可以新增可选的 thrift 字段，也可以在 FE 用别的办法标记，二选一。`try_element_at` 对应 TRY,越界返回 NULL;`get` 两种模式都返回 NULL(Spark 语义)。
- **整数扩宽**:发生在 `ExpressionAnalyzer.getArithmeticFunction` 的 `:2676-2678`(`getArithmeticExprBiggerType`)。Spark 方言的入口是 `analyzeSparkArithmetic`(`:846-905`)。第 2 批在 `:877` 加的注释要随本批更新。
- **Spark 方言已有的算术改写**:`SparkFunctionRewriter.rewriteArithmetic`(`:468-496`)只处理日期;`pmod` 在 `:167-168`、`:879`;`div` 两侧转 BIGINT(`ExpressionAnalyzer.java:858-862`)。

## 3. 做法

### 3.1 BE 公共部分

```cpp
// be/src/exprs/spark_errors.h
enum class SparkEvalMode : int8_t { LEGACY = 0, ANSI = 1, TRY = 2 };
Status spark_error(std::string_view error_class, std::string_view msg);   // Status::InvalidArgument("[" + class + "] " + msg)
StatusOr<SparkEvalMode> spark_eval_mode(FunctionContext* ctx, const Columns& columns, int idx);  // 只接受常量列,非常量直接报错
inline constexpr std::string_view kSparkRaisingFunctions[] = { ... };  // 第 4 批要用:会报错的函数名单
```

每个新函数的最后一个参数都是 `eval_mode`,类型 TINYINT,必须是常量。ANSI 模式下出错返回 `spark_error(...)`;TRY 模式下把出错的那一行置为 NULL;LEGACY 模式按 Spark 的 LEGACY 值处理(回绕、NULL 或饱和，按 §1 各条的实测)。

### 3.2 函数清单(fn_id 从 400088 起)

| 函数 | 签名(最后一个参数都是 `eval_mode`) | ANSI 错误类 |
|---|---|---|
| `spark_add` / `spark_subtract` / `spark_multiply` | TINYINT、SMALLINT、INT、BIGINT,两侧同类型 | `ARITHMETIC_OVERFLOW`;窄类型为 `BINARY_ARITHMETIC_OVERFLOW` |
| `spark_negate`、`spark_abs` | 整数 | `ARITHMETIC_OVERFLOW` |
| `spark_divide` | DOUBLE;DECIMAL 各宽度 | `DIVIDE_BY_ZERO` |
| `spark_int_divide` | BIGINT | `DIVIDE_BY_ZERO` / `ARITHMETIC_OVERFLOW` |
| `spark_remainder`、`spark_pmod`(现有 pmod 加参数) | 整数、DOUBLE、DECIMAL | `REMAINDER_BY_ZERO` |
| `spark_decimal_check` | DECIMAL 结果(包在 DECIMAL 的 `+ - * /` 外面) | `NUMERIC_VALUE_OUT_OF_RANGE` |
| `spark_string_to_{double,float,decimal,date,timestamp,boolean}` | VARCHAR | `CAST_INVALID_INPUT`(DECIMAL 超出精度时为 `NUMERIC_VALUE_OUT_OF_RANGE`) |
| `spark_cast_integral` | 数值 → 窄整数 | `CAST_OVERFLOW` |
| `spark_sum`(整数版新增，DECIMAL 版加参数)、`spark_avg`(DECIMAL 版加参数) | | `ARITHMETIC_OVERFLOW` / `NUMERIC_VALUE_OUT_OF_RANGE` |
| `spark_to_date` / `spark_to_timestamp` / `spark_unix_timestamp`(现有函数加参数) | | `CAST_INVALID_INPUT` / `CANNOT_PARSE_TIMESTAMP` |
| `spark_make_date` | | `DATETIME_FIELD_OUT_OF_BOUNDS` |
| `spark_parse_url`、`spark_conv`、`spark_round` | | `INVALID_URL` / `ARITHMETIC_OVERFLOW` |

实际用到的签名以 FE 改写需要为准，可以合并或者少做;偏离这张表的，在进度里说明。

### 3.3 FE 改写

- 在 `analyzeSparkArithmetic`、`SparkFunctionRewriter` 和第 2 批的 `castTo` 里，按节点快照的 `ansi()` 生成上表的函数，并加上 `eval_mode` 常量(ANSI 为 1,其余为 0);`try_*` 用 2。
- `try_*` 的注册放进 `SparkMathAggFunctions` 一类的地方，并把 `SparkFunctionCatalog` 不支持清单里的对应条目去掉，用 `gen_function_catalog.py` 重新生成。按版本开放用一期的 `Spark42NewFunctions` 机制。
- 新函数不加 `@ConstantFunction`,这样 FE 常量折叠不会把错误吞成 NULL;要确认 `select 1/0` 在 ANSI 下确实走到了 BE。

## 4. 测试(先红后绿)

- **BE gtest**:每个新函数测三种模式，覆盖边界值(MIN/MAX、0、-1、NULL、常量列和非常量列)。期望值按 §1 和实测原文;Spark 的 Java 回绕语义要逐条对上。
- **FE**:改写形状(EXPLAIN 里能看到 `spark_*` 和 `eval_mode`)、按版本开放的 try_*、T1(改写后的 `SparkCommandSetTest`)。
- **harness**:第 1 批的 `ansi_coercion` 里有 47–48 条"报错变体"类失败，本批要转绿。`t3.sql`、`t3b.sql` 新建探针组 `ansi_errors.sql`,`ansi=true/false` 两种都跑。
- **测试节奏(人 2026-11-13 定：无依赖的部分统一做，减少重复编译)**:
  1. 先把本批所有测试写完，覆盖 BE gtest、FE 单测和 harness 探针。新 API 先写占位实现:BE 函数先注册，函数体返回"未实现";FE 改写先不生效。这样测试能编译通过，失败原因是"行为不符"。
  2. 一次完整编译,BE 和 FE 各一次，跑出全部红，贴出失败统计和代表性的失败原文。
  3. 把全部实现写完。互相没有依赖的部分(BE 各函数、FE 各改写)一次写完，中途不编译、不跑测试。
  4. 再一次完整编译，跑出全部绿;不过的修完再编译。checkstyle 和 BE 的相关 gtest 一起跑。
  5. 有依赖的部分才排在后面单独来一轮:**T1(删 `applyAnsiSqlMode`)依赖所有报错变体就位**,可以和上面的实现一起写，但它的验证只认第 4 步之后那次全量的结果。
  6. 部署和 harness 只在全部绿之后做一次。

## 5. 门禁与验收

1. BE 和 FE 的测试先红后绿，贴出输出;FE 全量和 BE 相关 gtest 通过;checkstyle 0。
2. **部署**:本批 BE 也改了。部署前写"待部署确认",写明 FE、BE 两个都要部署。部署步骤照第 2 批事故后的新做法:先把制品复制到同一目录、命名为 `.new` 并校验，停进程，用 `mv` 覆盖，启动，再核对 sha256 和启动时间。线上文件不能先删。
3. **harness**:
   - `ansi=false` 两版都 PASS。因为整数宽度修好了,`phase2-T3:` 条目应当过期删除;删不掉的逐条说明。
   - `ansi=true` 是本批的门禁:`ansi_coercion`、`ansi_errors` 两组在两版下都 PASS(错误类一致);其余组的失败数要比第 2 批少(3.5 是 154/321,4.2 是 159/325)。剩下的失败只能是 `ansi_short_circuit`(第 4 批)和 `phase2-later`,不在这两类里的，逐条登记理由。
4. **性能**:Spark 方言 LEGACY 下整数加法改走 `spark_add` 之后，与改动前做一次对比。在 SR 上用同一张 1e7 行表跑 `select sum(a + b) from t`,前后各 5 次，取中位数。退化超过 5% 就停下回报。
5. **提交**:三个提交:`[Feature] Add the Spark ANSI error variants to the backend`(BE)、`[Feature] Rewrite the Spark dialect to the ANSI error variants and unify the ANSI switch`(FE)、`[Tool] ...`(探针和 allowlist)。不 push,前面的提交不改写。

## 6. 完成汇报

- HEAD 与新增提交;每个 WP 先红后绿的输出。
- e2e 实测到的客户端报错原文(§2);§1 第 2、3 两条的实现方式;偏离 §3.2 函数表的地方。
- 性能对比的数字。
- 四组 harness 的结果和失败数，与第 2 批对比;allowlist 的变化。
- 范围外发现的缺陷;未决问题。
