# SR Spark 方言 ANSI 对齐(二期)详细设计底稿(2026-11-12)

- 来源:Q1712 定"第一期关 ANSI,ANSI 二期单独立项"。范围只含 SR 本身。拷问状态见 `../grill-state.md`(Q1722 起)。
- 证据:【实测】用例 `ansi-probe/an.sql`(74 条)、`sc.sql`(8 条短路);输出 `out-an352t.txt`(3.5.2 ansi=true)、`out-an42f/42t.txt`(4.2 关/开)、`out-an-sr-{false,true}.txt`;对照表 `cmp-an.txt`。【源码】Spark v4.2.0(`git show`,只读)。【SR】port41 工作树 37dc17ce0cf;测试实例 127.0.0.1:9030(构建与分支尖端是否一致未核对)。

## 1. 结论

1. **ANSI 语义与版本基本无关**:74 条里 3.5.2 开 ANSI 与 4.2 开 ANSI 只有 6 条不同,且都是"同样报错、错误类名不同"(3.5 有的直接抛 Java 异常)。二期做一套 ANSI,3.5 和 4.2 共用。
2. **分三块,缺一块就会有静默差异**:
   - B-1 类型推导换成 `AnsiTypeCoercion`。不换的话不只是"该报错不报错",结果值也会变:`'1'+1` 关 ANSI 为 DOUBLE 2.0,开 ANSI 为 BIGINT 2;`nvl('1',1)` 关为 STRING `'1'`,开为 BIGINT 1;`array(1,'a')` 开 ANSI 为 `array<bigint>`(并报错)。
   - B-2 运行期报错:约 30 个表达式在 ANSI 下由 NULL/回绕改为报错(§3)。
   - B-3 条件求值惰性:Spark 对 AND/OR/CASE/IF/COALESCE/NVL 按行短路,ANSI 报错只在真正求值的行上发生。SR 现在全部整块求值,8 条短路用例里 7 条 SR 报错、Spark 正常(§4)。
3. **SR 现状**:ANSI 只覆盖字符串→整数 CAST(`spark_string_to_*_ansi`)和 sql_mode 两个位(DECIMAL 溢出、除零);类型推导无 ANSI 钩子;整数算术溢出在 BE 不检查;数组/map 下标在 FE 一律以"不检查"构造。

## 2. 现状事实(SR)

| # | 事实 | 证据 |
|---|---|---|
| G1 | `spark_ansi_enabled` 只有 3 个读取点:解析期常量 CAST 折叠、分析期 CAST 源改写为 `_ansi` 函数;BE/thrift 不读 | `SparkAstBuilder.java:63`、`SparkExprBuilder.java:705`、`SparkFunctionRewriter.java:229` |
| G2 | `SET spark.sql.ansi.enabled=true` 额外置 sql_mode 的 `ERROR_IF_OVERFLOW`、`ERROR_FOR_DIVISION_BY_ZERO`;`SET spark_ansi_enabled=true` 不置。【实测】后者下 `1/0` 为 NULL,前者报 `Division by zero` | `SparkConfMapper.java:137,212-222` |
| G3 | `ERROR_IF_OVERFLOW` 只管 DECIMAL 算术与含 DECIMAL 的 CAST;INT/BIGINT `+ - *`、整数 `sum` 不检查,静默回绕 | `arithmetic_operation.h:131,141`、`agg/sum.h` |
| G4 | 除零位管 `/`、`div`、`%`;`mod()`(含 Spark `try_mod`)不管 | `arithmetic_expr.cpp:304,331`、`math_functions.h:486-505` |
| G5 | 【实测】ANSI 下 `try_divide(1,0)` 报错(Spark NULL):`try_divide` 直接映射成 `/` | `SparkMathAggFunctions.java:118` |
| G6 | 类型推导走 SR 公共 `TypeManager`,无方言/ANSI 分支;Spark 专用规则只散在个别函数改写里 | `TypeManager.java:270,333,336,356`、`ExpressionAnalyzer.java:836,857,1656` |
| G7 | 数组下标、map 取值 BE 有越界/缺 key 报错开关,但 FE 所有构造点都传 false | `array_element_expr.cpp:57-70`、`SparkExprBuilder.java:643` 等 6 处 |
| G8 | 搜索式 CASE 已有"按行选择求值",只对集合类型结果启用(`case_when_selective_eval_ratio`);标量 CASE、简单 CASE、IF、COALESCE、IFNULL 整块求值;`Expr::evaluate_with_filter` 是空实现;没有"表达式可能报错"的标记 | `case_expr.cpp:67,476-566,784-812`、`condition_expr.cpp:84-92,230-240,380-395`、`expr.cpp:749` |
| G9 | 报错只有整查询失败一条通道(`StatusOr` 传播);文本形如 `Spark ANSI mode: invalid value 'x' for CAST AS INT`、`Division by zero`,不是 Spark 错误类 | `spark_string_functions.cpp:106-136` |
| G10 | `try_*`:已映射 try_cast、try_element_at、try_to_timestamp、try_divide(有缺陷 G5)、try_mod、try_avg;明确拒绝 try_add/subtract/multiply/sum/to_number/make_timestamp 等 14 个 | `SparkFunctionCatalog.java:260-286` |

## 3. Spark ANSI 行为清单(源码 + 实测)

### 3.1 类型推导(`AnsiTypeCoercion` vs `TypeCoercion`,`Analyzer.scala:506`)

| 规则 | 关 ANSI | 开 ANSI | 例 |
|---|---|---|---|
| 字符串与数字的算术 | 字符串→DOUBLE | `findWiderTypeForString`:与整数→BIGINT,与小数→DECIMAL/DOUBLE | `'1'+1`:2.0 double / 2 bigint;`'1.5'+1`:2.5 / CAST_INVALID_INPUT |
| 字符串与数字比较 | 字符串转为数字一侧类型(`'1.5'`→INT 截断) | 转 BIGINT,非法报错 | `1='1.5'`:true / 报错 |
| CASE/IF/COALESCE/NVL/array/map/IN 公共类型 | 含字符串时先分区,结果 STRING | 不分区左折叠,字符串向数字靠 | `nvl('1',1)`:'1' string / 1 bigint;`map(1,'a','b',2)`:`map<string,string>` / `map<bigint,bigint>` |
| 字符串与 BOOLEAN | 不提升 | 提升为 BOOLEAN | `case … then 'x' else true end`:string / boolean(运行期报错) |
| `true = 1` | BooleanEquality 折叠 | 分析期 DATATYPE_MISMATCH | |
| 字符串字面量参数(date_add 等) | StringLiteralCoercion,用 ANSI cast 求值 | 显式 Cast→INT,非法报错 | |
| CAST 允许性 | `canCast` | `canAnsiCast`:DATE/TIMESTAMP→BOOLEAN 等不允许 | |

### 3.2 运行期报错(关 ANSI 结果 → 开 ANSI 错误类)

- 算术:整数 `+ - *`、一元负、`abs` 溢出(回绕→ARITHMETIC_OVERFLOW);DECIMAL 溢出(NULL→NUMERIC_VALUE_OUT_OF_RANGE);`/` `div`(NULL→DIVIDE_BY_ZERO);`%` `pmod`(NULL→REMAINDER_BY_ZERO);`div` 的 Long.MIN/-1;`round/bround` 负 scale 溢出;`conv` 溢出(-1→ARITHMETIC_OVERFLOW)。
- CAST:字符串→整数/浮点/DECIMAL/DATE/TIMESTAMP/BOOLEAN(NULL→CAST_INVALID_INPUT);数值→窄整数、浮点→整数(回绕/饱和→CAST_OVERFLOW);DECIMAL 精度(NULL→NUMERIC_VALUE_OUT_OF_RANGE)。
- 聚合:整数 `sum`/`avg` 中间和溢出、DECIMAL `sum` 溢出(→ARITHMETIC_OVERFLOW)。
- 集合与字符串:`arr[i]`(INVALID_ARRAY_INDEX)、`element_at(arr,i)`(INVALID_ARRAY_INDEX_IN_ELEMENT_AT)、`elt`(INVALID_ARRAY_INDEX);`size(null)` -1→NULL;map 缺 key 两模式都 NULL。
- 时间:`to_date/to_timestamp/unix_timestamp/to_unix_timestamp` 解析失败(CANNOT_PARSE_TIMESTAMP)、`make_date/make_timestamp`(DATETIME_FIELD_OUT_OF_BOUNDS)、`next_day` 非法星期、date + 含微秒 interval。
- 其他:`parse_url` 非法(INVALID_URL);`x IN ()` 左值 NULL 时 ANSI 为 FALSE(`nullInEmptyListBehavior` 跟随 ANSI)。
- 不随 ANSI:`url_decode`、`to_binary`、`reflect`、variant、`sequence` 步长 0、`element_at(arr,0)`(两模式都报错)。

### 3.3 联动配置(有效值在快照里算)

`legacySizeOfNull = conf && !ansi`;`nullInEmptyListBehavior` 未设时 `= !ansi`;`enforceReservedKeywords`、`doubleQuotedIdentifiers`、`relationPrecedence` 默认 false(`ansi && conf`,不设就无影响);`storeAssignmentPolicy` 独立于 ANSI(生产 LEGACY,F9)。

## 4. 条件求值惰性(B3 的完整形态)

【实测 `sc.sql`,4.2 ansi=true vs SR `spark.sql.ansi.enabled=true`】

| 用例 | Spark | SR |
|---|---|---|
| `where x <> 0 and 10 div x > 1` | `[5]` | `[5]`(谓词下推按序过滤,恰好正确) |
| 投影里的 `x <> 0 and 10 div x > 1` | `[F, T]` | Division by zero |
| `x = 0 or 10 div x > 1` | `[T, T]` | Division by zero |
| `case when x=0 then -1 when 10 div x > 1 …` | `[-1, 1]` | Division by zero(**WHEN 里报错**) |
| `case when s rlike … then cast(s as int) else -1` | `[12, -1]` | invalid value 'abc' |
| `if(…)` / `coalesce(…)` / `nvl(…)` 同类 | 正常 | 均报错 |

Spark 侧依据:codegen 的 And/Or/If/CaseWhen/Coalesce 均为短路;优化器在 ANSI 下把 Cast 视为有副作用,不会把它提出条件分支(`optimizer/expressions.scala:58`)。

## 5. 设计要点(Q1722–Q1729 人答"按推荐",2026-11-12 已定)

1. **一个 ANSI 实现,两个版本共用**:有效 ANSI 取自 `SparkSemantics` 快照(一期 Q1714),3.5/4.2 只在 default 值上不同。
2. **B-1 类型推导**:在 FE 分析期为 Spark 方言节点新增 `SparkTypeCoercion`(ANSI 与非 ANSI 两套公共类型函数),覆盖二元算术/比较、CASE/IF/COALESCE/NVL/IN/array/map、函数参数隐式转换;结果固化成显式 CAST 写进改写后的 SQL,视图持久化后语义不变。非 ANSI 一套也收进来,顺带消除一期里 `1='1.5'`、`1 in ('x')` 一类静默差异。
3. **B-2 运行期报错**:BE 新增按 Spark 规则报错的变体函数(`spark_add_ansi` 等或给现有 `spark_*` 加 eval_mode 常量参数),FE 按快照选择;不再依赖 sql_mode 位(G2 的两条 SET 路径不一致一并消除)。错误文本统一成 `[ERROR_CLASS] …`。
4. **B-3 惰性求值**:BE 给表达式加"可能报错"分类(ANSI 变体函数、`raise_error`、`assert_true`、受控除零等);AND/OR/CASE(含 WHEN 条件与简单 CASE)/IF/COALESCE/IFNULL/NVL 在子树可能报错时,只对需要的行求值(复用 `_evaluate_on_owned_rows` 的子 chunk 机制),否则保持整块求值。FE 优化器:Spark 方言 ANSI 下,可能报错的表达式不做跨条件分支的提取与公共子表达式外提。
5. **try_* 补齐**:try_add/subtract/multiply/sum 等 = 对应 ANSI 变体加"出错返回 NULL"模式;`try_divide` 修为不受 ANSI 影响(G5,建议进 r2 先修)。
6. **差分测试**:harness 增加 `ansi=true` 维度,对照 3.5.2 与 4.2 两套。

## 6. 风险

- B-3 改向量化执行核心,性能需基准(只在含可能报错子树时启用)。
- B-1 改公共类型推导面广,需要 harness 覆盖全部类型组合;实测 SR 的 `typeof` 在 Spark 方言不支持,类型对照要先补 `typeof` 或用 `DESCRIBE`。
- Spark 本身不保证优化器不提前求值(Spark 文档对 ANSI 报错时机无承诺);SR 只承诺条件表达式的短路,不承诺跨算子的求值顺序。
