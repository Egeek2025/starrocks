# 规格:Spark 方言 ANSI 对齐(二期)

- 日期:2026-11-12;状态:**已确认**(2026-11-12 人说"开始二期";Q1722–Q1729 按推荐,见 `grill-state.md`)。分 5 批交接,见 `drafts-p2/README.md`;T1 挪到与 T3 同批。
- 依据:`research/spark-ansi-phase2-design.md`(SR 现状 G1–G10、Spark ANSI 行为清单、惰性求值实测),实测原文 `research/ansi-probe/`(`an.sql` 74 条、`sc.sql` 8 条、`cmp-an.txt` 对照表)。
- 格式:前六节按 to-spec 模板;第 7 节为施工步骤,行号以 37dc17ce0cf 为准。

## 1. Problem Statement

Spark 4.2 默认开 ANSI,用户也可能在 3.5 上 `SET spark.sql.ansi.enabled=true`。SR Spark 方言现在对 ANSI 几乎没有支持:

- 结果类型与值不同:`'1'+1` 在 ANSI 下是 BIGINT 2,SR 是 DOUBLE;`nvl('1',1)` 在 ANSI 下是 BIGINT,SR 是字符串;`array(1,'a')` 在 ANSI 下推导为 `array<bigint>` 并报错。
- 该报错不报错:整数溢出、窄类型 CAST 溢出、字符串转浮点/日期/布尔非法、数组越界、时间解析失败等,在 Spark ANSI 下报错,SR 返回 NULL 或回绕。
- 不该报错时报错:Spark 对 AND/OR/CASE/IF/COALESCE/NVL 按行短路,`case when s rlike '^[0-9]+$' then cast(s as int) else -1 end` 这类防御写法在 Spark 正常,SR 整块求值后报错(实测 8 条短路用例 7 条 SR 报错)。
- 同一个开关两种写法效果不同:`SET spark.sql.ansi.enabled=true` 会改 sql_mode 的除零/溢出位,`SET spark_ansi_enabled=true` 不会;`try_divide(1,0)` 在前者下报错。

## 2. Solution

- 一套 ANSI 实现,3.5 与 4.2 共用(实测两版 ANSI 行为一致,只是错误类名有差别,统一用 4.2 的);是否 ANSI 取自一期的 `SparkSemantics` 快照。
- 三块一起交付:
  - B-1 类型推导:Spark 方言节点按 Spark 的 `TypeCoercion`(关 ANSI)或 `AnsiTypeCoercion`(开 ANSI)求公共类型,插入**会被写进视图 SQL 的显式转换**。
  - B-2 运行期报错:ANSI 下由分析期改写选用 BE 的报错变体(常量参数 `eval_mode`),不再依赖 sql_mode 位;错误文本统一 `[ERROR_CLASS] 简短说明`。
  - B-3 惰性求值:BE 的 AND/OR/CASE/IF/COALESCE/IFNULL 在惰性分支子树"可能报错"时只对需要的行求值;FE 优化器不把可能报错的表达式移出条件分支。
- `try_*` 系列 = 报错变体的 `eval_mode=TRY`(出错返回 NULL)。

## 3. User Stories

1. 作为 Spark 4.2 默认配置的用户,我想 `'1'+1`、`nvl('1',1)`、`coalesce('1',2)`、`if(c,'1',2)`、`case … then '1' else 2 end` 的结果类型与值和 Spark ANSI 一致,以便下游 schema 不变。
2. 作为 ANSI 用户,我想 `'a'+1`、`1='abc'`、`nvl('a',1)`、`array(1,'a')` 报 `[CAST_INVALID_INPUT]`,以便尽早发现脏数据。
3. 作为 ANSI 用户,我想 `true = 1` 在分析期报类型不匹配。
4. 作为 ANSI 用户,我想整数 `+ - *`、一元负、`abs` 溢出报 `[ARITHMETIC_OVERFLOW]`。
5. 作为 ANSI 用户,我想 `/`、`div` 除零报 `[DIVIDE_BY_ZERO]`,`%`、`pmod` 除零报 `[REMAINDER_BY_ZERO]`。
6. 作为 ANSI 用户,我想 DECIMAL 运算与 CAST 超出精度报 `[NUMERIC_VALUE_OUT_OF_RANGE]`。
7. 作为 ANSI 用户,我想字符串转整数/浮点/DECIMAL/日期/时间戳/布尔非法时报 `[CAST_INVALID_INPUT]`,数值转窄类型溢出报 `[CAST_OVERFLOW]`。
8. 作为 ANSI 用户,我想整数与 DECIMAL 的 `sum`/`avg` 溢出报 `[ARITHMETIC_OVERFLOW]`。
9. 作为 ANSI 用户,我想 `arr[5]`、`element_at(arr,5)`、`elt(5,…)` 越界报对应的 `INVALID_ARRAY_INDEX*`,map 缺 key 仍为 NULL。
10. 作为 ANSI 用户,我想 `size(null)` 为 NULL。
11. 作为 ANSI 用户,我想 `to_date/to_timestamp/unix_timestamp/to_unix_timestamp` 解析失败报 `[CANNOT_PARSE_TIMESTAMP]`,`make_date` 字段越界报 `[DATETIME_FIELD_OUT_OF_BOUNDS]`。
12. 作为 ANSI 用户,我想 `parse_url` 非法 URL 报 `[INVALID_URL]`,`conv`、`round` 负 scale 溢出报 `[ARITHMETIC_OVERFLOW]`。
13. 作为 ANSI 用户,我想 `x IN ()` 在 x 为 NULL 时得 FALSE。
14. 作为 ANSI 用户,我想 `case when s rlike '^[0-9]+$' then cast(s as int) else -1 end`、`if(…)`、`coalesce(…)`、`nvl(…)` 在非法行上不报错,与 Spark 相同。
15. 作为 ANSI 用户,我想投影里的 `x <> 0 and 10 div x > 1`、`x = 0 or 10 div x > 1` 不报错。
16. 作为 ANSI 用户,我想 CASE 中后面的 WHEN 条件只在前面没命中的行上求值。
17. 作为用户,我想 `try_add/try_subtract/try_multiply/try_divide/try_mod/try_sum/try_avg/try_element_at/try_to_number/try_parse_url/try_make_timestamp/try_to_date/try_to_timestamp` 在任何 ANSI 设置下出错都返回 NULL。
18. 作为用户,我想 `SET spark.sql.ansi.enabled=true` 与 `SET spark_ansi_enabled=true` 效果完全相同。
19. 作为关 ANSI 的用户,我想字符串与数字比较等非 ANSI 规则也与 Spark 一致(如 `1 = '1.5'` 为 true、`1 in ('x')` 为 false),以便一期遗留的静默差异消失。
20. 作为视图作者,我想 ANSI 会话建的视图在关 ANSI 的会话查询时仍按 ANSI 语义执行,反之亦然。
21. 作为用户,我想错误信息以 `[ERROR_CLASS]` 开头,以便与 Spark 的报错对得上、写得了监控规则。
22. 作为运维,我想不含可能报错表达式的查询性能不变。
23. 作为维护者,我想 harness 能按 `ansi=true/false` 两个维度对照,并比对错误类名。
24. 作为维护者,我想 Spark 方言支持 `typeof`,以便差分测试比对结果类型。
25. 作为默认方言用户,我想以上改动对 `sql_dialect='StarRocks'` 零影响。

## 4. Implementation Decisions

- **ANSI 来源**(Q1722、Q1728):只看 `SparkSemantics.ansi()`;`SET spark.sql.ansi.enabled` 不再改 sql_mode 位(一期保留的 `applyAnsiSqlMode` 删除);Spark 方言的除零、溢出报错全部由改写选出的 BE 函数实现。
- **节点上的快照**:一期把快照挂在 `FunctionCallExpr` 上;二期扩到 Spark 构造的所有表达式节点(放在表达式基类,可空),类型推导与 ANSI 改写都从节点取。
- **B-1 类型推导**(Q1724):新增 FE 组件 `SparkTypeCoercion`,两套公共类型函数(`findWiderTypeForTwo`、`findWiderCommonType`、`findCommonTypeForBinaryComparison`、`implicitCast`),规则逐条照 Spark v4.2.0 的 `TypeCoercion.scala` 与 `AnsiTypeCoercion.scala`/`AnsiStringPromotionTypeCoercion.scala`。覆盖:二元算术、比较、`IN`、CASE/IF/COALESCE/NVL/NVL2/NULLIF、`array`/`map`/`struct` 构造、`greatest`/`least`、`concat`、日期加减的字符串参数、BOOLEAN 等值。函数参数的隐式转换不整体替换,按 harness 发现逐个处理。
- **转换必须显式**:SR 生成视图 SQL 时会省略分析器插入的隐式 CAST,因此 `SparkTypeCoercion` 插入的转换必须是"会被打印"的形式:字符串源转数字/日期/布尔用 Spark 转换函数(关 ANSI 用宽松版,开 ANSI 用报错版),其余用非隐式 CAST。
- **B-2 报错变体**(Q1727、Q1728):新 BE 函数统一带最后一个常量参数 `eval_mode`(0=LEGACY,1=ANSI,2=TRY,与 Spark `EvalMode` 对应);已存在的 `spark_string_to_*_ansi` 保留。错误文本 `[<ERROR_CLASS>] <简短说明>`,由 BE 一个公共辅助函数生成,不逐字复刻 Spark 提示语与 SQLSTATE。
- **B-3 惰性求值**(Q1725、Q1726):BE 表达式新增"可能报错"属性(按函数名单 + 子树递归,准备期计算一次);AND/OR/搜索式与简单 CASE(含后续 WHEN)/IF/COALESCE/IFNULL 在惰性求值的子树可能报错时走按行求值,否则保持现有整块求值。FE:Spark 方言 ANSI 语句中,公共子表达式复用不得从条件分支的非首个子节点中提取可能报错的表达式。只承诺条件表达式短路,跨算子的求值顺序不承诺并写入文档。
- **联动**(Q1729):`sizeOfNull` 已在一期快照中随 ANSI;新增 `nullInEmptyListBehavior = !ansi`(仅 `x IN ()` 形式);`enforceReservedKeywords`、`doubleQuotedIdentifiers`、`relationPrecedence` 不做;INSERT 写入转换维持 LEGACY。
- **try_\***(Q1728):全部映射为对应变体的 `eval_mode=TRY`;`try_divide` 的现有缺陷在 r2(N-S9)先修。

## 5. Testing Decisions

- 只测外部行为:SQL 进,值/类型/错误类出;`EXPLAIN` 只用于证明转换已显式固化。
- **最高接缝:差分 harness**:增加 `--ansi true|false` 维度(与一期的 `--spark-version` 正交);报错用例比对从消息中抽出的 `[ERROR_CLASS]`;类型用 `typeof` 比对。`research/ansi-probe/an.sql`、`sc.sql` 全部转成探针。
- **FE**:`SparkTypeCoercion` 规则表测试(两套规则 × 类型组合,期望取自 Spark 实测或源码);视图双向固化测试;沿用 `SparkFunctionSemanticsTest` 风格。
- **BE**:每个报错变体函数三种 `eval_mode` 的 UT;惰性求值对 AND/OR/CASE/IF/COALESCE/IFNULL 各构造的 UT(含"未选中行含非法值"与"选中行含非法值必须报错"两类);性能基准:不含可能报错表达式的 CASE/AND 与改动前持平(同一基准跑前后各一次)。
- 测试先行,先红后绿;故障注入:把惰性求值开关强制关闭时,短路用例必须重新报错。

## 6. Out of Scope

- `enforceReservedKeywords`、`doubleQuotedIdentifiers`、`relationPrecedence`(默认关)。
- `storeAssignmentPolicy=ANSI` 下的 INSERT 写入报错(生产 LEGACY)。
- 跨算子求值顺序(如谓词下推后谓词的执行次序)的保证。
- 函数参数隐式转换的整体替换(只按 harness 发现逐个处理)。
- 错误文本逐字复刻 Spark 提示语与 SQLSTATE。
- interval 相关的 ANSI 报错(SR Spark 方言 interval 支持面另议)。

## 7. 实现细节(施工步骤)

### T0 前置(FE,1 天)

1. **Spark 方言 `typeof`**:`SparkFunctionCatalog` 里 `typeof` 现为"no StarRocks equivalent yet";改为分析期常量折叠:取实参分析后的 SR 类型,映射成 Spark `simpleString`(INT→`int`、BIGINT→`bigint`、DOUBLE→`double`、VARCHAR/STRING→`string`、DECIMAL(p,s)→`decimal(p,s)`、DATE→`date`、DATETIME→`timestamp`、BOOLEAN→`boolean`、ARRAY→`array<…>`、MAP→`map<…,…>`、STRUCT→`struct<a:…>`)。实参不求值。测试:`research/ansi-probe/an.sql` 中所有 `typeof` 在关 ANSI 下与 `cmp-an.txt` 的 42f 列一致(这一步本身就会暴露现有类型差异,登记,不在这里修)。
2. **harness `--ansi`**:`run.py` 加 `--ansi true|false`,Spark 侧设 `spark.sql.ansi.enabled`,SR 侧 `SET spark_ansi_enabled=<v>`;错误比对:两侧消息都用正则 `\[([A-Z_]+(\.[A-Z_]+)*)\]` 抽错误类,Spark 侧取第一段大类(如 `NUMERIC_VALUE_OUT_OF_RANGE.WITH_SUGGESTION` 比 `NUMERIC_VALUE_OUT_OF_RANGE`);allowlist 加 `ansi` 列。

### T1 开关统一(FE,0.5 天)

- `qe/SparkConfMapper.java` 约 212–222 行 `applyAnsiSqlMode` 及其在 `SparkSetStmt.java` 约 119 行的调用删除;`spark.sql.ansi.enabled` 只写 `spark_ansi_enabled`。
- 测试:两种 SET 写法下,`select 1/0` 在 ANSI 开时都报 `[DIVIDE_BY_ZERO]`(依赖 T3 的除法变体,先红)。

### T2 B-1 类型推导(FE,5–7 天)

1. **快照上节点**:`fe/fe-parser/src/main/java/com/starrocks/sql/ast/expression/Expr.java` 加可空字段 `SparkSemantics sparkSemantics`(若 fe-parser 不能依赖 fe-core 的 `SparkSemantics`,把 `SparkSemantics` 移到 fe-parser 或定义接口放 fe-parser);一期 `FunctionCallExpr` 上的字段并入这里。`SparkExprBuilder` 在统一出口(每个 `visit*` 返回前,或 `SparkAstBuilder.visit` 包装)给新建的表达式节点设快照;`clone`/拷贝构造带上。
2. **`SparkTypeCoercion`**(新建,`connector/parser/spark/SparkTypeCoercion.java`):
   ```
   Optional<Type> wider(Type a, Type b, SparkSemantics s)          // findWiderTypeForTwo
   Optional<Type> widerCommon(List<Type> ts, SparkSemantics s)     // findWiderCommonType(非 ANSI 先按是否含字符串分区再折叠;ANSI 直接左折叠)
   Optional<Type> comparison(Type a, Type b, SparkSemantics s)     // findCommonTypeForBinaryComparison / ANSI 的 BinaryOperator 分支
   Optional<Type> arithmetic(Type a, Type b, SparkSemantics s)     // 字符串与数字:非 ANSI → DOUBLE;ANSI → 与整数 BIGINT、与小数按 DECIMAL/DOUBLE
   Expr castTo(Expr e, Type t, SparkSemantics s)                   // 生成可打印的转换,见下
   ```
   规则来源逐条标注 Spark 源码行(`git show v4.2.0:sql/catalyst/src/main/scala/org/apache/spark/sql/catalyst/analysis/TypeCoercion.scala` 第 49–285 行、`AnsiTypeCoercion.scala` 第 77–245 行、`AnsiStringPromotionTypeCoercion.scala` 第 57–106 行、`TypeCoercionHelper.scala` 第 299–536、684–727 行)。
3. **`castTo` 的形状**:源为字符串、目标为整数 → `spark_string_to_{int,bigint,smallint,tinyint}`(ANSI 用 `_ansi`);目标为 DOUBLE/FLOAT/DECIMAL/DATE/TIMESTAMP/BOOLEAN → T3 新增的 `spark_string_to_<t>(s, eval_mode)`;其余 → `new CastExpr(t, e)` 且 `setImplicit(false)`(确保 `AST2StringVisitor.visitCastExpr` 约 1310 行会打印)。目标与源相同则原样返回。
4. **接入 `ExpressionAnalyzer`**(`sql/analyzer/ExpressionAnalyzer.java`):以下 visit 方法开头加"节点有快照 → 走 Spark 分支":`visitBinaryPredicate`(约 836 行,比较)、`visitArithmeticExpr`(约 857 行)、`visitCaseWhenExpr`(约 1656 行)、`visitInPredicate`、`visitCompoundPredicate`(操作数转 BOOLEAN)、函数 `coalesce/nvl/ifnull/nvl2/if/nullif/greatest/least/array/map/named_struct/concat`(在 `SparkFunctionRewriter` 现有入口约 1194 行之前统一处理参数)。Spark 分支:算出目标类型 → 对每个子节点 `castTo` → `setChild` → 再交给原有逻辑(此时类型已一致,原有逻辑不再插隐式转换)。找不到公共类型时抛与 Spark 同类的错误:`[DATATYPE_MISMATCH.DATA_DIFF_TYPES]` / `[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]`。
5. **BOOLEAN 等值**:非 ANSI 下 `true = 1` 按 Spark `BooleanEqualityTypeCoercion` 改写(数值 1/0 折叠为布尔比较);ANSI 下报 `[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]`。
6. **测试(先红)**:`SparkTypeCoercionTest`:用 `cmp-an.txt` 中所有 `typeof` 用例作期望(42f 与 42t 两列),再补 Spark 源码 1.2–1.6 节的每条例子;视图测试:ANSI 会话建 `create view v as select nvl('1',1) c`,关 ANSI 会话查 `typeof(c)` 仍为 `bigint`,`SHOW CREATE VIEW` 含显式转换。

### T3 B-2 报错变体(BE+FE,5–7 天,可与 T2 并行,FE 改写文件与 T2 不同则可同时进行)

1. **公共辅助**:`be/src/exprs/spark_errors.h`(新建):`Status spark_error(std::string_view error_class, std::string_view msg)` 返回 `Status::InvalidArgument("[" + class + "] " + msg)`;报错前不调用 `FunctionContext::set_error`(它会加 `UDF ERROR:` 前缀,先在 e2e 上确认客户端最终看到的文本后再定是否需要)。`enum class SparkEvalMode : int8_t { LEGACY=0, ANSI=1, TRY=2 }`,从常量参数读取(`context->get_constant_column`,在 `prepare` 中读一次)。
2. **函数清单**(`gensrc/script/functions.py` 注册,fn_id 接一期之后顺排;实现文件按类放 `spark_math_functions`、`spark_string_functions`、`spark_date_functions`、`agg/spark_sum.h` 等):
   | 新函数 | 签名(最后一个都是 `eval_mode`) | ANSI 错误类 | TRY |
   |---|---|---|---|
   | `spark_add/spark_subtract/spark_multiply` | INT/BIGINT/SMALLINT/TINYINT × 同类型 | ARITHMETIC_OVERFLOW(`__builtin_*_overflow`) | NULL |
   | `spark_negate`、`spark_abs` | 整数 | ARITHMETIC_OVERFLOW | NULL |
   | `spark_divide`(DOUBLE/DECIMAL)、`spark_int_divide`(BIGINT) | | DIVIDE_BY_ZERO;`div` 的 MIN/-1 → ARITHMETIC_OVERFLOW | NULL |
   | `spark_remainder`、`spark_pmod` | | REMAINDER_BY_ZERO | NULL |
   | `spark_decimal_arith_check` | DECIMAL 结果的精度检查包装 | NUMERIC_VALUE_OUT_OF_RANGE | NULL |
   | `spark_string_to_double/float/decimal/date/timestamp/boolean` | VARCHAR → 目标 | CAST_INVALID_INPUT(DECIMAL 超界 NUMERIC_VALUE_OUT_OF_RANGE) | NULL |
   | `spark_cast_integral` | 数值 → 窄整数 | CAST_OVERFLOW;LEGACY 下按 Spark 回绕/饱和(浮点 → 整数饱和,整数 → 窄整数回绕) | NULL |
   | `spark_sum`、`spark_avg`(整数版新增,DECIMAL 版加参数) | | ARITHMETIC_OVERFLOW | NULL(try_sum/try_avg) |
   | `spark_to_date/spark_to_timestamp/spark_unix_timestamp` | 现有函数加参数 | CANNOT_PARSE_TIMESTAMP | NULL |
   | `spark_make_date` | | DATETIME_FIELD_OUT_OF_BOUNDS | NULL |
   | `spark_parse_url`、`spark_conv`、`spark_round`、`spark_elt` | | INVALID_URL / ARITHMETIC_OVERFLOW / ARITHMETIC_OVERFLOW / INVALID_ARRAY_INDEX | NULL |
   整数加减乘若性能是顾虑:LEGACY 模式仍改写回 SR 原生算术(不走函数),只有 ANSI/TRY 走新函数。
3. **数组下标**:Spark 方言构造 `CollectionElementExpr` 的 6 处(`SparkExprBuilder.java` 约 643 行、`SparkCollectionFunctions.java` 约 197、207 行、`SparkStringFunctions.java` 约 186 行等)在 ANSI 下传 `check_out_of_bounds=true`;BE `array_element_expr.cpp` 约 64–70 行的报错文本改为调用 `spark_error`(仅当表达式来自 Spark 方言:在 thrift `TExprNode` 已有字段不足时,新增可选布尔 `spark_error_text`)。map 缺 key 保持 NULL。
4. **FE 改写**:`SparkFunctionRewriter` 和 T2 的 `ExpressionAnalyzer` Spark 分支,在快照 `ansi=true` 时把 `ArithmeticExpr`、相关函数改写成上表函数并追加 `eval_mode=1`;`try_*` 注册(`SparkMathAggFunctions.java` 约 74、81、118 行,`SparkFunctionCatalog.java` 约 260–286 行的不支持表删去对应项)映射到同一函数并传 `eval_mode=2`。
5. **`x IN ()`**:Spark 方言 ANSI 下,空列表 IN 改写为 `FALSE`(左值为 NULL 也是 FALSE);非 ANSI 保持 `IF(x IS NULL, NULL, FALSE)`。
6. **测试**:每个函数 BE UT 三种模式;harness 探针覆盖用户故事 2–13、17;期望错误类取自 `out-an42t.txt`。

### T4 B-3 惰性求值(BE+FE,5–7 天,依赖 T3 的函数名单)

1. **可能报错属性**:`be/src/exprs/expr.h` 加 `bool may_raise_error() const`,在 `Expr::prepare` 末尾计算:自身是 `VectorizedFunctionCallExpr` 且函数名在 `spark_errors.h` 的名单里且 `eval_mode==ANSI`(或名单里无 eval_mode 的固定报错函数:`spark_string_to_*_ansi`、`raise_error`、`assert_true`、`spark_split_part`、`regexp_extract` 的常量校验除外),或数组下标表达式 `check_out_of_bounds=true`,或任一子节点 `may_raise_error()`。名单与 `functions.py` 的一致性由 UT 校验(枚举所有 `eval_mode` 函数)。
2. **公共按行求值**:把 `case_expr.cpp` 约 784–812 行的 `_evaluate_on_owned_rows` 提为 `be/src/exprs/selective_eval.h` 的自由函数:
   ```
   // 在 chunk 中 rows(升序行号)上求值 expr,返回长度为 rows.size() 的列
   StatusOr<ColumnPtr> evaluate_on_rows(ExprContext*, Expr*, Chunk*, const std::vector<uint32_t>& rows);
   // 把 compact 结果按 rows 散回长度为 num_rows 的结果列,未覆盖行保持 dst 原值
   void scatter_into(Column* dst, const Column& compact, const std::vector<uint32_t>& rows);
   ```
   常量列、全选、空选三种快速路径保留。
3. **逐构造改造**(只在惰性子树 `may_raise_error()` 时走新路径,否则原样):
   - `compound_predicate.cpp` AND(约 48–61 行):先求左;右只在左为 TRUE 或 NULL 的行上求;合并按三值逻辑。OR(约 128–140 行)对称:右只在左为 FALSE 或 NULL 的行上求。
   - `condition_expr.cpp` IF(约 230–240 行):THEN 只在条件为 TRUE 的行上求,ELSE 在其余行上求。IFNULL(约 84–92 行):右只在左为 NULL 的行上求。COALESCE(约 380–395 行):第 k 个子节点只在前面全为 NULL 的行上求。
   - `case_expr.cpp`:搜索式 CASE 标量路径(约 484–543 行与约 733 行组装):把现有只对集合类型开启的选择求值扩展到标量,WHEN_i 在"尚未命中"的行上求,THEN_i 在 WHEN_i 命中的行上求,ELSE 在剩余行上求;简单 CASE(`evaluate_case`,约 283–345 行)同理,WHEN 比较值在未命中行上求。
   - JIT:含 `may_raise_error()` 子树的表达式不进入 JIT 编译(在 JIT 可编译性判定处加条件;先核查 CASE/IF 的 JIT 路径)。
4. **FE 公共子表达式**:SR 投影的公共子表达式复用(`ScalarOperatorsReuse` 一类规则,`rg -n "class ScalarOperatorsReuse"` 定位)在语句为 Spark 方言且快照 ANSI 时,跳过位于 CASE/IF/COALESCE/AND/OR 非首个子节点内、且含报错变体函数的子表达式。判定"含报错变体"用 FE 侧同一份函数名单(放 `SparkFunctionCatalog` 常量,与 BE 名单由测试比对)。
5. **测试**:`research/ansi-probe/sc.sql` 8 条全部与 Spark 一致;BE UT 覆盖"未选中行非法 → 不报错""选中行非法 → 报错""全选/全不选""NULL 条件";故障注入:临时把 `may_raise_error()` 恒返回 false,短路用例必须重新报错;基准:`case when a > 0 then a + 1 else a - 1 end`、`a > 0 and b < 5` 在 1e8 行上前后对比,退化不超过 2%。

### T5 收尾(1 天)

- 视图/物化视图双向固化测试(ANSI 建、非 ANSI 查;反之)。
- `docs/en/sql-reference/Spark_sql_dialect.md`:ANSI 一节(开关、类型推导差异、报错清单与错误类、短路承诺与不承诺的范围、try_* 清单)。
- harness 全量:`--spark-version {3.5,4.2} × --ansi {false,true}` 四组;3.5 与 4.2 的 ANSI 组只允许错误类名的版本差异进 allowlist。

### 验收

- 四组 harness 全量通过(allowlist 之外无差异);`ansi-probe` 82 条全部与 Spark 一致。
- 基准不退化;故障注入证明惰性求值断言能失败。
- 每项回报贴先红、后绿输出。
