# 二期第 3+4 批独立审查(第 1 轮)

2026-11-14。只读审查:工作树 `sr-worktrees/port41`,基线 `216ff3f5205`,对象是基线之上的全部未提交改动(不含 `docs/zh`、`docs/ja`、`handbook/`、根目录 `BE`)。没有编译、没有跑单测,没有改源码;只在已部署的 SR(127.0.0.1:9030)上跑了常量查询、小表查询和 EXPLAIN。下文"实测"指部署中的制品,没有核对它是不是审计后的最新版本;F-5、F-6 等审计修复点没有据此复测。

严重度:**高** = 常见写法下静默错值、查询挂起或数量级的性能退化;**中** = 特定输入下错值或误报错、违反"原生方言零影响"、对第 5 批有直接影响;**低** = 边界值、潜在问题、可维护性。

## 1. 审查范围

**逐行读过**

- BE:`spark_string_functions.cpp/.h` 全部 diff(`parse_spark_floating`、`parse_spark_uri`、`string_to_{double,float,decimal,date,timestamp,boolean}`、`parse_url`);`spark_date_functions.cpp/.h` 全部 diff(带格式串的 `to_date`/`to_timestamp`/`unix_timestamp`、`make_date`);`spark_decimal_cast.h` 的文本解析、HALF_UP 重定标与列构造;`spark_errors.h` 全文;`expr.cpp/.h`、`function_context.cpp`、`math_functions.cpp`(`spark_pmod`)、`array_element_expr.cpp`、聚合工厂与注册的 diff;`compound_predicate.cpp` 的辅助函数;`split_part.cpp` 的 Spark 变体注释。
- FE:`SparkFunctionRewriter` 全部 diff(整数与 DECIMAL 算术、一元负号、常量折叠、CAST 改写、IN 惰性改写、`round/avg/sum/abs/unix_timestamp/conv/pmod`);`SparkTypeCoercion`、`SparkExprBuilder`、`SparkParser`、`SparkSetStmt`、`SparkConfMapper`、`SetExecutor` 的 diff;`SparkRaisingFunctions` 全文;`SparkDateTimeFunctions`、`SparkStringFunctions`、`SparkMathAggFunctions`、`SparkCollectionFunctions`、`SparkExprs` 的 diff。
- 原生类:`ExpressionAnalyzer`、`QueryAnalyzer`、`AnalyticExpr`、`FunctionAnalyzer`、`DecimalV3FunctionAnalyzer`、`FunctionCallExpr`、`FunctionSet`、`PlanFragmentBuilder`、`ScalarOperatorsReuse`、`CollectionElementOperator`、`BaseScalarOperatorShuttle`、`DecodeContext`、`SqlToScalarOperatorTranslator`、`ScalarOperatorToExpr`、`ExprToThrift`,以及 fe-parser 的 `ArithmeticExpr`、`CastExpr`、`CollectionElementExpr`、`IntLiteral` 的 diff。
- `gensrc/script/functions.py` 的 400088–400152 段、`gen_functions.py`、`Exprs.thrift` 的 diff;用脚本比对了 FE/BE 两份名单与 `functions.py`(见第 4 节)。

**没看完或没看**

- `case_expr.cpp`、`condition_expr.cpp`、`selective_eval.h`、`spark_error_suppression.h`、`spark_math_functions.cpp`、聚合头文件:上一轮审计已逐行读过,这次只核对了它们与原生路径的接口,没有重审。
- CASE/AND/OR 的 JIT IR 本身、harness 探针、allowlist、`run.py`、各测试文件的断言细节(只按关键词检索了覆盖面)。
- 性能:没有跑基准,第 2 节里的性能判断来自 EXPLAIN 和对小常量查询的计时。
- 没有用 Spark 实测。第 2 节里 Spark 的期望值,能在 `research/evidence-p2/` 找到原文的已经注明;其余来自 Spark 源码(`DecimalType.adjustPrecisionScale`、`java.net.URI`、`SparkDateTimeUtils.stringToDate`),需要在两版 Spark 上补测。

## 2. 问题表

| # | 文件:行 | 严重度 | 问题 | 建议改法 | 怎么证明 |
|---|---|---|---|---|---|
| R1 | `fe/.../spark/function/SparkFunctionRewriter.java:1184`(`decimalArithmeticResult`) | **高** | DECIMAL `+ - * /` 的结果类型只把精度截到 38、再令 `scale = min(scale, precision)`,没有实现 Spark 默认(`allowPrecisionLoss=true`)的 `DecimalType.adjustPrecisionScale`。本批又在所有模式下包了 `spark_decimal_check/div_check`,结果一超出这个过窄的类型,LEGACY 就得 NULL,ANSI 就报错。实测:`cast(10 as decimal(38,10)) / cast(3 as decimal(38,10))` 的类型是 `decimal(38,38)`,LEGACY 下为 NULL,ANSI 下报 `[NUMERIC_VALUE_OUT_OF_RANGE] ... Decimal(38, 38)`;`cast(1e20 as decimal(38,10)) * cast(1 as decimal(38,10))` 的类型是 `decimal(38,20)`,LEGACY 下为 NULL;`cast(1e20 as decimal(38,2)) + cast(1 as decimal(38,20))` 在 LEGACY 下也是 NULL。按 Spark 规则,这三条的类型都是 `decimal(38,6)`,值都正常。默认方言下前两条都返回正确值。金融场景常见的 `decimal(38,x)` 列做乘除,在默认的 LEGACY 下会静默变成 NULL。N14 只把"除法 scale 未对齐"登记成了 pre-existing,而 `+ - *` 的检查包装是本批新加的。 | 精度超过 38 时按 Spark 规则调整:`intDigits = p - s`,`minScale = min(s, 6)`,`s = max(38 - intDigits, minScale)`,`p = 38`。`+ - * /` 都用它,`%` 和 pmod 另核。改完后核对 `agg_decimal_div` 那条 allowlist 是否可以删除。 | FE 单测断言 `typeof` 依次为 `decimal(38,6)`(乘、除、加三条);BE 或 harness 加上面三条,两版 Spark、ansi 两种设置都实测。改前:LEGACY 得 NULL,ANSI 报错。 |
| R2 | `SparkTypeCoercion.java:621`(`stringCastWithMode`)、`SparkFunctionRewriter.java:490`(`rewriteSparkCast`)、`SparkDateTimeFunctions.java:207`(单参 `to_date`/`to_timestamp`) | **高** | 字符串常量到 DATE/TIMESTAMP/DOUBLE/DECIMAL/BOOLEAN 的转换(隐式比较、显式 CAST、单参 `to_date`)改成调用 `spark_string_to_*(lit, mode)` 之后,两种模式下都不再常量折叠。实测 EXPLAIN:`where dt = '2026-01-01 00:00:00'` 变成 `dt = spark_string_to_timestamp('2026-01-01 00:00:00', 0)`;`dt = to_date('2026-01-01')`、`dt >= cast('2026-01-01' as date)` 也一样;而 `date '2026-01-01'` 仍然折叠成字面量。分区裁剪、zone map、前缀索引都依赖字面量,日期分区表上最常见的过滤写法会退化成全表扫描。基线里这些位置是可以折叠的显式 `CastExpr`,所以这是本批引入的退化。ANSI 下的 `a = '1'` 还多一层 `CAST(a AS BIGINT) = spark_string_to_bigint_ansi('1')`。 | 分析期对字面量参数先试解析:解析成功就折叠成目标类型的字面量(与 `foldConstantIntegralCast` 同样做法),失败时保留调用,让 BE 在惰性路径上报错。另一种做法是加 `@ConstantFunction`,非法输入时抛异常,但要先确认 `ScalarOperatorEvaluator` 遇到异常时保留原调用,而不是折叠成 NULL。`spark_string_to_{int,bigint,...}[_ansi]` 也一并处理。 | FE 计划测试:在按日期分区的表上,两种模式的 EXPLAIN 都断言 `partitions=1/N`,谓词里出现字面量,不出现 `spark_string_to_`。改前红。 |
| R3 | `SparkFunctionRewriter.java:1574-1620`(`rewriteInPredicate`) | **高** | (a) 只要列表里有"会报错的转换"就整体改写,`int_col in ('1','2',...)` 这类全部合法的字符串常量也触发(R2 不折叠,所以每项都含 `spark_string_to_bigint_ansi`)。改写后 IN 下推、bloom filter、zone map 都失效,常量按行求值。(b) 链式 OR 每加一项就把整条链重新 `ctx.analyze` 一次,分析耗时是超线性的。实测 ANSI 下 `select 2999 in ('0',...,'2999')`:100 项 0.17s,200 项 0.77s,400 项 5.2s,3000 项超过 60s 没有返回;LEGACY 下 3000 项 1.2s。BI 工具生成的长 IN 列表在 4.2 的默认 ANSI 下会把 FE 卡住。 | 先做 R2 的常量折叠;只有折叠后列表里仍有报错调用,才走改写。构造时不要逐层 analyze:先建好树,最后整体 analyze 一次;或者建成平衡的 OR 树。更彻底的做法是让 BE 的 IN 逐项惰性求值。另外加一个列表长度上限,超过上限就回退成急切求值并在文档里说明。 | FE 单测:`a in ('1','2','3')` 在 ANSI 下仍是 `IN` 谓词。性能单测:1000 项字符串列表分析在 1 秒以内。改前:形状断言失败,1000 项超时。 |
| R4 | `be/src/exprs/spark_string_functions.cpp:219`(`parse_spark_uri`);`SparkStringFunctions.java:295`(两参 `parse_url` 一律走 `spark_parse_url`) | **中** | URI 校验只允许 ASCII 0x21–0x7E,而 `java.net.URI` 允许非 ASCII 的 "other" 字符出现在路径、查询和片段里。结果(实测):`parse_url('http://a.com/路径?q=中','QUERY')` 在 LEGACY 下得 NULL,ANSI 下报 `[INVALID_URL]`;基线 LEGACY 走原生 `parse_url`,得 `q=中`;Spark(按源码)得 `q=中`。这是 LEGACY 的回归,中文 URL 很常见。反过来,`java.net.URI` 拒绝的 `|`、`"`、`<`、`>`、`{`、`}`、`\`、`^`、`` ` ``、非法 `%XX`,这里都放行:`parse_url('http://a.com/?q=a|b','QUERY')` 在两种模式下都得 `q=a|b`,Spark 在 LEGACY 下得 NULL,在 ANSI 下报 INVALID_URL。不透明 URI(`mailto:a@b.com`)的 PATH 应为 NULL,这里返回 `a@b.com`。 | 按 RFC 2396 和 `java.net.URI` 的字符类实现:允许 ≥0x80 的 UTF-8 字节;拒绝 `|"<>{}\\^`` ` `` 和非法 `%XX`;不透明 URI 只有 scheme 和 scheme-specific part。至少先放行非 ASCII,消除 LEGACY 回归。 | BE gtest 加三组(中文路径和查询、`|`、`%zz`)× 三种模式;两版 Spark 实测后写进 `ansi_errors` 探针。改前:中文那组 LEGACY 得 NULL,ANSI 报错。 |
| R5 | `spark_string_functions.cpp`(`string_to_date`、`string_to_timestamp` 用 SR 的 `from_string_to_date/datetime`) | **中** | ANSI 下会误报错:`cast('2020' as date)`、`cast('2020-01' as timestamp)` 报 `[CAST_INVALID_INPUT]`(实测),而 Spark `stringToDate`/`stringToTimestamp` 接受 `yyyy`、`yyyy-[m]m` 形式,得 2020-01-01。反方向,`cast('20200101' as date)` 在 SR 得 2020-01-01,Spark 是非法输入(LEGACY 得 NULL,ANSI 报错)。带偏移量的 `'2020-01-01T10:00:00+08:00'` 在 SR 里丢掉偏移量(`time_zone=UTC` 时实测得 10:00,Spark 得 02:00):这是原生 cast 就有的问题,LEGACY 下本来就是这样,现在 ANSI 下同样静默。 | 按 Spark 的 `SparkDateTimeUtils.stringToDate/stringToTimestamp` 写一个专用解析器(段长、`T`/空格分隔、`Z` 和 `±hh:mm` 偏移、ID 时区),或者至少补上 `yyyy`、`yyyy-mm` 两种形式,拒绝 8 位纯数字。 | BE gtest:`'2020'`、`'2020-1'`、`'20200101'`、带偏移量的字符串,各跑三种模式;两版 Spark 实测进探针。 |
| R6 | `SparkRaisingFunctions.java:141`(`skipConditionalReuse`);`PlanFragmentBuilder.java:1160` | **中**(第 5 批前必须处理) | 公共子表达式不外提、OLAP 谓词不拆分这两道保护,是按**会话**判断的(Spark 方言 + 会话 ANSI)。而报错与否由**节点上**固化的 `eval_mode=1` 决定。第 5 批视图固化之后,ANSI 会话建的视图在 LEGACY 会话或默认方言会话里查询时,报错函数仍会报错,两道保护却关闭了:`case when x<>0 then 10 div x end` 可能被外提,或者被拆成独立谓词,在没被选中的行上报错。 | 两处都改成按表达式判定:`containsRaisingFunction`(它本来就检查 ANSI 的 `eval_mode`)为真的子树才跳过复用、不拆分,与会话无关。原生方言下这个判断恒为假,原生行为不变。 | FE 单测:构造带 `spark_int_divide(..., 1)` 的算子树,在默认方言会话下跑 `ScalarOperatorsReuse` 和 `extractConjunctsForOlapScan`,断言不外提、不拆分。改前红。 |
| R7 | `QueryAnalyzer.java:1814`(PIVOT 保留度量之后的参数) | **中**(原生方言) | 这处没有方言门控。原生方言 PIVOT 里的多参数聚合,以前只保留第一个参数,现在全部保留。实测默认方言 `pivot (group_concat(v, '\|') for c in ('a','b'))` 得 `x\|`,按代码,基线会得到 `x`;`max_by(v, k)` 以前解析失败(只剩一个参数),现在能执行。行为改得更合理,但违反了约束 2"原生零影响",而且上一轮审计只考虑了"原生聚合没有第二个参数"的情况。 | 条件加上 `originalCall.isSparkDialect()` 或 `SparkSemantics.of(originalCall) != null`;原生的修复另提上游 PR。 | 默认方言回归用例:`group_concat(v,'\|')` 的 PIVOT 结果与基线 `19dcb0cfb24` 一致。 |
| R8 | `CollectionElementOperator.java:102` | 低(原生方言) | `hashCodeSelf` 从 `hashCode(opType)` 改成了 `hashCode(opType, sparkArrayAccess)`,原生节点(`sparkArrayAccess=0`)的哈希值也变了。等价判断不受影响,但依赖 HashMap 迭代顺序的地方(公共子表达式复用的映射、计划文本里列的顺序)可能和基线不同,`test/sql` 里的 EXPLAIN 期望值可能因此出现差异。 | `sparkArrayAccess == 0 ? Objects.hashCode(opType) : Objects.hashCode(opType, sparkArrayAccess)`。 | 断言原生节点的 `hashCodeSelf()` 等于 `Objects.hashCode(OperatorType.COLLECTION_ELEMENT)`。 |
| R9 | `FunctionCallExpr.java:295`(`resetAnalysisState`) | 低(潜在) | 重置分析状态时,`sparkPinnedReturnType` 和 `sparkTryForm` 也被清掉了。它们表达的是改写的意图,不属于分析状态。经 `ExprUtils.reset` 重新分析时(生成列改写、`SelectList.reset`、GROUPING SETS),`spark_cast_integral(x, mode)` 会选中第一个签名(返回 TINYINT),`spark_string_to_decimal` 会丢掉目标精度。这次没找到能触发的查询路径。 | `resetAnalysisState` 里不要清这两个字段。 | 单测:对 `cast(bigint_col as int)` 的分析结果调用 `ExprUtils.reset` 后重新分析,断言类型仍是 INT。 |
| R10 | `spark_string_functions.cpp:152`(`parse_spark_floating`) | 低 | 比 Java 宽松:`strtod` 先吃掉 `inf`/`nan`,再接受一个 `f/d` 后缀,所以 `'inff'` 得 inf、`'nand'` 得 NaN;`'-nan'` 得 NaN,Spark 的特殊字面量表里只有无符号的 `nan`;`'0x10'` 得 16,Java 的十六进制浮点必须带 `p` 指数。实测前三条得 inf/nan,ANSI 下也不报错;Spark 在 LEGACY 下得 NULL,在 ANSI 下报 CAST_INVALID_INPUT。另外 `strtod` 受 locale 影响。 | 特殊字面量只认 Spark 的表(`inf/+inf/-inf/infinity/+infinity/-infinity/nan`,忽略大小写);其余交给 Java 语法的解析器(`fast_float` 加手写校验),拒绝无 `p` 的十六进制和"特殊字面量 + 后缀"。 | BE gtest 加上这四个输入,ANSI 期望报错。 |
| R11 | `spark_string_functions.cpp:598` | 低 | `string_to_float` 先解析成 double 再 `static_cast<float>`:(a) 有限的 double 超出 float 范围时,这个转换在 C++ 里是未定义行为(x86 上碰巧得 inf,UBSan 的 `float-cast-overflow` 会报);(b) 两次舍入,和 `Float.parseFloat` 的一次舍入在极少数输入上差 1 ulp。 | 先判断 `|v| > FLT_MAX` 再赋 ±inf;直接解析成 float(`fast_float::from_chars<float>`)。 | gtest:`'1e40'` 得 inf;选一个已知的双舍入反例。 |
| R12 | `spark_date_functions.cpp:1939-1965`(`make_date`) | 低 | (a) `field_error` 在 LEGACY/TRY 模式下也会被调用,每个非法行都会 `context->set_error` 并拼一次字符串。查询不会因此失败(只有 UDF 的错误才会被检查),但错误信息会被锁存进 FunctionContext,`get_error_msg` 读得到,还会被急切尝试的抑制守卫记录,在 ANSI 语句里引起无谓的惰性重算。(b) 年份 0 被拒绝,而 Spark 的 `LocalDate.of(0,1,1)` 合法,SR 的 DATE 也能表示 0000-01-01。 | 只在 `mode == ANSI` 时生成错误;年份下界改成 0。 | gtest:LEGACY 下非法行之后 `ctx->has_error()` 为 false;`make_date(0,1,1)` 得 0000-01-01。 |
| R13 | `SparkConfMapper.java:219` | 低 | `RESET spark.sql.ansi.enabled` 还会写 `result.ansiMode = FALSE`,这在 4.2 下是错的,因为 4.2 默认开 ANSI。这个字段现在已经没人读,实测 RESET 之后 `select 1/0` 在 4.2 下正确报错,但留着会误导人。 | 删掉 `ansiMode` 字段,以及 `SparkSetStmt.getAnsiMode`。 | 不需要。 |
| R14 | `SparkParser.java:210` | 低 | 只要语句里出现 `IN ()`,4.2 下的错误类就是 `INVALID_SQL_SYNTAX`,即使第一个语法错误在别处。 | 只在报错的 token 落在 `IN ( )` 上时才换错误类。 | FE 单测:`select 1 in (), from` 在 4.2 下的错误类。 |
| R15 | `split_part.cpp:212` | 低(缺口) | 运行期算出的 part 为 0 时返回 NULL,Spark 在所有模式下都报 INVALID_INDEX_OF_ZERO。原注释说"整块求值会误报",现在第 4 批已经有了惰性求值,这个理由不再成立。 | 改成报错,同时把函数加进"总会报错"名单,两边同步;或者登记成 phase2-later。 | gtest 与探针:`split_part('a,b', ',', x)`,x 为 0。 |
| R16 | `spark_string_functions.cpp`(`string_to_double/boolean/decimal`) | 低(性能,待测) | 以前 `cast(s as double)` 走原生的向量化 cast,现在 LEGACY 下也走逐行函数,每行做 `ascii_lower`、`std::string` 拷贝和 `strtod`,有多次堆分配。没有实测,但这些都是 LEGACY 下的默认路径。 | 用 `fast_float` 加栈缓冲,去掉每行的分配;按 N25 的方法测一次 `sum(cast(s as double))`。 | 性能基准。 |

合计 16 条:高 3,中 4,低 9。

## 3. 原生方言安全清单(第 4 条)

"严格不变"指 `sql_dialect='StarRocks'` 下的结果、计划和执行路径与基线一致。

| 位置 | 改动 | 原生下是否严格不变 | 还能不能再门控 |
|---|---|---|---|
| `ExpressionAnalyzer.bottomUpAnalyze` 的 CAST、IN、`rewriteAfterAnalyze` | 都以 `getDialectContext() instanceof SparkSemantics`、`SparkSemantics.of(...) != null` 或 `isSparkDialect()` 为条件 | 是。全仓只有 Spark 代码调用 `setDialectContext` | 已门控 |
| `ExpressionAnalyzer.visitCollectionElementExpr` | 原生节点被设成 `SPARK_ARRAY_ACCESS_NONE`(本来就是 0);下标平移的条件多了 `!sparkSubscript` | 是 | 不需要 |
| `ExpressionAnalyzer.visitLikePredicate`、`visitFunctionCall` 的钉住返回类型和 `[UNRESOLVED_ROUTINE]` 前缀、`visitAnalyticExpr` 的 sync | 分别由 Spark 快照、`getSparkPinnedReturnType() != null`、`isSparkDialect()` 门控 | 是 | 已门控 |
| `QueryAnalyzer.visitValues` | 使用 `analyzeExpression` 的返回值,并替换行列表 | 是。原生下返回的就是原节点;第 0 行像基线一样被分析两次 | 可以加 Spark 条件,但不必 |
| `QueryAnalyzer` PIVOT 改写 | 保留度量之后的参数 | **否**,见 R7 | 应当门控 |
| `AnalyticExpr.syncWithChildren` 改为 public | 只在 Spark 条件下调用 | 是 | 已门控 |
| `FunctionAnalyzer.getPinnedSparkFunction`、`bindPinnedSparkDecimalArgs` | 新方法,只在钉住返回类型时调用 | 是 | — |
| `DecimalV3FunctionAnalyzer` | 新增分支只匹配 `spark_*` 函数名;`spark_pmod` 的参数个数从 2 改成 3 | 是 | — |
| `FunctionSet` | 新常量和 spark 聚合签名;NULL 参数折叠的豁免名单只多了两个 spark 函数名 | 是 | — |
| `FunctionCallExpr` | 新字段,拷贝和重置 | 是。原生下两个字段恒为默认值(R9 是 Spark 侧的问题) | — |
| `ScalarOperatorsReuse.allowThrowException` | 多了 `skipConditionalReuse(session)` | 是。只有 Spark 方言 + ANSI 时才为真 | 建议改为按表达式判定(R6) |
| `PlanFragmentBuilder.extractConjunctsForOlapScan` | 由 `skipConditionalReuse` 门控 | 是 | 同 R6 |
| `CollectionElementOperator` 及 4 个构造点(Shuttle、Decode、Translator、ScalarOperatorToExpr) | 多传一个 `sparkArrayAccess`,原生下为 0;`equals` 多比一个恒等的字段 | 等价判断不变;**哈希值变了**(R8) | 原生值为 0 时保持旧哈希 |
| `ExprToThrift` | 只有非 0 时才设置 thrift 字段 | 是。原生的 thrift 消息不变 | — |
| `SetExecutor`、`SparkSetStmt`、`SparkConfMapper` | 删掉 sql_mode 联动 | 是。只影响 Spark 的 SET | — |
| fe-parser 的 `ArithmeticExpr`、`CastExpr`、`CollectionElementExpr`、`IntLiteral` | 新字段只在拷贝构造里复制;`IntLiteral.foldedConstant` 不参与相等判断 | 是 | — |
| BE `expr.h/.cpp` | `may_raise_error()`(`call_once` 缓存)在 `prepare` 末尾预热;`should_compile` 多一个 `may_raise_error()` 条件 | 计划和结果不变:原生下函数名不在名单里,恒为 false。代价是每个 Expr 多一个 `once_flag` 和一个 bool,`prepare` 多一次递归 | 用户在原生方言里直接调用 `spark_*` 函数时会走惰性路径,可以接受 |
| BE `function_context.cpp` | `set_error` 开头读一次线程局部变量 | 是。深度为 0 时直接返回 false | 已经最小 |
| BE `case_expr.cpp`、`condition_expr.cpp`、`compound_predicate.cpp` | 只在子树 `may_raise_error()` 为真时走新路径 | 是。原生下的额外开销是每个 chunk 一次 `call_once` 原子读 | 已门控 |
| BE `array_element_expr.cpp` | 原生路径(`_spark_array_access == 0`)重排成一个分支,逻辑等价;`may_raise_error` 不再把 `_check_is_out_of_bounds` 算进去 | 是。Trino 的越界检查和报错文本都保持不变 | — |
| BE `math_functions.cpp` | 只改 `spark_pmod` | 是 | — |
| BE 聚合工厂和 resolver | 新增 `add_aggregate_mapping_spark_variadic` 和 Spark 专用包装器;`nullable_aggregate.h` 零 diff | 是 | — |
| `gen_functions.py` | 模块匹配表里加 `SparkMathFunctions`,放在 `MathFunctions` 之前 | 是。原生函数的派发不变 | — |

## 4. 名单与注册一致性(第 3 条)

- 用脚本比对:BE `kSparkEvalModeRaisingFunctions` 和 FE `EVAL_MODE_FUNCTIONS` 都是同样的 28 个名字;`kSparkAlwaysRaisingFunctions` 和 `ALWAYS_RAISING_FUNCTIONS` 都是同样的 4 个名字,没有差集。
- 名单里除 `spark_sum`、`spark_avg` 外,其余函数都登记在 `functions.py`;这两个是聚合函数,登记在 `FunctionSet` 和 BE 的 resolver 里(DECIMAL 版和整数版都是 `(T, TINYINT)`),一致。
- 400088–400152 段:每个签名的最后一个参数都是 TINYINT 的 `eval_mode`(`spark_cast_decimal` 是 `(src, INT p, INT s, TINYINT)`,`spark_decimal_check` 是 4 个参数),和 FE 改写拼出的参数个数、类型对得上(`round` 的 scale 改写成 INT,`conv` 的进制改写成 TINYINT,DECIMAL 源先放宽到 DECIMAL128)。`spark_to_date`、`spark_to_timestamp`、`spark_unix_timestamp(VARCHAR, VARCHAR)` 原来的两参签名已经删掉,FE 也不再生成两参调用;BE 仍然接受两参,算作 LEGACY,没有坏处。
- 所有以 TINYINT 结尾、但不在名单里的 400xxx 函数,只有 `spark_double_to_string` 和 `spark_float_to_string`,它们的最后一个参数是数字位数模式,不是 eval_mode。BE 的 `compute_may_raise_error` 先按函数名过滤,所以不会误判。
- BE 判断 eval_mode 的位置:最后一个参数,聚合函数是第 1 个参数;只认 TINYINT 字面量。`spark_unix_timestamp(DATE|DATETIME)` 的最后一个参数不是 TINYINT,不会误判。FE 的 `isAnsiEvalMode` 会剥掉 CAST,BE 只认字面量。FE 的 `SparkExprs.evalMode` 生成的是 TINYINT 的 IntLiteral,`SparkTypeCoercion.stringCastWithMode` 用的 `new IntLiteral(0|1)` 也会推断成 TINYINT,所以两边一致。

## 5. 测试能否抓住这些问题(第 5 条)

现有用例抓不住 R1–R7、R10、R12、R15:

- BE `spark_ansi_functions_test.cpp` 的 parse_url 用例只有 ASCII URL;字符串转换没有 `'2020'`、`'inff'`、`'-nan'`、`'0x10'`;`make_date` 没有检查 LEGACY 下的 `has_error`。
- FE 没有 DECIMAL 结果精度超过 38 的 `typeof` 用例:`SparkVersion42PlanTest:154` 只测了 `cast` 本身。
- FE 没有计划测试检查字符串常量比较是否折叠、分区裁剪是否还在:`SparkParserBasicTest:102` 只测了列转换的形状。
- `SparkAnsiLazyEvaluationTest` 只测了短 IN 列表的改写形状,没有"全部合法的常量不改写"和"长列表的耗时"。
- 没有在默认方言会话下检查 Spark 节点保护的用例(R6),也没有默认方言 PIVOT 多参数聚合的回归用例(R7)。

建议补的用例都写在第 2 节的"怎么证明"一列。另外建议把"默认方言下,原生 `CollectionElementOperator` 的哈希不变"(R8)加进原生回归。

## 6. 确认没问题的要点

- T1:`SET spark.sql.ansi.enabled=true` 和 `SET spark_ansi_enabled=true` 效果相同;两种写法下 sql_mode 都保持 `ONLY_FULL_GROUP_BY`,`select 1/0` 都报 `[DIVIDE_BY_ZERO]`;4.2 下 RESET 回到默认的 ANSI(实测)。
- `applyAnsiSqlMode` 和它在 `SetExecutor` 里的调用都已删除,没有残留的调用方。
- `spark_eval_mode` 只接受常量列,遇到 NULL 或未知取值都返回 InternalError,不会静默回退到 LEGACY。
- `spark_status_is_row_error` 只认 `InvalidArgument("[CLASS] ...")`,内部错误、取消等原样上抛。
- 带格式串的 `to_date`、`to_timestamp`、`unix_timestamp` 报 `[CANNOT_PARSE_TIMESTAMP] Unparseable date: "x"`,和 4.2 的实测原文一致;单参形式走 `spark_string_to_date/timestamp`,报 `CAST_INVALID_INPUT`,也和实测一致。
- `make_date(2026,13,1)` 报 `DATETIME_FIELD_OUT_OF_BOUNDS`,和实测一致;2 月 30 日也报这个错误类。
- `string_to_decimal` 先按 HALF_UP 重定标,再检查精度,所以 `'99.999'` 转 DECIMAL(4,2) 会溢出而不是被截断;DECIMAL256 的目标用 int256 路径,结果列的类型按 FE 钉住的返回类型来建。
- `parse_spark_decimal_text`:符号、点号、指数的边界都检查了,指数超过 400 按非法输入处理(行为已写在注释里)。
- 字符串函数的 NULL 行、常量列(经 `ColumnViewer`)、全 NULL 常量列都能处理;实测 `cast(null as double)`、`to_date(null)`、`parse_url(null,'HOST')`、`make_date(null,1,1)` 都得 NULL。
- 数组下标:原生路径逻辑等价;Spark 路径先看行是否为 NULL,再读下标数据,不会读到垃圾值;`element_at` 的负下标用 int64 取反,不会溢出;报错文本和实测的错误类一致。
- `elt` 在 ANSI 下为 kind 5,在 LEGACY 下为 kind 6;`try_element_at` 为 kind 4,下标 0 照样报错,符合 D2。
- `try_mod`、`try_parse_url`、`try_to_date` 在 3.5 下不能解析,报 `[UNRESOLVED_ROUTINE]`;`try_divide` 和 `try_mod` 不再受 sql_mode 位的影响。
- 整数 `sum` 在 LEGACY 下保留原生 `sum`,在 ANSI 和 TRY 下改写成 `spark_sum`;DECIMAL 的 sum 和 avg 一律走 Spark 实现;`try_avg` 在整数上保留原生 avg。
- 常量折叠的门控:整数 `+ - *`、一元负号和 abs、整数 CAST,在 ANSI 下只折叠不溢出的情况,溢出就保留调用让 BE 报错;LEGACY 按目标宽度回绕;TRY 折叠成带类型的 NULL。新函数都没有加 `@ConstantFunction`,所以 FE 不会把错误吞成 NULL。
- `SparkExprBuilder.castOf`:ANSI 下的非法常量字符串不再在解析期报错,改成保留标记调用,由 BE 报错;这样没被选中的 CASE 分支不会误报。
- `SparkParser` 的空 IN 错误类:3.5 为 `PARSE_SYNTAX_ERROR`,4.2 为 `INVALID_SQL_SYNTAX`(实测),只改错误类前缀,不改语义。
- `Expr::may_raise_error` 用 `call_once`,在共享的 Expr 树上并发调用是安全的;`should_compile` 把含报错子树的根排除在 JIT 之外。
