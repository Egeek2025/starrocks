# 第 16 批审计:浮点负零、视图字面量类型、map()/map_from_arrays、复杂类型 CAST 到 STRING

施工说明:`batch16-leftovers.md` 第 1.1–1.4 节。证据:`research/evidence-b16/spark-{3.5,4.2}-LEGACY.txt`
(`probes/b16_leftovers.sql`,本批追加了 D 段 14 条、跟进时又追加 E 段 17 条 `b16_mget_*` 探针)与 `research/evidence-b16/spark-scratch-audit.txt`
(审计时的临时探针 zz_*,探针文件已删除,输出原样保留)。本机没有编译环境:FE、BE、gtest 都没编译、没跑,
第 8 节列出编译风险。

## 1. 结论

| 项 | 根因 | 修法 | 原生方言 |
|---|---|---|---|
| 1.1 负零 | Spark 方言把 `-x` 解析成 `(-1) * x`,浮点乘法走原生 `MulOp`,它对浮点 `l==0 \|\| r==0` 直接返回 +0(`arithmetic_operation.h`,JIT 同样) | **第二轮(性能超阈值,4.1):只修一元负号**:非常量浮点一元负号改写成原生 `negative(x)`(实现是 `-v`,保留符号);浮点乘法退回原生 `MulOp`,遇 0 得 +0.0,列为已知差异;两个常量相乘仍是原生 `*`,由规划器的 `ScalarOperatorFunctions.multiplyDouble`(IEEE)折叠,保留符号。第一轮的 `spark_multiply(DOUBLE)` 改写、BE 实例、FE 折叠函数全部删除 | 不变(MulOp 没改) |
| 1.2 视图字面量 | 视图存 AST2SQLVisitor 打印的 StarRocks SQL,由 StarRocks 解析器回读:DOUBLE 打印 `1.0E20` 回读成 DECIMAL;INT `1` 回读成 TINYINT;DATE 打印成字符串;回读的列不按存储的 schema 转换 | 新 `SparkViewDefinitions.toSql`:Spark 语句的 CREATE/ALTER VIEW 用带类型的打印器:浮点 `CAST('<Java 文本>' AS DOUBLE\|FLOAT)`、`DATE '..'`/`DATETIME '..'`、DECIMAL 与重解析类型不同时 `CAST(.. AS DECIMAL(p,s))`、值位置的整数与按值推断的类型不同时 `CAST(v AS INT…)` | 不变(只在 `ParsedDialect.SPARK` 时走新打印器) |
| 1.3 map()/map_from_arrays | `map(...)` 是原生 MapExpr(重复键取后者、接受 NULL 键);`map_from_arrays` 是原生函数(同样不判重) | 非空 `map(...)` 在 afterVisit 改写成 `spark_map_from_arrays(array(k..), array(v..), mode, constant)`;`map_from_arrays` 解析期规则改为同一函数;BE 新函数复用 map_from_entries 的判重(NULL_MAP_KEY、DUPLICATED_MAP_KEY、4.2 的 -0.0 规则);`size`/`cardinality` 对构造器直接取元素个数 | 不变 |
| 1.3 跟进 `map(...)[k]` | Spark 优化器 `SimplifyExtractValueOps` 把构造器下标改写成 `CaseKeyWhen`,不建 map;我们建 map,列键重复或 NULL 时报错 | 非常量构造器的 Spark 下标在 beforeVisit 改写成 `CASE WHEN key = k1 THEN v1 ... END`(4.5) | 不变 |
| 1.4 复杂类型 CAST 到 STRING | 原生 CAST 不支持 ARRAY/MAP/STRUCT → STRING(报错) | 非 TRY 与 TRY 的 CAST 都改写成 `spark_complex_to_string(x, mode)`,BE 按 Spark 的 `ToStringBase` 写文本 | 不变(原生仍报错) |

## 2. 改动清单

FE main(`fe/fe-core/src/main/java/com/starrocks/`):

- `connector/parser/spark/function/SparkFunctionRewriter.java`:`rewriteUnaryMinus` 加浮点分支(第一轮在
  `rewriteAddSubtractMultiply` 加的浮点乘法分支 `isFloatingMultiply`、`rewriteFloatingMultiply` 第二轮已删);`rewriteSparkCast` 开头先试
  `complexToString`(TRY 与非 TRY 都走);新 `rewriteSparkMap(MapExpr, Context)`;删去第 15 批的
  `keepStructLiteralTypes`(被 1.2 的通用打印器取代)与 `case NAMED_STRUCT`。
- `connector/parser/spark/SparkConstantFunctions.java`:第一轮加的 `@ConstantFunction spark_multiply(DOUBLE, ...)`
  第二轮已删,文件与 HEAD 相同。
- `connector/parser/spark/SparkExprBuilder.java`:`visitCast` 给 CastExpr 打 dialect context(`complexToString`
  要版本模式;之前 CAST 节点不带)。
- `connector/parser/spark/SparkDialectHooks.java`:afterVisit 处理带 Spark context 的 MapExpr。跟进:beforeVisit 的 Spark 下标
  分支与 `isSparkSubscript`;`SparkFunctionRewriter` 新 `MAP_CONSTRUCTORS`、`mapConstructorSemantics`、
  `rewriteMapConstructorLookup`(4.5)。
- 新 `connector/parser/spark/SparkViewDefinitions.java`:Spark 视图定义打印器(第 4.2 节)。
- `catalog/FunctionSet.java`:`SPARK_MAP_FROM_ARRAYS`、`SPARK_COMPLEX_TO_STRING`。
- 新 `connector/parser/spark/function/SparkMapFromArraysDeduce.java` 与 `sql/analyzer/PolymorphicFunctionAnalyzer.java`
  注册:返回 `MAP<item0, item1>`;非数组参数报 `DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE`。
- `connector/parser/spark/function/SparkP0Functions.java`:`map_from_arrays` → `spark_map_from_arrays(a, b, mode, false)`。
- `connector/parser/spark/function/SparkFunctionAlignment.java`:`map_from_arrays` 移出 PROVEN_EQUIVALENT。
- `connector/parser/spark/function/SparkCollectionFunctions.java`:`size`、`cardinality` 先试 `constructorSize`。
- `sql/analyzer/ViewAnalyzer.java`:CREATE VIEW、ALTER VIEW 在 `ParsedDialect.SPARK` 时用 `SparkViewDefinitions.toSql`。

FE test:新 `SparkB16LeftoversTest`(13 例);`SparkFunctionDispositionTest`(SPARK_MAPPED 加 map_from_arrays);
`SparkVersionAlignmentTest`(`size(array(1))` 现在折成字面量,换成 `size(array_distinct(array(1)))`)。

BE:`be/src/exprs/spark_math_functions.{cpp,h}` 第二轮恢复为 HEAD(`spark_multiply<TYPE_DOUBLE>` 已删);`spark_map_functions.{cpp,h}`
(抽出 `check_map_keys`/`key_hashes`/`make_map`/`unpack_array`,新 `map_from_arrays`);`spark_json_functions.{cpp,h}`
(`SparkComplexStringWriter`、`complex_to_string`);`gensrc/script/spark_functions.py`(400179–400182;400178 是第一轮的
DOUBLE `spark_multiply`,已删,留注释、不复用)。

BE test:`spark_ansi_functions_test.cpp` 第二轮恢复为 HEAD(`doubleMultiplyKeepsTheSignOfZero` 随实现删除);
`spark_map_functions_test.cpp`(4 例 `mapFromArrays*`);`spark_json_functions_test.cpp`(`SparkComplexToStringTest` 8 例)。

其他:`test/sql/test_spark_b16_leftovers/T/test_spark_b16_leftovers`(只有 T);
`tools/spark-compat/diff/probes/b16_leftovers.sql`(D 段);`research/evidence-b16/*`;
`tools/spark-compat/golden/function_status.csv`(cast、size 两行,CRLF,132 行不变);
`docs/en/sql-reference/Spark_sql_dialect.md`;`plan-audit/toggle-fixes-p.py`(新)、`toggle-fixes-n.py`(退役 N6)、
`cycle/cycle.sh`(P 项)。

## 3. 实测要点(决定设计的事实)

- 1.1:`b16_nz_*` 两版一致:`f * -1`、`-f`、`f * 0.0D * -1`、`(-f) / 3` 对 0.0 列都是 `-0.0`;`0 - f` 是 `0.0`;
  DECIMAL 无负零。Spark 的 `/` 本批之前已走 `spark_divide`(IEEE),所以 `f / -1` 没问题,问题只在乘法与一元负号。
- 1.3:
  - 两版重复键都报 `DUPLICATED_MAP_KEY`,文本是后出现那个键的原值;NULL 键报 `NULL_MAP_KEY`(`b16_map_null_key*`)。
  - `map_from_arrays` 遇 NULL 数组返回 NULL;长度不同报 `The key array and value array of MapData must have the same
    length.`(没有错误类,`b16_mfa_length`)。
  - 4.2 判重时把 -0.0 规范成 0.0(`b16_map_two_keys` 4.2 报 `Duplicate map key -0.0`,3.5 返回 `[0.0, -0.0]`);
    存的键保留原值(`b16_mfa_single_key`、`b16_map_mixed_key` 两版都是 `-0.0`);只有全常量的 `map()` 在 4.2 存
    规范后的键(`b16_map_literal_key` 4.2 是 `0.0`;Spark 解释执行折叠了它)。
  - `size(map(f,1,f,2))` 是 2、`cardinality(map(null,1))` 是 1、不报错(`b16_size_constructor`):Spark 优化器
    `SimplifyExtractValueOps` 对构造器直接取元素个数,不建 map。施工说明里 size 的期望值就是这个怪癖的产物,
    本批照做(4.3 节)。
  - `map(...)[k]`(E 段 `b16_mget_*`,3.5.2 与 4.2.0 完全一致):
    - 构造器有非常量的键或值时,优化器改写成 `CaseKeyWhen`、不建 map:列键重复取**第一个**匹配
      (`map(g,'a',0,'b')[0]`、`[g]`、`map(0,'a',g,'b')[0]` 都是 `a`;`b16_mget_rows` 三行都是 `a`);
      键全常量、值有列也算(`map(1,g,1,id)[1]` 是 g,`b16_mget_const_keys_col_value`)。
    - 列的 NULL 键不报错、不匹配任何查找(`b16_mget_null_key_col`:`b`、NULL);NULL 查找键或找不到是 NULL。
    - 比较是 EqualTo:-0.0 与 0.0 互相找到(`b16_mget_neg_zero_col`:`a a a`);NaN 找到 NaN(`b16_mget_nan_col`:`b`)。
    - 全常量的 map 先被 ConstantFolding 建出来,照常报错(`b16_mget_const_dup`、`_const_null`,以及列查找键
      `b16_mget_const_map_col_lookup`)。
    - `element_at`、`try_element_at` 不被简化,建 map 并报错(`b16_mget_element_at*`、`b16_mget_try_element_at`)。
    - 经子查询列取下标,子查询被合并后照样简化,返回 `a`(`b16_mget_subquery`)。
    - 嵌套 `map(g, map(g,1,0,2), 0, map(0,3))[0][0]` 报 DUPLICATED_MAP_KEY 0:外层是 CASE,选中的值是内层 map,
      内层照常建(`b16_mget_nested`)。结果类型是 map 值类型(`b16_mget_type`:double)。
- 1.4:格式 `[1, null]`、`{a -> 1}`、`{1, x}`(struct 只写值)、NULL 写 `null`、任意嵌套;字符串与二进制原样;
  DOUBLE/FLOAT 用 Java 文本;DECIMAL 是 `BigDecimal.toString`(`zz_cs_dec_zero`:`0E-8`、`1.000E-7`;
  `b16_cs_decimal_text`);时间戳去掉小数末尾的 0(`[2026-01-02 03:04:05.123]`);INTERVAL 写 `INTERVAL '1' DAY`。

## 4. 设计选择与理由

### 4.1 负零:第二轮只修一元负号,浮点乘法留在原生 MulOp

原生 `MulOp` 的 `l==0||r==0 → 0` 是为了省乘法,浮点路径也被它覆盖,JIT 里同一个选择。改原生会改变默认方言所有
浮点乘法的结果,影响面太大,所以从未考虑。

- 第一轮:Spark 方言把非常量浮点乘法改写成 `spark_multiply(DOUBLE)`(BE 新增 IEEE 实例),一元负号改成原生
  `negative`。
- 性能实测(实施者,`b16/perf-float-mul.sql`,tpcds_sf100 的 store_sales 2.88 亿行、13 次非常量 DOUBLE 乘法,
  legacy 模式,各 6 次去掉第 1 次取中位数):b16fix 0.993 秒(1.030、0.884、0.993、1.031、0.943),n1fix2 0.880 秒
  (0.891、0.880、0.916、0.850、0.877),慢 12.8%,超过人定的 10% 阈值。原因是乘法离开了原生 `MulOp` 的 JIT 与
  向量化路径。
- 第二轮(人定方案):退回"只修一元负号"。浮点乘法回到原生 `MulOp`;`spark_multiply(DOUBLE)` 的 FE 改写、
  BE 实例、FE `@ConstantFunction`、gtest 全部删除,不留死代码;gensrc 的 400178 删除、不复用。
- 一元负号仍是 `negative(x)`(`-v`,一次取负,没有乘法,性能与原生 `(-1) * x` 同级),`-f`、`negative(f)`、`(-f) / 3`
  得 `-0.0`,与 Spark 一致。
- 两个常量相乘本来就不改写:原生 `*` 由规划器的 `ScalarOperatorFunctions.multiplyDouble`(Java IEEE 乘法)折叠,保留符号
  (b16_nz_const 一致)。需求负责人说"保留 P13",但 P13 撤的是第一轮新增的 `SparkConstantFunctions.sparkMultiplyDouble`;
  它只折叠 `spark_multiply(DOUBLE)` 调用,第二轮不再生成这种调用,BE 也没有这个签名,留下就是死代码,所以一并删除,
  P13 退役。"两个常量按 IEEE 折叠"的行为不变,`testConstantFloatingProductFoldsWithTheSign` 改为守卫原生
  `multiplyDouble` 的符号。
- 除法:Spark 方言的 `/` 一直走 `spark_divide`(IEEE),`f / -1` 等(b16_nz_div)在 b16fix 的 R 里与 Spark 一致,不受本轮影响;
  只有"除一个乘积"(如 `(f * -1) / 3`)会因乘积已是 +0.0 而不同,文档按乘法的已知差异写。

### 4.2 视图字面量:通用打印器

第 15 批的 `keepStructLiteralTypes` 只修了 struct 字段。根因在"存 StarRocks SQL、按文本回读"这一层,所以改在
打印处:`SparkViewDefinitions.TypedLiteralVisitor extends AST2SQLVisitor`,只重写字面量的打印。

- 浮点、日期、DECIMAL 任何位置都带类型打印(文本回读一定错,带类型永远对)。
- 整数只在"值位置"带类型:select 项及其输出、`CASE` 的 THEN/ELSE、`if`(第 2 个参数起)、`nullif`(第 1 个)、
  `ifnull/nvl/coalesce/greatest/least`、`named_struct` 的值,递归。其他位置的整数照原文打印,因为
  `GROUP BY 1`、`ORDER BY 1`、`round(x, 1)` 的标度、`lag` 的偏移、`PIVOT` 值这些位置需要裸数字;
  GROUP BY、ORDER BY、PIVOT 内的字面量一律原样。
- digest 模式原样(不影响 SQL 指纹)。
- 默认方言视图走原来的 `AstToSQLBuilder`,文本一字不变(`testTheDefaultDialectViewKeepsItsText`)。
- 物化视图没改:Spark 会话不能建物化视图(定义语句不降级),`MaterializedViewAnalyzer` 恢复原样。

旧视图无法自动修复:存的文本已经丢了类型(`1.0E20` 分不出原来是 DOUBLE 还是 DECIMAL),文档写了"重建视图"。

### 4.3 map() 与 size 的怪癖

- `map(...)` 在 afterVisit 改写:此时 MapExpr 已分析、键值类型已统一,直接拆成两个数组;`constant` 标记传给 BE,
  只有全常量的 4.2 map 存规范后的键(复现 Spark 折叠)。
- 空 `map()` 保持原生(无键可判)。
- `size`/`cardinality` 对构造器直接给元素个数:这是 Spark 优化器的行为,不是语义规则,但施工说明的期望值依赖它,
  且不做的话 `size(map(f,1,f,2))` 在我们这边会报 DUPLICATED_MAP_KEY 而 Spark 返回 2。代价:`size(array(1))`
  变成字面量,计划文本变化(已改 `SparkVersionAlignmentTest`)。
- `map(...)[k]` 跟进对齐,见 4.5。

### 4.5 `map(...)[k]`:按 Spark 优化器改写成 CASE(跟进)

- 位置:`SparkDialectHooks.beforeVisit` 的 `CollectionElementExpr` 分支。只认 Spark 解析器的下标(`isSparkSubscript`:
  零基、SUBSCRIPT_ANSI/LEGACY 访问种类、不是 element_at/elt/get),此时子节点已分析、自身未分析(分析会清掉这些标志)。
- 怎么认出构造器:`rewriteSparkMap` 把非常量构造器生成的 `spark_map_from_arrays` 调用放进 `MAP_CONSTRUCTORS`
  (Guava `MapMaker().weakKeys()`,按身份比较、弱引用,值是构造器的 SparkSemantics)。用户写的 `map_from_arrays`
  不进表,所以 `map_from_arrays(...)[k]` 照常建 map(Spark 也不简化它);节点被克隆后查不到,退回建 map,是保守方向。
  没有改 AST 类,也没有改原生文件。
- 改写:`CASE WHEN key = k1 THEN v1 WHEN key = k2 THEN v2 ... ELSE CAST(NULL AS <值类型>) END`,`key` 先转成 map 的
  键类型(GetMapValue 的隐式转换),每个比较用 `ctx.copyOf(key)`,比较与 CASE 都带 Spark context(与 batch 的
  `rewriteInPredicate` 同一写法)。键与值直接取两个数组里已分析、已转成公共类型的子节点。
- 全常量构造器不进表:Spark 先常量折叠建 map 再报错,我们照常走 `spark_map_from_arrays`。
- 视图存 CASE 文本,三种会话都能回读。

### 4.4 复杂类型 CAST

`CastExpr` 之前没有 dialect context(版本模式取不到),本批在 `SparkExprBuilder.visitCast` 打上。新函数按
Spark 3.5/4.2 的 `Double.toString` 差异传版本模式(与 `to_json` 共用 `DigitMode`)。DECIMAL 写
`BigDecimal.toString`,与已有 `to_json` 的 `append_java_big_decimal` 共用;注意标量 `CAST(DECIMAL AS STRING)` 仍是
StarRocks 文本(`0.00000000`),只有复杂类型内部的元素按 Spark(7.5)。

## 5. 原生文件的影响面

| 文件 | 改动 | 原生行为 |
|---|---|---|
| `sql/analyzer/ViewAnalyzer.java` | `ParsedDialect.SPARK` 时换打印器 | 默认方言走原分支,不变 |
| `sql/analyzer/PolymorphicFunctionAnalyzer.java` | 注册 `spark_map_from_arrays` 的返回类型推断 | 只对新函数名生效 |
| `catalog/FunctionSet.java` | 两个常量 | 无 |
| `gensrc/script/spark_functions.py` | 新函数 ID 400178–400182(已核对唯一) | 无 |
| `be/src/exprs/spark_map_functions.cpp` | map_from_entries 抽出辅助函数,逻辑不变 | Spark 专用文件 |

原生方言行为没有改变。

## 6. 测试与撤改

### 6.1 FE `SparkB16LeftoversTest`(13 例)

| 用例 | 覆盖 |
|---|---|
| testFloatingNegationKeepsTheSignAndProductsStayNative | 一元负号走 negative(第二轮守卫:浮点乘积留在原生 `*`,不含 spark_multiply,计划里也没有),3.5 与 4.2 |
| testOtherProductsKeepTheirPaths | 整数、DECIMAL 乘法与常量负号不走新路径 |
| testConstantFloatingProductFoldsWithTheSign | 原生 `multiplyDouble` 的 IEEE 折叠保留符号;两个常量的 `*` 仍是 ArithmeticExpr |
| testComplexCastToStringRunsTheSparkFunction | ARRAY/MAP/STRUCT → STRING、TRY_CAST |
| testTheDefaultDialectKeepsTheNativeComplexCast | 默认方言不变 |
| testMapAndMapFromArraysRunTheSparkFunction | map()、map_from_arrays 的改写与 constant 标记 |
| testSizeOfAConstructorIsTheElementCount | size/cardinality 构造器怪癖 |
| testTheLookupOfAConstructorIsACase | 非常量构造器下标是 CASE、不含 spark_map_from_arrays;值类型;查找键转成键类型;常量 map、element_at、try_element_at、map_from_arrays、子查询列照常建 map;嵌套;视图存 CASE 并在三种会话回读 |
| testTheDefaultDialectKeepsTheNativeMap | 默认方言 MapExpr 不变 |
| testViewLiteralsKeepTheirTypes | 24 列字面量在 3.5、4.2、StarRocks 会话回读的类型 |
| testViewKeepsOrdinalsAndIntegerArguments | GROUP BY/ORDER BY 序号不被包 CAST,视图可回读 |
| testBatchFunctionsInAView | 本批函数进视图后保留版本模式 |
| testTheDefaultDialectViewKeepsItsText | 默认方言视图文本不变 |

### 6.2 BE gtest

`SparkAnsiArithmeticTest.doubleMultiplyKeepsTheSignOfZero`;`SparkMapFunctionsTest.mapFromArrays{BuildsTheMap,
ChecksTheKeys,NegativeZeroKeysByVersion,ArgumentsAreChecked}`;`SparkComplexToStringTest.{arrays,maps,structs,
nestedValues,doublesAndFloats,decimals,otherElementTypes,constantsAndTheVersionMode}`。

### 6.3 test/sql `test_spark_b16_leftovers`

只有 T,期望值写在每条语句前的注释里,标了来源探针(`b16_*`、`zz_*`)或"derived"。没有 R:实施者用 sql-record
生成后逐条对照注释。默认方言段落的几条是推断(原生 MulOp 给 0、原生 map 取后者、原生拒绝复杂 CAST)。

### 6.4 撤改(`toggle-fixes-p.py`,P2、P4–P12、P14;P1、P3、P13 第二轮退役,编号不复用)

| 项 | 撤掉什么 | 前端/后端 | 应变红 |
|---|---|---|---|
| P2 | 浮点一元负号改写 | revert | SparkB16LeftoversTest.testFloatingNegationKeepsTheSignAndProductsStayNative、testBatchFunctionsInAView |
| P4 | 视图带类型字面量 | revert | testViewLiteralsKeepTheirTypes;SparkP0FunctionsTest.testStructLiteralsKeepTheirTypesInAView |
| P5 | map() 改写 | revert | testMapAndMapFromArraysRunTheSparkFunction、testBatchFunctionsInAView |
| P6 | map_from_arrays 规则 | revert | testMapAndMapFromArraysRunTheSparkFunction、testBatchFunctionsInAView |
| P7 | size 构造器 | revert | testSizeOfAConstructorIsTheElementCount |
| P8 | BE 4.2 的 -0.0 比较 | revert-be | SparkMapFunctionsTest.mapFromArraysNegativeZeroKeysByVersion |
| P9 | BE 常量 map 存规范键 | revert-be | 同上 |
| P10 | BE 判重 | revert-be | mapFromArraysChecksTheKeys、mapFromArraysNegativeZeroKeysByVersion |
| P11 | 复杂类型 CAST 改写 | revert | testComplexCastToStringRunsTheSparkFunction、testBatchFunctionsInAView |
| P12 | BE complex_to_string | revert-be | SparkComplexToStringTest.* |
| P14 | 构造器下标的 CASE 改写 | revert | testTheLookupOfAConstructorIsACase |

`toggle-fixes-n.py` 的 N6(keepStructLiteralTypes)随该方法删除而退役,文档串注明由 P4 覆盖;N8 的锚点行在
map_from_arrays 里改了写法(`compared_keys`),保证仍唯一;`toggle-fixes-l.py` 的 L4 锚点
(`const TypeDescriptor* key_type = nullptr;`)同理,map_from_arrays 改成了条件表达式。

## 7. 待需求负责人确认

1. **`map(...)[k]` 已修**(需求负责人不接受差异,跟进对齐,见 3、4.5)。剩下两处差异写进了文档的 Accepted differences,
   请确认:(a) 经子查询或 CTE 列取下标,Spark 合并子查询后简化、返回第一个匹配,我们建 map 并报错——要对齐得在
   优化器里做,本批不做;(b) NaN 查找:Spark 的 EqualTo 让 NaN 找到 NaN(`b16_mget_nan_col` 是 `b`),CASE 用方言的
   `=`,若 StarRocks 的 DOUBLE `=` 对 NaN 返回 false(BE 未核对),这里得 NULL。推荐:(a)(b) 都接受;(b) 若要对齐,
   应整体解决方言里 NaN 的等值比较,不单为 map 下标做。
2. **size 怪癖照做**:推荐保留(施工说明期望值依赖它,且与 Spark 结果一致);代价是 `size(array(...))` 的计划文本变化。
3. **数组元素 DECIMAL 公共类型**:4.2 的 `array(1.50BD, cast(0 as decimal(10,2)))` 推成 decimal(38,2) 等,与 3.5
   不同,是类型推断差异、不是本批格式问题,本批未处理。推荐:记入 backlog。
4. **INTERVAL 元素**:SR 没有该类型,文档列为不支持。
5. **物化视图 `simpleViewDef` 与 inline 定义都没改**:Spark 会话建不了物化视图,所以不需要;旧版 Spark 会话建的 MV
   保留原定义。推荐:不改。
6. **整数值位置的启发式**:只在列值位置包 `CAST(v AS INT)`。若某函数参数要求裸字面量但被列在值位置函数表里(当前表
   只有 if/nullif/coalesce/ifnull/nvl/greatest/least/named_struct 与 CASE),回读会失败;`lag` 默认值、窗口偏移等
   不在表内,保持原样。推荐:按现表上线,fe-ut 与 test/sql 有回读覆盖。
7. **旧视图无法自动修复**:推荐在发布说明里提示重建 Spark 方言视图。
8. **标量 DECIMAL → STRING 与复杂类型内元素的文本不一致**(`0.00000000` vs `0E-8`):标量 CAST 本批没动(Spark 本身
   标量也是 `0E-8`,这是已有差异)。推荐:后续批次把标量 CAST 也改成 `BigDecimal.toString`,本批不扩大范围。
9. **浮点乘法的负零:性能超阈值,已退回只修一元负号**。人定"全修但先测性能、超 10% 退回"。实测 b16fix 中位数 0.993 秒、
   n1fix2 0.880 秒,慢 12.8%(4.1 列出逐次数据)。第二轮浮点乘法回到原生 `MulOp`,零乘积得 0.0(Spark -0.0),写进文档的
   Accepted differences;一元负号、除法、两个常量相乘仍与 Spark 一致。
10. **计划文本变化**:Spark 方言里 `-f` 显示为 `negative`(浮点 `*` 第二轮已恢复原样),`map(...)` 显示为
    `spark_map_from_arrays`,`map(...)[k]` 显示为 CASE。依赖计划文本的测试可能需更新(wide 会暴露)。

## 8. 编译风险(没编译过,第一次 be-ut / fe-ut 时重点看)

- BE `spark_math_functions.cpp`:`DEFINE_BINARY_FUNCTION_WITH_IMPL` 与 `VectorizedStrictBinaryFunction<...>::evaluate
  <TYPE_DOUBLE>` 的模板参数写法(参照 `binary_function.h` 现有用法);`spark_eval_mode(context, columns, 2)` 的返回类型。
- BE `spark_map_functions.cpp`:抽出的辅助函数在匿名命名空间里的声明顺序;`make_map` 返回 `ColumnPtr(std::move(..))`;
  `FunctionContext::TypeDesc` 的 `children` 字段类型(TypeDescriptor 向量)。
- BE `spark_json_functions.cpp`:`SparkComplexStringWriter` 复用的 `resolve/slice_at/fixed_at` 签名;DATETIME 的
  `snprintf` 与 `TimestampValue` 的取字段接口。
- BE test:`ColumnHelper::create_const_column<TYPE_DOUBLE>` 作为 `call` 的常量参数;`SparkComplexToStringTest` 与
  `mapFromArrays*` 里自写的列构造辅助函数(DatumStruct、嵌套数组列)。编译不过贴原文,不要自己改。
- FE:`SparkViewDefinitions` 继承的 `AST2SQLVisitor` 构造器参数(`FormatOptions`)与可重写方法签名
  (`visitSelect`、`visitPivotRelation`、`visitGroupByClause`、`visitOrderByElement`);`ScalarType.getScalarPrecision()`。
- FE(跟进):`SparkFunctionRewriter` 新 import `com.google.common.collect.MapMaker` 与 `java.util.Map`;`MAP_CONSTRUCTORS` 的
  泛型 `Map<Expr, SparkSemantics>` 由 `makeMap()` 推断。
- FE:`SparkMapFromArraysDeduce` 实现的接口名与 `PolymorphicFunctionAnalyzer.DEDUCE_RETURN_TYPE_FUNCTIONS` 的值类型。

## 9. 风险

- 视图打印器影响所有 Spark 方言新建的视图;回读失败会让视图不可查询。fe-ut 的三会话回读与 test/sql 的视图段是主要防线。
- `size` 怪癖改变了 `size(array(...))` 的计划(常量),可能影响依赖计划的 Spark 测试。

## 10. 实施者清单(第 16 批,构建名 p1fix)

所有命令在 dev03 上执行,工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41`,目录是其中的 `$PLAN`
(`PLAN=handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2`)。只用固定入口。任何一步和期望不符,贴出原文并写 STOP。

### 10.1 sync

```bash
cd $PLAN
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:SYNC OK。本批在同步前缀内新增或变化的文件:fe/fe-core main 12(含新 SparkViewDefinitions.java、
#   SparkMapFromArraysDeduce.java)、test 3(含新 SparkB16LeftoversTest.java)、be/src 6、be/test 3、gensrc/script 1、
#   plan-audit 的 toggle-fixes-n/-p 2。贴出 files 数
# STOP:超过 50MB、sha256 不一致
```

### 10.2 be-ut(绿)

```bash
./cycle/cycle.sh be-ut "SparkMapFunctionsTest.*:SparkComplexToStringTest.*:SparkJsonFunctionsTest.*:SparkAnsiArithmeticTest.*" p1-be-green
# 期望:0 FAILED;SparkMapFunctionsTest 15 例(含 4 个 mapFromArrays*),SparkComplexToStringTest 8 例,
#   SparkAnsiArithmeticTest 含 doubleMultiplyKeepsTheSignOfZero
# STOP:编译失败(贴前 30 行,不要自己改代码);任何 FAILED
```

### 10.3 fe-ut(绿)

```bash
./cycle/cycle.sh fe-ut "SparkB16LeftoversTest,SparkP0FunctionsTest,SparkP1FunctionsTest,SparkFunctionDispositionTest,SparkVersionAlignmentTest,SparkQueryExtTest,SparkMaterializedViewDialectTest,SparkOutputColumnNameTest,SparkTypeCoercionLiteralTest,SparkFunctionAlignmentTest,SparkFunctionAlignmentGuardTest,SparkFunctionSemanticsTest,SparkFunctionTest,SparkVersion42PlanTest,SparkDialectHooksGateTest,SparkStoredArrayAccessTest,SparkTemporaryTableTest" p1-green
# 期望:0 failures、0 errors;SparkB16LeftoversTest 13 例
# STOP:编译失败(贴前 30 行);某个类 Tests run 0;新用例以外的类出现失败(贴出,不要改)
```

### 10.4 revert(先红,逐项)

```bash
for p in P1 P2 P5 P6 P7 P11 P13 P14; do ./cycle/cycle.sh revert "SparkB16LeftoversTest" "$p" || break; done
./cycle/cycle.sh revert "SparkB16LeftoversTest,SparkP0FunctionsTest" P4
./cycle/cycle.sh revert-be "SparkAnsiArithmeticTest.doubleMultiplyKeepsTheSignOfZero" P3
./cycle/cycle.sh revert-be "SparkMapFunctionsTest.mapFromArrays*" P8
./cycle/cycle.sh revert-be "SparkMapFunctionsTest.mapFromArrays*" P9
./cycle/cycle.sh revert-be "SparkMapFunctionsTest.mapFromArrays*" P10
./cycle/cycle.sh revert-be "SparkComplexToStringTest.*" P12
# 锚点变动的旧项各撤一次,确认仍能变红
./cycle/cycle.sh revert-be "SparkMapFunctionsTest.negativeZero*" N8
./cycle/cycle.sh revert-be "SparkMapFunctionsTest.*" L4
# 期望:每轮 RED / REVERT OK 或 REVERT-BE OK;贴出每轮失败用例名,与 6.4 的表对照
# STOP:NOT RED;REVERTED 残留
```

全量链(本机副本已往返验证,含 -p.py):

```bash
./cycle/cycle.sh revert "SparkB16LeftoversTest,SparkP0FunctionsTest"
# 期望:两个 RED、REVERT OK
# STOP:toggle off/on 失败(锚点在 hpdev 树上与本机不同,立刻报告)
```

### 10.5 wide

```bash
./cycle/cycle.sh fe-ut "**/connector/parser/spark/**/*Test,**/sql/analyzer/**/*Test,**/sql/plan/*Test,**/sql/optimizer/**/*Test" p1-wide
# 期望:与上一批 wide(n1fix2)比新增失败为 0;计划文本里出现 spark_multiply / negative / spark_map_from_arrays
#   的失败单独标出(第 7 节第 10 条)
# STOP:新增失败
```

### 10.6 checkstyle

```bash
./cycle/cycle.sh checkstyle
# 期望:rc=0,0 violations
```

### 10.7 构建 p1fix

```bash
./cycle/cycle.sh build p1fix
# 期望:三个 sha 前缀;fe-core 与 starrocks_be 都变了
```

### 10.8 deploy

```bash
./cycle/cycle.sh deploy p1fix
./cycle/cycle.sh status
# 期望:集群 sha 与 stage/p1fix 一致;FE、BE 进程启动时间晚于制品
```

### 10.9 test/sql

```bash
./cycle/cycle.sh sql-record sql/test_spark_b16_leftovers
./cycle/cycle.sh sql sql/test_spark_b16_leftovers
./cycle/cycle.sh sql sql/test_spark_b15_leftovers
./cycle/cycle.sh sql sql/test_spark_b14_p1_functions
./cycle/cycle.sh sql sql/test_spark_b13_p0_functions
./cycle/cycle.sh sql sql/test_spark_b9_agg_pushdown
./cycle/cycle.sh sql sql/test_spark_b9_rounding
# test_spark_b16_leftovers 没有 R:先 sql-record 生成,再 sql 跑一遍确认 Ran 1,OK。贴出 R,对照 T 注释里的 Spark 值
#   逐条标出不一致;不要改 T、不要手改 R。
# b15:v15s 的 typeof/to_json 与 v15m35 现在由通用打印器负责,期望不变;b15 注释里"-0.0D 在视图里回读成 DECIMAL"
#   这一已知差异本批已修,若 R 因此变化,贴出
# 其余期望 Ran 1,OK
# STOP:BE 进程退出;除 b15 上述两处外有失败
```

### 10.10 harness

用往批相同的 harness 入口,对集群跑 `b16_leftovers` 组 3.5 与 4.2 各一次(`--only b16_leftovers
--spark-version 3.5`、`--spark-version 4.2`),再跑回归组 `b15_leftovers`、`p1_functions`、`p0_functions`、`complex`、
`json`、`cast`、`math`。期望:b16_leftovers 的差异只剩第 7 节 1(a)(b)、3、4 条(`b16_mget_subquery`、
`b16_mget_nan_col` 若 NaN 不等、数组 DECIMAL 类型、INTERVAL)
与 harness 对 map 键的显示差异,逐条贴出;回归组与上一批基线相比,新增差异为 0,或只出现在浮点负零(现在与 Spark
一致,应是"变好")、`map(...)` 重复键(现在报错)、复杂类型 CAST。不要用 `--update-allowlist`,不要改 allowlist。

### 10.11 停在拆分提交之前

写 `progress-b16.md`,等需求负责人审查、补 allowlist、放行。拆分提交建议:

1. `[BugFix] Keep the sign of a zero DOUBLE product, check the keys of map() and map_from_arrays, and cast complex values to Spark strings in the backend (BE)`:
   `be/src/exprs/spark_math_functions.{cpp,h}`、`spark_map_functions.{cpp,h}`、`spark_json_functions.{cpp,h}`、
   三个 `be/test/exprs/*_test.cpp`、`gensrc/script/spark_functions.py`。
2. `[BugFix] Align floating point negative zero, view literal types, map() and complex casts with Spark (FE)`:
   fe/fe-core 的 15 个文件(含 `ViewAnalyzer`、`PolymorphicFunctionAnalyzer`、`FunctionSet` 三个原生文件)、
   `test/sql/test_spark_b16_leftovers/{T,R}`、`tools/spark-compat/golden/function_status.csv`、
   `tools/spark-compat/diff/probes/b16_leftovers.sql`(allowlist 若由需求负责人改,也放这里)。
3. `[Doc] Document the batch 16 alignment of the Spark dialect`:只含 `docs/en/sql-reference/Spark_sql_dialect.md`。
4. 审计材料:`toggle-fixes-p.py`、`toggle-fixes-n.py`、`cycle.sh`、`research/evidence-b16/*`、本报告。

## 11. 第二轮(性能超阈值,退回只修一元负号;构建名 b16fix2)

### 11.1 改了什么

依据 4.1 的实测(b16fix 0.993 秒、n1fix2 0.880 秒,慢 12.8% > 10%)与人定的方案:

- FE:`SparkFunctionRewriter` 删掉浮点乘法分支与 `isFloatingMultiply`、`rewriteFloatingMultiply`;一元负号分支保留,
  注释改为直接说明 MulOp 的根因与本轮取舍。`SparkConstantFunctions.java` 恢复为 HEAD(`sparkMultiplyDouble` 删除,
  原因见 4.1:第二轮不再生成 `spark_multiply(DOUBLE)`,留下是死代码;两个常量的 `*` 由原生 `multiplyDouble` 按 IEEE 折叠)。
- BE:`spark_math_functions.{cpp,h}` 恢复为 HEAD;`spark_ansi_functions_test.cpp` 恢复为 HEAD(删
  `doubleMultiplyKeepsTheSignOfZero`);`gensrc/script/spark_functions.py` 删 400178,留一行注释说明编号不复用。
- FE test:`testFloatingProductAndNegationKeepTheSignOfZero` 改为 `testFloatingNegationKeepsTheSignAndProductsStayNative`
  (负号仍走 negative;九个乘积都不含 spark_multiply、仍有原生 MULTIPLY,计划里有 `negative(` 没有 `spark_multiply(`);
  `testConstantFloatingProductFoldsWithTheSign` 改为守卫原生 `ScalarOperatorFunctions.multiplyDouble`;
  `testBatchFunctionsInAView` 第 0 列改为断言没有 spark_multiply。类里仍 13 例。
- toggle:`toggle-fixes-p.py` 删 P1、P3、P13(编号不复用),P2 的锚点不变;本机副本上全量链 off→on 往返一致,
  P2、P4–P12、P14 逐项往返一致。
- `cycle.sh`:新增 `SYNC_RESTORED`。上面四个恢复成 HEAD 的文件与 `SYNC_BASE` 相同,`git diff` 不再列出,`sync` 原本会
  漏传,hpdev 上会留着第一轮的版本;现在 `sync` 总把它们一起传、一起核对 sha256(本机核对过 `changed_list` 含这四个,共 69 个)。
- T:乘法用例(b16_nz_mul、b16_nz_mul_pos、b16_nz_float 的乘积、派生的逐行乘积、v16f 的 `f * -1` 列,3.5 与 4.2 两段)
  注释改为"Spark -0.0;known difference: SR 0.0";`-f`、`negative(f)`、除法(b16_nz_div,b16fix 的 R 与 Spark 一致)不变,
  仍期望 -0.0。另按 b16fix 的 R 改两处注释:`... is null` 期望 `a 0`(MySQL 协议把 BOOLEAN 打成 0/1);默认方言读 v16 的
  `cast(a as string), cast(c as string)` 写成实测的 `100000000000000000000` 和 `0`。
- 文档:`*` 那条改为只写一元负号;Accepted semantic differences 新增"DOUBLE/FLOAT 乘积的负零"(原生乘法遇 0 直接返回
  +0.0,乘积以及由乘积算出的除法得 0.0;一元负号、列的除法、两个常量相乘保留符号)。

### 11.2 实施者清单(构建名 b16fix2)

命令同第 10 节,只换 tag 与构建名;任何一步不符,贴原文写 STOP。不用再测性能。

```bash
cd $PLAN
./cycle/cycle.sh sync && ./cycle/cycle.sh sync --check
# 期望:SYNC OK,files 69。相对上一次 sync 变化的文件:SparkFunctionRewriter.java、SparkB16LeftoversTest.java、
#   SparkConstantFunctions.java、spark_math_functions.{cpp,h}、spark_ansi_functions_test.cpp(后四个恢复为 HEAD,
#   由 SYNC_RESTORED 带过去)、gensrc/script/spark_functions.py、toggle-fixes-p.py
# 核对:hpdev 上 grep -c "SparkIeeeMultiplyImpl" be/src/exprs/spark_math_functions.cpp 应为 0(sync --check 已比 sha256,
#   这一条只为在 progress 里留证据)

./cycle/cycle.sh be-ut "SparkAnsiArithmeticTest.*:SparkMapFunctionsTest.*:SparkComplexToStringTest.*:SparkJsonFunctionsTest.*" b16-2-be-green
# 期望:0 FAILED;SparkAnsiArithmeticTest 里没有 doubleMultiplyKeepsTheSignOfZero
# STOP:编译失败(贴前 30 行);任何 FAILED

./cycle/cycle.sh fe-ut "<10.3 的 17 个类>" b16-2-green
# 期望:0 failures、0 errors;SparkB16LeftoversTest 13 例(含 testFloatingNegationKeepsTheSignAndProductsStayNative)

./cycle/cycle.sh revert "SparkB16LeftoversTest" P2
./cycle/cycle.sh revert "SparkB16LeftoversTest,SparkP0FunctionsTest"     # 全量链(P1、P3、P13 已退役)
# 期望:RED / REVERT OK;P2 红的是 testFloatingNegationKeepsTheSignAndProductsStayNative、testBatchFunctionsInAView
#   (P4–P12、P14 代码没变,上一轮已逐项证明,不必重跑)

./cycle/cycle.sh fe-ut "**/connector/parser/spark/**/*Test,**/sql/analyzer/**/*Test,**/sql/plan/*Test,**/sql/optimizer/**/*Test" b16-2-wide
# 期望:与 p1-wide 相比新增失败为 0
./cycle/cycle.sh checkstyle
# 期望:rc=0,0 violations
./cycle/cycle.sh build b16fix2
# 期望:fe-core 与 starrocks_be 都变了(BE 删了 spark_multiply(DOUBLE))
./cycle/cycle.sh deploy b16fix2 && ./cycle/cycle.sh status
# 期望:集群 sha 与 stage/b16fix2 一致;FE、BE 进程启动时间晚于制品

# test/sql:先删掉上一轮生成的 R(sql-record 不覆盖已有的 R),再录、再跑
rm test/sql/test_spark_b16_leftovers/R/test_spark_b16_leftovers      # 在工作树根目录执行
./cycle/cycle.sh sql-record sql/test_spark_b16_leftovers
./cycle/cycle.sh sql sql/test_spark_b16_leftovers
./cycle/cycle.sh sql sql/test_spark_b15_leftovers
./cycle/cycle.sh sql sql/test_spark_b14_p1_functions
./cycle/cycle.sh sql sql/test_spark_b13_p0_functions
./cycle/cycle.sh sql sql/test_spark_b9_agg_pushdown
./cycle/cycle.sh sql sql/test_spark_b9_rounding
# 期望:都 Ran 1,OK。新 R 对照 T 注释:标了 "known difference: SR ..." 的乘法用例是 SR 的 0.0;-f、negative(f)、
#   b16_nz_div、b16_nz_const 仍是 -0.0;其余与上一轮 R 相同(上一轮的 4 处不一致里,第 2、3 条已改注释,第 1、4 条是
#   7.1 的已知差异)。逐条贴出与注释不符的语句
```

harness:按 10.10 对集群跑 `b16_leftovers` 3.5 与 4.2、`b15_leftovers`。期望 b16_leftovers 比上一轮多出的差异只有
乘积的负零(`b16_nz_mul`、`b16_nz_mul_pos`、`b16_nz_float` 的乘积列),其余同上一轮(`b16_cs_interval`、`b16_mget_nan_col`、
`b16_mget_subquery`);b15_leftovers 里上一轮变"stale"的浮点负零条目若重新出现差异,逐条贴出。不要用
`--update-allowlist`,不要改 allowlist。之后停在 10.11 拆分提交前。

拆分提交建议同 10.11,改两处:第 1 个(BE)提交不再含 `spark_math_functions.{cpp,h}` 与 `spark_ansi_functions_test.cpp`
(与 HEAD 相同),标题改为 `[BugFix] Check the keys of map() and map_from_arrays and cast complex values to Spark strings in
the backend (BE)`;第 2 个(FE)提交标题改为 `[BugFix] Align the floating point unary minus, view literal types, map() and
complex casts with Spark (FE)`,文件数 14(`SparkConstantFunctions.java` 与 HEAD 相同,不再在内)。
