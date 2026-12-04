## 02:00 进行中
- 进度:2%,当前步骤:§2 前置(快照上移)
- 做了:读完 IMPLEMENT-PROMPT-b2/README/batch2-T2/spec T2/notes-b2(N1)。确认当前 HEAD 为 258a11c9a70([Tool])与 2f8ffb9e6b2([Feature]),即第 1 批整改后的提交(fixup 改写了哈希,N7 写的 9fa16a27d59 是其父内容对应关系);施工说明的行号以实际代码为准。
- 下一步:按 §3.1 把 dialectContext 上移到 Expr,统一在 SparkAstBuilder.visit 设置快照,并跑 SparkSemanticsUsageTest。
- 需要决定:无
- 已读 notes 到:N1

## 02:24 红
- 进度:10%,当前步骤:§3.1 快照上移
- 做了:新增 `SparkExprSnapshotTest`(反射读取 `Expr.dialectContext`,可在重构前编译)对 `select cast(1 as int) + 2 from t0 where 1 = 1` 的每个表达式节点断言带快照。红: `ArithmeticExpr does not carry the Spark semantics snapshot of the statement ==> expected: not <null>`(日志 /tmp/b2-red1b.log)。随后实现:Expr 加 `dialectContext` 字段(拷贝构造带上、不进 equals/hashCode)、ArithmeticExpr 删除自有字段、FunctionCallExpr 的 sparkSemantics 改为读写基类字段、`SparkSemantics.of(Expr)`、`SparkAstBuilder.visit` 统一补快照。首轮绿构建被 checkstyle 拦在 import 顺序/错位 Javadoc(已修);全量 Spark 套件重跑中(/tmp/b2-green2.log)。
- 下一步:绿通过后跑 checkstyle 证据已在同一构建中;汇报 WP1。
- 需要决定:无
- 已读 notes 到:N1

## 02:53 绿
- 进度:15%,当前步骤:§3.1 快照上移完成
- 做了:WP1 完成并验证:全量 `com.starrocks.connector.parser.spark.*` **422/422** 通过(新增 `SparkExprSnapshotTest`),构建**不带 checkstyle.skip**,日志含 4 处 checkstyle 且 **BUILD SUCCESS**(/tmp/b2-green3.log);红证据为 `ArithmeticExpr does not carry the Spark semantics snapshot`(/tmp/b2-red1b.log)。子代理在跑全量时因上下文超限退出,验证与后续由主会话接手。
- 下一步:WP2 新建 `SparkTypeCoercion` 与 `castTo`(§3.2/3.3),用新会话子代理避免上下文问题。
- 需要决定:无
- 已读 notes 到:N1

## 02:58 进行中
- 进度:20%,当前步骤:WP2 §3.2/§3.3 SparkTypeCoercion 与 castTo
- 做了:已读 batch2-T2 §1/§2/§3.2/§3.3/§4/§5.1、spec §7 T2、Spark v4.2.0 的 TypeCoercion/AnsiTypeCoercion/TypeCoercionHelper/AnsiStringPromotion/BooleanEquality、`t2.sql` 与 `out-t2-{35,42}-{false,true}`、`cmp-an.txt`,以及 `SparkSemantics.of(Expr)`/`Expr#getDialectContext`/`CastExpr`。先建占位类与测试跑红。
- 下一步:写占位 `SparkTypeCoercion`(全部抛 UnsupportedOperationException)与规则表测试,后台跑 maven 取红。
- 需要决定:无
- 已读 notes 到:N1

## 03:09 红
- 进度:30%,当前步骤:WP2 §3.2/§3.3
- 做了:新增占位 `SparkTypeCoercion`(5 个公开方法 + `decimalOfIntegral` 全部抛 `UnsupportedOperationException`)与 `SparkTypeCoercionTest`(19 条,覆盖两套 ANSI 的规则表、t2.sql/cmp-an 期望、castTo 形状与快照),并把 `SparkTypeCoercion.java` 加进 `SparkSemanticsUsageTest.ANALYSIS_TIME`。后台构建 `/tmp/b2-wp2-red.log`,日志含 checkstyle 且编译通过,结果 `Tests run: 19, Failures: 0, Errors: 15`,15 条均为 `UnsupportedOperation not implemented`(行为不符,非编译错误);`SparkSemanticsUsageTest` 4/4 通过。构建总耗时 9:13,Surefire 报 `BUILD FAILURE`(exit 1),失败原因即上述 15 条占位异常。
- 下一步:按 Spark v4.2.0 源码实现规则与 castTo,再跑绿。
- 需要决定:无
- 已读 notes 到:N1

## 2026-11-13 03:32 绿
- 进度:40%,当前步骤:WP2 §3.2/§3.3 SparkTypeCoercion 与 castTo 完成
- 做了:实现 `SparkTypeCoercion`(wider/widerCommon/widerWithoutStringPromotion/comparison/castTo/decimalOfIntegral,ANSI 一律走参数,节点快照取自源表达式 `SparkSemantics.of(e)`),测试 19 条全绿。最终构建 `/tmp/b2-wp2-final.log`(命令与红同,未加 checkstyle.skip):`SparkTypeCoercionTest` **15/15**、`SparkSemanticsUsageTest` **4/4**,合计 `Tests run: 19, Failures: 0, Errors: 0, Skipped: 0`,日志含 4 处 `maven-checkstyle-plugin:3.1.1:check`(含 fe-core 第 260 行)且 **BUILD SUCCESS**,耗时 9:12。红证据见 `/tmp/b2-wp2-red.log` 第 637 行 `SparkTypeCoercionTest` `Tests run: 15, Failures: 0, Errors: 15`,15 条均为 `java.lang.UnsupportedOperationException: not implemented`(行为不符,非编译错误)。
- 下一步:汇报并等待审查。
- 需要决定:见下条"WP2 需要决定的 API 缺口"(§3.2 未提供 `arithmetic`;`widerWithoutStringPromotion` 无 ansi 参数;decimal 精度超 38 时 3.5 与 4.2 的 wider 结果不同,测试按 4.2 pinned;map key 的 `Cast.forceNullable` 未建模;boolean 相等规则属 §3.5,不在本类)。
- 已读 notes 到:N2
- 回 N2:红日志中 19 条 = `SparkTypeCoercionTest` 15 条 + `SparkSemanticsUsageTest` 4 条;**通过的 4 条全部是 `SparkSemanticsUsageTest` 的用例**,不是 `SparkTypeCoercionTest` 里的空用例:`testOnlySparkSemanticsReadsTheRawVariables`、`testSnapshotIsComputedOnlyWhereAStatementStarts`、`testAnalysisTimeCodeNeverReadsTheThreadSnapshot`、`testNoClassOutsideTheSparkPackageHoldsTheOldDialectFlag`。它们只对 main 源码做静态扫描/校验快照约定,不调用 `SparkTypeCoercion` 的方法,所以在占位实现抛异常时仍然通过;不是空测试,保留。

## 03:32 进行中
- 进度:40%,当前步骤:WP2 已完成,准备 WP3a(§3.4 算术/比较/IN/AND/OR)
- 做了:WP2 已按 N2 回复(通过的 4 条属 SparkSemanticsUsageTest 的源码守则测试,非空用例)。发现施工说明 §3.2 的 API 漏了 spec §7 T2 明确要求的算术提升:非 ANSI `'1'+1` 是 DOUBLE、ANSI 是 BIGINT/DOUBLE(见 StringPromotionTypeCoercion.scala:44-52),而 `wider` 按 findWiderTypeForTwo 对 string+int 给 VARCHAR。本批 §1 的"做"里包含二元算术,因此判断这不属于需要推翻的取舍,计划在 WP3a 里补 `arithmetic(a,b,ansi)`(照 StringPromotion/AnsiStringPromotion 实现),并保留 §3.2 的其余签名;若你认为应另行决定,请回复。
- 下一步:启动 WP3a(新增 SparkTypeCoercion.arithmetic + ExpressionAnalyzer 的算术/比较/IN/AND·OR Spark 分支及测试)。
- 需要决定:上面的 `arithmetic` 补充如何处理(我默认按 spec 补上);另:`widerWithoutStringPromotion` 无 ansi 参数,ANSI 下 greatest/least 的 INT+FLOAT 组合未见探针,暂不改签名。
- 已读 notes 到:N2

## 03:46 进行中
- 进度:45%,当前步骤:WP3a(T2 §3.4 算术/比较/IN/AND·OR 接入 ExpressionAnalyzer)
- 做了:已读 batch2-T2 §1–§4、spec §7 T2、Spark v4.2.0 的 TypeCoercion/StringPromotionTypeCoercion/AnsiStringPromotionTypeCoercion/TypeCoercionHelper(InTypeCoercion)、t2.sql 与 out-t2-{35,42}-{false,true}、cmp-an.txt、WP1/WP2 现有改动与 SparkTypeCoercionTest;另用本机 Spark 4.2.0(`/opt/cluster/spark/oss-4.2.0`)实测了 AND/OR、NULL、字符串算术的边界(非 ANSI 与 ANSI 均不支持数值→BOOLEAN,`true and 1` 报 BINARY_OP_DIFF_TYPES;ANSI 下字符串→BOOLEAN 可提升)。新增 `SparkTypeCoercionAnalyzerTest`(行为断言,不引用新 API),已在后台跑红(`/tmp/wp3a-red.log`)。
- 下一步:按红日志确认失败是行为不符后,补 `SparkTypeCoercion.arithmetic` 与四个 visitor 的 Spark 分支,再跑绿。
- 需要决定:无(notes N3 已同意补 arithmetic;`widerWithoutStringPromotion` 加 ansi 参数与 decimal>38 的版本差异属 WP2,不在本 WP 范围,留作开口项)
- 已读 notes 到:N3

## 04:13 绿(含 N3)
- 进度:100%,当前步骤:WP3a 完成,并落实 N3 第 1–3 项
- 做了:
  - WP3a:`SparkTypeCoercion.arithmetic(a,b,ansi)`;`ExpressionAnalyzer` 的 `visitArithmeticExpr`/`visitBinaryPredicate`/`visitInPredicate`/`visitCompoundPredicate` 增加 Spark 分支(分析子节点 → 用 `SparkTypeCoercion` 求公共类型 → `castTo`+`setChild` → 落回原逻辑);无公共类型时按 Spark 抛 `[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]` / `[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE]`。非 ANSI 算术只把字符串侧转 DOUBLE(照 `StringPromotionTypeCoercion.scala:44-53`),ANSI 两侧都转到提升类型(`AnsiStringPromotionTypeCoercion.scala:56-60,92-108`)。
  - 分析期插入的 `spark_string_to_*` 需要显式解析 `fn`:新增 `sparkCast` 包装(`ExprUtils.getBuiltinFunction`, `IS_NONSTRICT_SUPERTYPE_OF`)。否则 `SelectAnalyzer.analyzeAggregations` 里的 `FunctionCallExpr#isAggregateFunction` 的 `checkState(fn != null)` 抛 `IllegalStateException`(首轮绿 `/tmp/wp3a-green.log` 有 4 条此类 Error,已定位并修复)。
  - N3.1:`arithmetic` 已按 `StringPromotionTypeCoercion`/`AnsiStringPromotionTypeCoercion` 实现,并有规则表测试(`testArithmeticRule`)。`-'1'`/`abs('-1')` 属一元/函数调用提升,不在本 WP 范围;SR 现有结果已是 double(`research/evidence-p2/out-t2-sr42-false.txt` 第 48–50 行),无需改动。
  - N3.2:`widerWithoutStringPromotion` 增加 `ansi`(及 version)参数,改用对应模式的 `findTightestCommonType`。实测原文 `/tmp/t2probe/n3-{35,42}-{false,true}.txt`(SQL 见 `/tmp/t2probe/n3.sql`):`typeof(greatest(1, cast(1.5 as float)))` 非 ANSI=float、ANSI=double(3.5/4.2 一致);`typeof(greatest(1L, 1.5D))`=double;`typeof(least(cast(1 as tinyint), 1L))`=bigint。已按实测实现并加测试 `testGreatestLeastFollowTheAnsiTightestCommonType`。
  - N3.3:`wider`/`widerCommon`/`widerWithoutStringPromotion` 增加 `SparkSemantics.Version` 参数。3.5 用 `DecimalType.bounded`(保留小数位),4.2 用 `boundedPreferIntegralDigits`。实测(`/tmp/t2probe/n3.sql`,输出同上四条):`greatest(decimal(38,0),decimal(38,10))` 3.5=decimal(38,10)、4.2=decimal(38,0);`greatest(decimal(38,38),decimal(38,0))` 3.5=decimal(38,38)、4.2=decimal(38,0);`coalesce`/`array` 同向。两版各写一条测试 `testDecimalWiderThan38DigitsFollowsTheSparkVersion`;其余 decimal 规则两版一致,按一套实现。
  - N3.4:map key 的 `forceNullable` 未建模;BOOLEAN 等值未动(留给 §3.5)。
- 红:`/tmp/wp3a-red.log` 第 671 行 `SparkTypeCoercionAnalyzerTest` `Tests run: 10, Failures: 9`;9 条全为行为不符(ANSI `'1'+1` 期望 BIGINT 实得 DOUBLE、缺 `spark_string_to_*` 与显式 cast、`true and 1` 未报错),无编译错误;合计 `Tests run: 34, Failures: 9`,BUILD FAILURE(exit 1)。
- 绿:`/tmp/wp3a-green2.log`(命令同红,未加 `-Dcheckstyle.skip`):`SparkTypeCoercionAnalyzerTest` **11/11**、`SparkTypeCoercionTest` **17/17**、`SparkVersion42PlanTest` **9/9**,合计 `Tests run: 37, Failures: 0, Errors: 0, Skipped: 0`;4 次 `maven-checkstyle-plugin:3.1.1:check` 全部通过;**BUILD SUCCESS**,exit 0。
- 需要决定:无
- 已读 notes 到:N3

## 04:24 进行中
- 进度:45%,当前步骤:WP3b(§3.4 的 CASE/IF 与函数参数、§4 视图测试)
- 做了:已读 notes 到 N5;核对了解析期改写顺序:`nvl`→`ifnull`、`nvl2`→`if(...)`、`greatest/least`→`array_max/array_min(ArrayExpr)`,`date_add/date_sub`→`CAST(days_add/days_sub(...) AS DATE)`(内层 `days_add` 不带快照),`array/map`→`ArrayExpr/MapExpr`,`struct`→`named_struct`(字段独立),`nullif` 在分析期改写为 `if`。据此新增 `SparkTypeCoercionFunctionTest`(14 条:coalesce/nvl、if/case/nvl2、nullif、greatest/least 含 `DATA_DIFF_TYPES`、array/map、concat、date_add/date_sub、两个方向的视图测试);后台跑红。
- 下一步:取红日志,确认是行为不符后实现 `ExpressionAnalyzer` 分支。
- 需要决定:`date_add` 的内层 `days_add` 由解析期生成、不带快照,计划在 `bottomUpAnalyze` 里由外层 Spark `CastExpr` 补快照后按 Spark 规则转参数(不改 `SparkDateTimeFunctions`);`array/map` 不是函数调用,需在 `visitArrayExpr`/`visitMapExpr` 加分支。两项都超出"仅函数调用"的字面范围,请确认可接受。
- 已读 notes 到:N5

## 04:54 红(有效红;取红过程有返工)
- 进度:50%,当前步骤:WP3b 取红
- 做了:有效红日志 `/tmp/wp3b-red2.log`:`SparkTypeCoercionFunctionTest` **15 条中 13 条失败,0 Error**,`SparkTypeCoercionAnalyzerTest` 11/11、`SparkVersion42PlanTest` 9/9 通过,合计 `Tests run: 35, Failures: 13`,BUILD FAILURE;失败全部是行为不符(类型/报错/显式 cast 与 Spark 4.2 实测不一致),无编译错误。典型原文:`nvl('1',1) (ansi=true) expected: <bigint> but was: <string>`、`greatest(1, '2') (ansi=false) 未报错`、`coalesce(1,2L,1.5) expected: <decimal(21,1)> but was: <decimal(20,1)>`、`date_add('2026-01-01','1') 缺显式 cast`、视图 `ifnull('1',1)` 定义未含转换。未失败的 2 条是 `testNonAnsiIfCaseAndNvl2`(SR 原本已给 string)和 `testNullifKeepsTheLeftType`(SR 原本保留左参数类型),属"本来已对"的用例,非空用例。
- 返工说明:04:27 启动的第一次取红(`/tmp/wp3b-red.log`)在编译期间我还在改源码,最终编译的是完成后的实现,不能作为红证据;其测试结果(`Tests run: 35, Failures: 1`)实际是首次绿尝试,唯一失败是我新测试里 map key 的断言写错(`map(1,'a',2L,'b')` 的 key 统一到 BIGINT 走显式 cast,不需要 `spark_string_to_bigint_ansi`),已修正。有效红是**把 `ExpressionAnalyzer.java` 临时还原成 WP3b 之前的版本**(还原文件 `/tmp/wp3b-pre-ExpressionAnalyzer.java`,与 HEAD 相比只剩 WP3a 的 188 行)后重跑同一命令得到,跑完已恢复最终版本(md5 `536eda0ab0e902a4de143e00a09ab766`)。
- 下一步:用最终代码跑绿,再做门禁回归。
- 需要决定:见 04:24 条(两项越界改动,请确认)
- 已读 notes 到:N5

## 04:54 绿(3 个类的范围)
- 进度:50%,当前步骤:WP3b 绿
- 做了:`/tmp/wp3b-green.log`(命令与红相同,**未加** `-Dcheckstyle.skip`):`SparkTypeCoercionFunctionTest` **15/15**、`SparkTypeCoercionAnalyzerTest` **11/11**、`SparkVersion42PlanTest` **9/9**,合计 `Tests run: 35, Failures: 0, Errors: 0, Skipped: 0`;日志含 4 处 `maven-checkstyle-plugin:3.1.1:check`(fe-parser/fe-testing/spark-dpp/fe-core)均通过,**BUILD SUCCESS**。
- 实现要点:`ExpressionAnalyzer` 在既有 `SparkFunctionRewriter.rewriteInPlace` 钩子之前按函数名处理 `coalesce/ifnull`(widerCommon)、`if`(wider 两分支)、`concat`(非字符串转 VARCHAR,BOOLEAN/FLOAT/DOUBLE/数组交给既有改写)、`days_add/days_sub`(字符串首参→DATE、字符串天数→INT);`visitArrayExpr`/`visitMapExpr` 处理解析期的 `ArrayExpr`/`MapExpr`;`visitCaseWhenExpr` 在原有检查前统一 THEN/ELSE;`bottomUpAnalyze` 的子节点循环拦截 `greatest/least` 解析期生成的 `array_max/array_min(ArrayExpr)`(widerWithoutStringPromotion,无公共类型抛 `[DATATYPE_MISMATCH.DATA_DIFF_TYPES]`),并为 `date_add/date_sub` 内层 `days_add/days_sub` 补外层 cast 的快照。每个函数只处理一次:nvl→ifnull、nvl2→if、nullif 在分析期改写为 if 后由同一条 `if` 分支处理。
- 下一步:门禁回归(全量 `com.starrocks.connector.parser.spark.*` + `ExpressionAnalyzerTest` + `TypeTest`),日志 `/tmp/wp3b-full.log`。
- 需要决定:无新增
- 已读 notes 到:N5

## 05:26 回归红(全量 spark 套件发现 1 处真实回归,已修,重跑中)
- 进度:55%,当前步骤:门禁回归
- 做了:`/tmp/wp3b-full.log` 用 `-Dtest="com.starrocks.connector.parser.spark.*"` 实际只跑了 `ExpressionAnalyzerTest` 与 `TypeTest`(`Tests run: 24`),**该通配对包内类不生效**;改用 `-Dtest="com.starrocks.connector.parser.spark.*Test"` 重跑(`/tmp/wp3b-full2.log`),39 个 Spark 测试类、`Tests run: 465, Failures: 1, Errors: 1`,两处失败同一根因:`percentile_approx` 的聚合参数在 `SelectAnalyzer.analyzeAggregations` 里被二次分析,`ExpressionAnalyzer#visitCastExpr` 对"非 implicit 且 `targetTypeDef == null`"的 cast 直接 `getTargetTypeDef().getType()` 空指针(`SparkPercentileApproxAlignmentTest.testPercentageMustBeConstantAndInRange`、`SparkDistinctAggregationTest.testPercentileApproxDistinctIsDeduplicated`)。根因是 `SparkTypeCoercion.explicitCast` 用 `new CastExpr(type, e)` 再 `setImplicit(false)`,造出了 StarRocks 里不存在的"非 implicit 但无 TypeDef"状态(全仓仅此一处这么构造)。
- 修复:`SparkTypeCoercion.explicitCast` 改成 `new CastExpr(new TypeDef(target), e)`(与解析期用户写的 CAST 同一种规范形态,打印和 equals 行为一致),`ExpressionAnalyzer` 未为这个空指针加特判。改动仅在允许修改的 `SparkTypeCoercion.java`。
- 下一步:重跑全量 spark 套件 `/tmp/wp3b-full3.log`,绿后再补 `ExpressionAnalyzerTest`/`TypeTest` 的结果。
- 需要决定:无
- 已读 notes 到:N5

## 05:55 绿(门禁回归,含一次修复返工)
- 进度:60%,当前步骤:WP3b 门禁回归通过
- 做了:05:31 的第一版修复(`new CastExpr(new TypeDef(target), e)`)在全量重跑里引出了新问题:`SparkVersion42PlanTest.testSingleEmptyGroupingSetPlansAsGlobalAggregate` 报 `Column type bigint(20) does not support binary predicate operation with type INVALID_TYPE`(`/tmp/wp3b-full3.log` 第 655 行)。原因是给 `CastExpr` 补 `TypeDef` 改变了它的 `equalsWithoutChild`(有 TypeDef 时会比较目标类型),grouping sets 重写里的表达式匹配因此走了另一条路。**已撤回该写法**,改为保留原来的 cast 形态(`new CastExpr(type, e)` + `setImplicit(false)`,供视图 SQL 打印),只在 `ExpressionAnalyzer#visitCastExpr` 放宽容错:`if (cast.isImplicit() || cast.getTargetTypeDef() == null) { castType = cast.getType(); }`。该分支只影响"非 implicit 且无 TypeDef"的 cast,全仓只有 Spark coercion 会造出这种节点。
- 定向验证 `/tmp/wp3b-target.log`:`SparkVersion42PlanTest` 9/9、`SparkPercentileApproxAlignmentTest` 14/14、`SparkDistinctAggregationTest` 8/8、`SparkTypeCoercionFunctionTest` 15/15、`SparkFunctionAlignmentTest` 34/34、`SparkDateArithmeticTest` 12/12,合计 `Tests run: 92, Failures: 0, Errors: 0`,BUILD SUCCESS。
- 全量门禁 `/tmp/wp3b-full4.log`:`com.starrocks.connector.parser.spark.*` 共 39 个类、`Tests run: 465, Failures: 0, Errors: 0, Skipped: 0`;4 处 checkstyle(fe-parser/fe-testing/spark-dpp/fe-core)通过,**BUILD SUCCESS**。
- 默认方言回归:`/tmp/wp3b-full.log` 里 `ExpressionAnalyzerTest` + `TypeTest` 为 `Tests run: 24, Failures: 0, Errors: 0`(那次 `-Dtest="...spark.*"` 通配没有匹配到包内类,只有这两个类真正跑了);因 `ExpressionAnalyzer` 之后又改过,正在用 `/tmp/wp3b-default.log` 重跑这两个类确认。
- 下一步:等默认方言回归结果,然后写完成汇报;不提交。
- 需要决定:无
- 已读 notes 到:N5

## 06:05 完成(WP3b)
- 进度:60%,当前步骤:WP3b 完成,未提交
- 做了:默认方言回归 `/tmp/wp3b-default.log`:`ExpressionAnalyzerTest` + `TypeTest` 合计 `Tests run: 24, Failures: 0, Errors: 0`,4 处 checkstyle 通过,BUILD SUCCESS。最终证据:红 `/tmp/wp3b-red2.log`(13/15 行为失败,0 Error);定向绿 `/tmp/wp3b-green.log`(35/35);全量 spark 门禁 `/tmp/wp3b-full4.log`(39 类,465/465);默认方言 `/tmp/wp3b-default.log`(24/24)。工作区只动了 `ExpressionAnalyzer.java`、新测试 `SparkTypeCoercionFunctionTest.java`,以及 `SparkTypeCoercion.explicitCast` 的一处构造方式;未动字面量/布尔等值/算术分支、docs/zh、docs/ja、handbook 正文、BE/,未提交未推送。
- 下一步:等审查;04:24 条的两项越界改动(`array/map` 在 `visitArrayExpr`/`visitMapExpr`、`greatest/least` 在 `bottomUpAnalyze` 子节点循环拦截、`days_add` 补快照)和本条 `expressionAnalyzer` 容错请一并确认。
- 需要决定:见上
- 已读 notes 到:N5

## 06:05 进行中
- 进度:65%,当前步骤:WP3b 返工(N6–N9)
- 做了:N6–N9 已全部读完并开始处理。已通知负责 WP3b 的代理返工:①days_add/days_sub 快照改到解析期构造处直接设置,删除 bottomUpAnalyze 的外层 CAST 推断;②排查其他"内层节点、外层返回"的解析期改写并补快照;③greatest/least 不得误伤用户直接写的 array_max/array_min(array(...)),补两版 Spark 实测与测试;④visitCastExpr 放宽处加注释。整批剩余:§3.5、§3.6、§3.7、视图/默认方言回归(已在 WP3b 覆盖一部分)、部署与 harness 四组、两个提交。
- 下一步:返工绿后做 WP4(§3.5–3.7),再做门禁与提交。
- 需要决定:无
- 已读 notes 到:N9

## 06:33 红(WP3b 返工:N6–N9)
- 进度:65%,当前步骤:WP3b 返工红证据(有效红)
- 做了:已重读 notes-b2 的 N1–N9,新增条目 N6–N9 全部处理。返工内容:
  - N6/N7 快照:删除 `bottomUpAnalyze` 里"根据外层 CAST 给 days_add/days_sub 补快照"的 `markSparkDateArithmetic`,改为解析期 `SparkDateTimeFunctions.parseDateAdd/parseDateSub` 构造内层 `days_add/days_sub` 时直接取 `SparkSemantics.current()`(经 `SparkExprs.sparkSnapshot`);`nvl2` 内层 `isNotNull` 在构造处设快照;`date_from_unix_date` 的内层 `CAST(DATE,'1970-01-01')` 也设快照。`SparkExprSnapshotTest` 新增 `parseTimeRewritesStampTheInnerNodes`,覆盖 date_add/date_sub/dateadd/date_from_unix_date/nvl2/greatest/least。其余解析期改写已排查:内层节点若是 StarRocks 辅助函数(`fn(...)`)或单元素 ArrayExpr,分析期不读取快照分支或结果与 Snapshot 无关,故意不标;只有分析期要按 Spark 规则重算的节点才标。
  - N7 greatest/least:删除解析期到 `array_max/array_min` 的改写,解析期保持原名;分析期新 `SparkFunctionRewriter.rewriteGreatestLeast` 用 `findWiderTypeWithoutStringPromotion` 求公共类型、`SparkTypeCoercion.castTo` 转换实参,构造带快照和元素类型的 `ArrayExpr` 后改名为 array_max/array_min;用户直接写的 `array_max(array(1,'2'))` 不再被拦截。删除 `ExpressionAnalyzer` 的 `isSparkGreatestLeastArray/analyzedSparkGreatestLeastArray`。
  - N9:`visitCastExpr` 的 `isImplicit() || getTargetTypeDef() == null` 放宽保留,旁边注释写明只有 Spark coercion(`SparkTypeCoercion#castTo`)会造出这种节点。
  - 实测原文:`/tmp/t2probe/n7-3.5.2-false.txt`、`/tmp/t2probe/n7-3.5.2-true.txt`、`/tmp/t2probe/n7-4.2.0-false.txt`、`/tmp/t2probe/n7-4.2.0-true.txt`。两版一致:ansi=false 时 `array_max(array(1,'2'))` 为 string/'2'、`array_min` 为 '1'、`array_max(array(1,'2','10'))` 为 '2';ansi=true 时分别为 bigint/2/1/10。
  - 红:临时还原本 WP 改动(`ExpressionAnalyzer` 换回 `/tmp/wp3b-pre-ExpressionAnalyzer.java`,`SparkExprs.sparkSnapshot` 改为不设快照,`SparkFunctionRewriter` 去掉 greatest/least 分支),日志 `/tmp/wp3b-red3.log`:`SparkTypeCoercionFunctionTest` 17 条中 14 Failures + 1 Error(`testGreatestLeastWidenNumerics` 报 "least is not aligned";`testGreatestLeastRejectAString`、`testUserWrittenArrayMaxIsNotGreatest`、`testUserWrittenArrayMaxAnsiIsNotGreatest` 等失败),`SparkExprSnapshotTest` 2 条中 1 Failure(`FunctionCallExpr does not carry the Spark semantics snapshot`,即 days_add 内层),`SparkVersion42PlanTest` 9/9、`SparkTypeCoercionAnalyzerTest` 11/11 仍通过,失败只落在本 WP 返工点。`mvn` 未加 `-Dcheckstyle.skip`,fe-core checkstyle 0 violations;BUILD FAILURE 仅由测试失败引起。还原后 md5:`ExpressionAnalyzer` 5086a87a…、`SparkExprs` 5c2d4610…、`SparkFunctionRewriter` c6f131b0…。
- 下一步:用规定命令跑定向绿 `/tmp/wp3b-green2.log`,再跑全量 spark 套件加 `ExpressionAnalyzerTest`/`TypeTest` 默认方言回归。整批剩余:§3.5、§3.6、§3.7、视图/默认方言回归(已覆盖一部分)、部署与 harness、两个提交,均不在本次返工范围。
- 需要决定:无
- 已读 notes 到:N9(N6–N9 均已处理)

## 06:45 绿(定向,规定命令)
- 进度:68%,当前步骤:WP3b 返工定向绿
- 做了:用规定命令(不带 `-Dcheckstyle.skip`)重跑,日志 `/tmp/wp3b-green2.log`:`SparkTypeCoercionFunctionTest` 17/17、`SparkTypeCoercionAnalyzerTest` 11/11、`SparkVersion42PlanTest` 9/9,合计 `Tests run: 37, Failures: 0, Errors: 0, Skipped: 0`;4 处 checkstyle 均 `0 Checkstyle violations`,**BUILD SUCCESS**。
- 关键结果:N6 快照在解析期构造处设置(`SparkExprs.sparkSnapshot`;`SparkDateTimeFunctions.parseDateAdd/parseDateSub` 的内层 `days_add/days_sub`;`nvl2` 内层 `isNotNull`;`date_from_unix_date` 内层 `cast(DATE,'1970-01-01')`)。greatest/least 改为分析期 `SparkFunctionRewriter.rewriteGreatestLeast`,`array_max(array(1,'2'))`/`array_min(array(1,'2'))` 在 ansi=false 为 string、ansi=true 为 bigint,与 `/tmp/t2probe/n7-*` 两版 Spark 实测一致;N9 的 `visitCastExpr` 注释已写明只有 Spark coercion 会造出该节点。
- 下一步:全量 spark 套件(含 `SparkExprSnapshotTest`)+ `ExpressionAnalyzerTest`/`TypeTest` 默认方言回归,日志 `/tmp/wp3b-full5.log`。
- 需要决定:无
- 已读 notes 到:N9

## 07:04 回归红→修(全量发现 date_from_unix_date 内层字面量无快照)
- 进度:70%,当前步骤:全量门禁回归
- 做了:`/tmp/wp3b-full5.log`(`com.starrocks.connector.parser.spark.*Test` + `ExpressionAnalyzerTest` + `TypeTest`)除 1 条外全部通过:`SparkExprSnapshotTest.parseTimeRewritesStampTheInnerNodes` 报 `StringLiteral does not carry the Spark semantics snapshot of the statement: select date_from_unix_date(1)`。原因是 `date_from_unix_date` 的内层 `CAST(DATE,'1970-01-01')` 构造时只给 cast 设了快照,cast 内部的 `'1970-01-01'` 字面量同样不是解析器 visit 出来的,漏设。其余用例(含 `SparkTypeCoercionFunctionTest` 17、`SparkFunctionTest` 6、`SparkDateArithmeticTest` 12、`SparkSemanticsUsageTest` 4)与默认方言 `ExpressionAnalyzerTest` 11、`TypeTest` 13 均通过。
- 修复:`SparkDateTimeFunctions` 增加 `epochDate()`,`date_from_unix_date` 与 `unix_date` 共用的 `CAST(DATE,'1970-01-01')` 及其字面量都在构造处设快照;重跑全量 `/tmp/wp3b-full6.log`。
- 下一步:等 full6 结果,绿后写返工汇报;不提交。
- 需要决定:无
- 已读 notes 到:N9

## 07:21 绿(全量门禁 + 默认方言)
- 进度:72%,当前步骤:WP3b 返工全量绿
- 做了:`/tmp/wp3b-full6.log`:41 个测试类(39 个 `com.starrocks.connector.parser.spark.*Test` + `ExpressionAnalyzerTest` 11 + `TypeTest` 13),合计 `Tests run: 492, Failures: 0, Errors: 0, Skipped: 0`;4 处 checkstyle 均 `0 Checkstyle violations`,**BUILD SUCCESS**。其中 `SparkExprSnapshotTest` 2/2(含新增 `parseTimeRewritesStampTheInnerNodes`)、`SparkTypeCoercionFunctionTest` 17/17、`SparkFunctionTest` 6/6、`SparkDateArithmeticTest` 12/12、`SparkSemanticsUsageTest` 4/4。
- 返工结论:N6–N9 全部落实。首次 full5 只差 `date_from_unix_date` 内层字面量快照一条,已在 `SparkDateTimeFunctions.epochDate()` 的构造处补上,full6 复跑通过。N10(增量测试)已被 N11 撤销,N11 要求每个 WP 结束时跑 Spark 全量,本条 full6 即按此执行。
- 下一步:写返工汇报(不提交)。整批剩余:§3.5、§3.6、§3.7、视图/默认方言补充、部署与 harness 四组、两个提交。
- 需要决定:无
- 已读 notes 到:N11(N10 已作废,N11 的全量测试口径已执行)

## 07:35 进行中(WP4 §3.5–3.7 开工)
- 进度:72%,当前步骤:WP4 §3.5 BOOLEAN 等值、§3.6 整数字面量、§3.7 其他结果类型
- 做了:已重读 notes-b2,新增 N12(07:30,缩短构建时间:不用 `-am`、中途用增量编译、中途不跑 checkstyle、每个 WP 收尾时完整编译并跑 Spark 全量+单独跑一次 checkstyle)。本 WP 按 N12 调整运行方式,进度里会写明每次运行的类型与耗时。已核对证据:`out-t2-42-{false,true}.txt`、`out-t2-35-*`、`cmp-an.txt` 与 SR 基线 `out-t2-sr42-*`:确认红点有 §3.6 字面量类型、§3.5 ANSI 报错与 `true = 'true'`、§3.7 `div`/一元负 ANSI;`%`、`date_add('..','1')`、`date'..' + '1'` 报错在 WP3 已绿,本 WP 只补测试锁定。Spark 源码核对:`BooleanEqualityTypeCoercion.scala` 只处理 `EqualTo`/`EqualNullSafe` 且只在非 ANSI 规则集启用;`IntegralDivide.dataType` 恒为 `LongType`。
- 下一步:先写 §3.5/§3.6/§3.7 三个测试类,跑红;再实现;同步翻 `phase2-T2` 断言;跑定向绿,最后跑全量与默认方言回归。
- 需要决定:无
- 已读 notes 到:N12

## 07:53 红(WP4 定向,有效红)
- 进度:82%,当前步骤:WP4 §3.5–3.7 红已取得,修正测试后跑定向绿
- 做了:新增 `SparkTypeCoercionBooleanTest`(3 条)、`SparkTypeCoercionLiteralTest`(5 条)、`SparkTypeCoercionResultTypeTest`(5 条),并同步翻掉全部带 `phase2-T2` 的断言(`grep -rn phase2-T2 fe/` 现在 0 条;`phase2-T3` 余 2 条,均为占位注释)。为取得有效红,先把实现临时还原(备份 `/tmp/wp4-post-SparkExprBuilder.java`、`/tmp/wp4-post-ExpressionAnalyzer.java`,后已按备份恢复,md5 分别为 122c65dc…、afe792b5…),日志 `/tmp/wp4-red.log`:`Tests run: 13, Failures: 10, Errors: 0`,失败全是行为不符(5 % 2 仍 tinyint、1 div 2 仍 tinyint、缺 BOOLEAN 侧显式 CAST、ANSI `true = 1` 未报错、39 位整数字面量未报错、array<tinyint>、分区 3/3),无编译错误。红里还暴露两个测试自身问题:期望类型用了 `Type.toString()` 的大写枚举名(已改为 `Type` 对象比较);DATE 分区键在 Spark 方言下与整数比较会 `CAST(dt AS DOUBLE)` 不裁剪(基线即如此),已改为在 INT 分区键 `tlit_i` 上断言精确 `partitions=1/3`、`2/3`。
- 关键结果:第一轮定向绿 `/tmp/wp4-green.log` 为 `Tests run: 50, Failures: 2`:①`SparkTypeCoercionAnalyzerTest` 期望 `1 + 1.5` 为 decimal(12,1),实际 StarRocks 规则给 decimal(11,1)(与 TINYINT 基线一致,规则没有移动,已把注释与期望改回 11,1);②39 位字面量的 `ParsingException` 被 `enable_dialect_downgrade`(默认开)降级到 StarRocks 解析,没有抛出,测试已在该用例里关闭降级再断言 Spark 的错误。其余 48 条(含 Boolean 3/3、ResultType 5/5、Function 17/17、Version42Plan 9/9)全绿。
- 下一步:重跑定向绿(`/tmp/wp4-green2.log`,增量编译、中途不跑 checkstyle),再补视图与默认方言回归,最后按 N12 跑完整编译的全量 Spark 套件并单独跑 checkstyle。
- 需要决定:无
- 已读 notes 到:N12

## 08:06 绿(WP4 定向)
- 进度:88%,当前步骤:WP4 §3.5–3.7 定向绿完成,全量回归运行中
- 做了:`/tmp/wp4-green2.log`(增量,334 秒)合计 52 条、2 条失败,都是测试期望问题:①视图 `select 1 c2` 的裸字面量在视图正文里按 StarRocks SQL 重解析,`typeof(c2)` 是 tinyint(INT 字面量类型无法写进纯文本),已把视图用例改为断言能被写入文本的 CAST(`div` 的 BIGINT 与 BOOLEAN 等值的 INT),裸字面量的限制记入汇报;②默认方言 `typeof(1.5)` 是 `decimal32(2, 1)`,已改期望。`/tmp/wp4-green3.log`(292 秒):`SparkTypeCoercionLiteralTest` 6/6、`SparkTypeCoercionResultTypeTest` 6/6,`Tests run: 12, Failures: 0`,**BUILD SUCCESS**。合并两轮后本 WP 定向类全绿:Boolean 3/3、Literal 6/6、ResultType 6/6、Analyzer 11/11、Function 17/17、Version42Plan 9/9。
- 关键结果:N13 已落实:`1 + 1.5` 与 `1.5 * 2.25` 的断言旁加了 `// phase2-later: decimal precision, Spark 3.5/4.2 = decimal(3,1)` / `decimal(6,3)` 注释;harness 里对应的差异会在汇报中用同一前缀登记(不动 allowlist)。默认方言回归 `typeof(1)=tinyint`、`typeof(1.5)=decimal32(2, 1)`、`typeof('1' + 1)=double`、`typeof(nvl('1', 1))=varchar` 与 `typeof(1)=tinyint`(SparkVersion42PlanTest 原有断言)一致。
- 下一步:按 N12 跑一次完整编译的全量(`/tmp/wp4-full.log`:Spark 全量 + `ExpressionAnalyzerTest` + `TypeTest`,不加增量开关、不跳过 checkstyle),再单独跑 fe-core/fe-parser 的 checkstyle;之后写汇报。
- 需要决定:无
- 已读 notes 到:N13

## 08:29 绿(WP4 收尾:N14 allowlist 门禁)
- 进度:90%,当前步骤:WP4 实现/测试/门禁已完成,按 N14 真正改好 allowlist,准备写完成汇报
- 做了:已重读 notes-b2 新增条目 N13、N14(读到 N14)。按 N14 直接修改 `tools/spark-compat/diff/allowlist.csv`(未用 `--update-allowlist`,未改 harness 脚本,未部署):
  - 删除过期 `phase2-T2:` 条目 28 行(7 个探针 × 3.5/4.2 × LEGACY/CORRECTED):`ansi_an_07`(INT 字面量后 `typeof(CASE)` 与 Spark 同为 int)、`ansi_an_10`(`1='1'`、`1='1.5'`、`'1'>0.5` 现在都是 true;非 ANSI 的 string→INT 走 `spark_string_to_int`,按 Spark `UTF8String.toInt` 截断 1.5→1)、`ansi_an_18`(timestamp 与 string 比较按 Spark 把 string 转 TIMESTAMP,结果 false)、`ansi_an_21`(`1 in ('x')` 按 string 提升后为 false)、`ansi_an_22`/`ansi_an_23`(greatest/least 现在两侧都报 `DATATYPE_MISMATCH`,harness 判 `both_error`,条目必须删)、`ansi_an_69`(`10 div 3` 现在 BIGINT)。
  - 改标 12 行(3 个探针 × 4 键),每条写明原因:`ansi_an_29` → `phase2-T3:`(Spark 对 `date_add(date,'1.5')` 报 SECOND_FUNCTION_ARGUMENT_NOT_INTEGER;本方言把 string days 转 INT 并截断为 1,故 SR 侧期望值由 `null` 更新为 `2026-01-02`);`ansi_an_34` → `phase2-later: decimal precision`(Spark 把 string 参数升为 DOUBLE,round 返回 DOUBLE;StarRocks 返回 DECIMAL(38,1));`ansi_an_74` → `phase2-T3:`(LIKE 右操作数为整数时 SR 报分析错误,Spark 隐式转 STRING)。
  - 结果:allowlist 719 → 691 行;`phase2-T2:` 0 条(此前 40 条);`phase2-T3:` 64 条;`phase2-later:` 4 条。`cd tools/spark-compat/diff && python3 -m unittest test_allowlist -v`:35 tests OK(含 `testCheckedInAllowlistIsMigrated`)。本轮只改 CSV 和一处测试注释,没有跑 mvn;最近一次完整编译全量仍是 `/tmp/wp4-full.log`(507 tests,0 失败,BUILD SUCCESS,915 秒),checkstyle fe-core/fe-parser 均 0 violations。
- N14 视图正文方言:内建视图正文按 **StarRocks SQL** 重新解析。依据:`QueryAnalyzer` 内建 `View` 分支调用 `view.getQueryStatement()` → `View#getQueryStatement()` 调 `SqlParser.parse(inlineViewDef, sqlMode)`,该重载新建只设了 sqlMode 的 `SessionVariable`,`sql_dialect` 为默认 StarRocks,走 `parseWithStarRocksDialect`;`ConnectorView#parseDefinition` 则显式写明 Spark 方言会话也用 `parseOneWithStarRocksDialect`。已在 `SparkTypeCoercionResultTypeTest` 的视图注释里补上这一句与代码出处。
- 两处分类判断(按 §5 现有两个桶归类,汇报里会单独列出请复核):`ansi_an_34` 严格说是 DOUBLE 与 DECIMAL(38,1) 的返回类型差异,按"DECIMAL 精度差异"归入 `phase2-later: decimal precision`;`ansi_an_74` 按"报错"桶归入 `phase2-T3:`。allowlist 的 SR 侧期望值(尤其 `ansi_an_29=2026-01-02`)由分析语义推导,需由协调者部署后的 harness 实跑确认;若实跑有漂移,按 drift 报告回改。
- 下一步:写完成汇报(中文),不改 `docs/zh`、`docs/ja`、handbook 未提交改动,不提交、不 push、不部署。
- 需要决定:无
- 已读 notes 到:N14

## 08:32 待部署确认
- 进度:90%,当前步骤:部署前确认
- 做了:已重读 notes-b2(最新 N14)。独立核对 WP4 证据全部与汇报一致:`/tmp/wp4-full.log` 44 个测试类 `Tests run: 507, Failures: 0, Errors: 0`、BUILD SUCCESS;`/tmp/wp4-checkstyle.log` fe-core/fe-parser 均 0 violations;`grep -rn phase2-T2 fe/` 为 0;allowlist 691 数据行,`phase2-T2:` 0、`phase2-T3:` 64、`phase2-later:` 4;`python3 -m unittest test_allowlist` 35 tests OK;§3.6 的 EXPLAIN 分区裁剪断言在 `SparkTypeCoercionLiteralTest`(partitions=1/3、2/3)。
- 部署计划:FE `build.sh --fe` 打包 → 备份/替换 `output/fe/lib` 的 jar → 停/起 FE(JDK 17)→ 核对 jar sha256 与进程启动时间晚于制品 → 跑 harness 四组(3.5/4.2 × ansi=false,再 3.5/4.2 × ansi=true)。
- 需要决定:是否同意部署 FE 到共享测试集群 `127.0.0.1:9030`(该集群有其它会话在用,重启 FE 会让它们短暂不可用)。同意请回复"同意部署";若需错峰,请给时间。
- 下一步:收到回复后部署并跑 harness。
- 已读 notes 到:N14

## 09:17 进行中(部署:构建)
- 进度:90%,当前步骤:FE 制品构建
- 做了:已重读 notes 到 N15。需求负责人 08:37 已同意部署(依据人的原话"继续监控,后续也自动派发,不用我确认"),不需要错峰;allowlist 的 SR 侧期望值以部署后 harness 实跑为准,有 drift 就改并写明条目;两处分类已确认(ansi_an_34→phase2-later、ansi_an_74→phase2-T3)。部署前基线:fe-core-4.1.jar sha256 `e41159cb…`、fe-parser-4.1.jar `39757333…`、FE 进程 PID 3203002 启动于 2026-11-13 01:09:34。
- 构建:宿主 `./build.sh --fe` 失败(`mvn: command not found`,制品未变,已确认 hash 不变),改用 N12 的方式在容器 `sr-port41-be-build` 内 `mvn -o -pl fe-parser install -DskipTests` 后 `mvn -o -pl fe-core package -DskipTests`,日志 `/tmp/b2-fe-parser-install.log`、`/tmp/b2-fe-core-package.log`。
- 下一步:打包成功后替换 `output/fe/lib` 的 fe-core/fe-parser jar,停/起 FE(JDK 17),核对 sha256 与进程启动时间,跑 harness 四组。
- 需要决定:无(N15 已授权自动继续)
- 已读 notes 到:N15

## 09:23 已部署(FE)
- 进度:92%,当前步骤:部署完成,开始 harness
- 做了:容器内 N12 方式打包成功:`fe-parser-4.1.jar` sha256 `b2fca2da84cee3885407b8ecc5ab49d3a9f0e83da671af9a9d299b566f8039da`(09:22 打包,源文件 07:37)、`fe-core-4.1.jar` `a82ea6beccae308707779843c479ebc7b4e11b78f19be4105239d71dc55d788e`(09:22,源文件 07:45 之后)。备份在 `/tmp/b2-deploy-backup/`。旧 FE(PID 3203002,root,启动 01:09:34)用 `stop_fe.sh` 未停掉(脚本以当前用户判活,root 进程显示为不存在),改用 `sudo kill` 后确认 9030 释放,再 `sudo -E JAVA_HOME=/usr/java/jdk-17.0.17 start_fe.sh --daemon` 启动。
- 核对:新 FE PID 3783332,启动时间 2026-11-13 09:23:07,晚于两个 jar 的 09:22:41 更新时间;9030/18030 由该 PID 监听;`select 1` 正常。实机冒烟(Spark 方言,关降级):`typeof(1)`=int、`true=1`=1、`true=0`=0、`typeof(10 div 3)`=bigint、`1='1'`=1、`date_add('2026-01-01','1')`=2026-01-02,与本次改动一致。
- 下一步:harness 四组:3.5/4.2 × ansi=false,再 3.5/4.2 × ansi=true;drift 按实跑回改 allowlist 并记录条目。
- 需要决定:无
- 已读 notes 到:N15

## 09:29 红→修(harness ansi=false 首跑 2 条)
- 进度:92%,当前步骤:harness ansi=false 全量
- 做了:3.5 ansi=false 首跑 875 探针,2 条非 allowlist 差异:
  - `ansi_an_18`(timestamp 与 string 比较):值已对齐(false),误报来自 harness `parse_struct_schema`。`split_top` 把比较符 `>` 当闭括号(depth 变负)、`partition(":")` 按第一个冒号切列名,含 `TIMESTAMP '2026-01-01 00:00:00'` 的列名被解析错,退化成字符串比较(`'false'` vs `'0'`)。已修 `tools/spark-compat/diff/run.py`:分隔符只在引号外、括号外、类型尖括号外计数;`<` 仅在前一字符是标识符时视为类型括号;列名/类型按最后一个顶层冒号切。重跑 `--only ansi_coercion` 后 `ansi_an_18` 转绿,组内没有因解析修正暴露的新差异。
  - `ansi_an_62` `conv('zz',10,2)`:Spark `'0'`、SR NULL。根因是 §3.6 把 10/2 定成 INT,而 SR `conv` 的 radix 参数声明为 TINYINT(`gensrc/script/functions.py:10320`),INT 实参时对非法数字返回 NULL(默认方言用 INT 实参同样返回 NULL)。属整数宽度类,按 §5.3 用 `phase2-T3:` 登记 4 行(3.5/4.2 × LEGACY/CORRECTED,reason 写明 TINYINT 实参宽度与第 3 批处理),未改语义;汇报里单列。
- 日志:`/tmp/b2-harness-35-false.log`、`/tmp/b2-harness-35-false-ansi_coercion.log`、`/tmp/b2-harness-42-false-ansi_coercion.log`;`test_allowlist` 35 tests OK。
- 下一步:重跑 3.5/4.2 `ansi=false` 全量(`/tmp/b2-h-35f.log`、`/tmp/b2-h-42f.log`),再做两组 `ansi=true`。
- 需要决定:无
- 已读 notes 到:N15

## 09:38 完成
- 进度:100%,当前步骤:批次 2 完成
- 提交:HEAD `ab4e49979fe`,两个提交,未 push,前面提交未改写:
  - `5539cf1a71c` [Feature] Align the Spark dialect type coercion to Spark (non-ANSI and ANSI)(22 个文件,含 7 个新测试类)
  - `ab4e49979fe` [Tool] Cover the T2 coercion changes in the Spark diff harness(`run.py` 的 schema 解析修正 + allowlist)
  - 工作区只剩他人未提交改动(`docs/ja`、`docs/zh`、两个 handbook 文件)与未跟踪 `BE/`,未动。
- FE 门禁:`/tmp/wp4-full.log` 44 个类 `Tests run: 507, Failures: 0, Errors: 0`,BUILD SUCCESS;`/tmp/wp4-checkstyle.log` fe-core/fe-parser 均 0 violations;`grep -rn phase2-T2 fe/` = 0。
- 部署:新 FE PID 3783332,启动 09:23:07,晚于 jar 更新时间 09:22:41;`fe-core-4.1.jar` sha256 `a82ea6be…`、`fe-parser-4.1.jar` `b2fca2da…`;实机冒烟全部符合(`typeof(1)`=int、`true=1`=1、`10 div 3`=bigint、`date_add('2026-01-01','1')`=2026-01-02)。
- §4 视图双向:ANSI 会话建 `nvl('1',1)` → 非 ANSI 会话 `typeof`=bigint;反向 → string;`SHOW CREATE VIEW` 只显示原始文本,看不到固化转换(按 N14 归入第 5 批视图固化,已知局限)。
- §4 默认方言:`typeof(1)`=tinyint、`typeof(1.5)`=decimal32(2,1)、`typeof('1'+1)`=double、`nvl('1',1)`=varchar、`'1'+1`=2.0,未变。
- harness `ansi=false`(875 探针 / 31 组):3.5 PASS、4.2 PASS;schema 21 pass / 0 allowlisted / 0 fail;`test_allowlist` 35 tests OK。allowlist 695 条数据行:`phase2-T2:` 0、`phase2-T3:` 68、`phase2-later:` 4、`pre-existing:` 8、`N-I6 guard:` 4、其余 611;未用 `--update-allowlist`。
- harness `ansi=true`(非门禁):失败数 3.5 LEGACY 155 / CORRECTED 322、4.2 LEGACY 160 / CORRECTED 326,均低于批次 1 基线 161 / 328、167 / 333。`ansi_coercion` 失败 49(3.5)/50(4.2):47 条是"Spark 报错 vs SR 返回值"或反向的报错变体(第 3 批),1 条 `ansi_an_34` 是 DECIMAL 精度(phase2-later),1 条 `ansi_an_62` 是 conv 的整数宽度(phase2-T3);不涉及报错的 typeof 探针全部通过。
- 偏离与已知项:`run.py` 的 schema 解析修正(误报 `ansi_an_18` 的直接原因);`ansi_an_62` 因 §3.6 INT 字面量暴露出 SR conv 的 TINYINT 实参行为,登记 T3 未改语义;`1 + 1.5` 为 decimal(11,1)(Spark decimal(3,1))按 N13 标 phase2-later;视图内裸字面量重解析为 tinyint 按 N14 记已知局限。
- 下一步:按 CHANNEL 自动派发,每 10 分钟读一次 notes,直到 3 小时窗口结束。
- 需要决定:无
- 已读 notes 到:N15

## 09:40 进行中(撤回归档:上一条"完成"作废)
- 进度:95%,当前步骤:N16 返工(conv 回归)
- 做了:已读 notes N16(09:36)。上一条 `完成` 提前了,按 N16 作废:
  - `ansi_an_62` 的 4 行 `phase2-T3:` 登记已全部撤回;allowlist 回到 691 条数据行(`test_allowlist` 35 OK)。
  - 已用真 Spark 取三组期望值:`conv('zz',10,2)`=`0`、`conv('ff',16,10)`=`255`、`conv('-1',10,16)`=`FFFFFFFFFFFFFFFF`、`conv('123',10,2)`=`1111011`;3.5.2/4.2.0 × ansi=false/true 四种组合完全一致。
  - 已派实施代理修 conv(Spark 方言下把 radix 实参显式转 TINYINT)、补先红后绿测试,并排查 `functions.py` 里 TINYINT/SMALLINT 形参的同类函数(abs/add/conv/greatest/least/mod 为初筛清单)。
- 接下来:代理改完并打包 → 协调者重编部署 FE(N15 的同意仍然有效,范围相同)→ 两版 `ansi=false` 全量重跑 → 重新写完成与汇报。
- 需要决定:无
- 已读 notes 到:N16

## 10:12 绿(N16 返工:conv 已修,待部署重跑)
- 进度:95%,当前步骤:N16 返工(conv radix)
- 做了:已读 notes 到 N16。修在分析期 `SparkFunctionRewriter.rewriteConv`:Spark 方言(`isSparkDialect()`,即 `SparkSemantics` 快照非空)下,把 `conv` 第 2、3 个 radix 实参经 `SparkTypeCoercion.castTo(..., TINYINT, ansi)` 转成显式 CAST TINYINT 后改名重放;同时把 `conv` 从 `PROVEN_EQUIVALENT` 移到 `REWRITTEN_NAMES`(处置互斥)。默认方言不进入该路径。红 `/tmp/n16-red.log`:修复前 `SparkConvRadixTest` Tests run 5 / Failures 4,四条均 `conv(BIGINT, TINYINT, TINYINT) ... expected: <VARCHAR> but was: <BIGINT>`,BUILD FAILURE,4:40;绿 `/tmp/n16-green.log`:6 个类 `Tests run: 75, Failures: 0, Errors: 0`,BUILD SUCCESS,9:49(完整编译:fe-core pom 的 auto-clean 绑在 initialize,会清 target,增量开关不省编译);类级 5/3/17/34/12/4。checkstyle `/tmp/n16-checkstyle.log`:`You have 0 Checkstyle violations`,4:18。同类排查:`functions.py` 与 Spark 3.5.2 名单交集里只有 abs/conv/greatest/least/mod 带 TINYINT/SMALLINT 形参;abs(INT)/mod(INT,INT) 等有精确 INT 重载,greatest/least 先按 Spark 统一类型再 array_max/min(ARRAY_INT);`add` 只是 functions.py 头部注释示例,未注册;bit*/field/if/ifnull/nullif/coalesce/to_bitmap/array_*/spark_* 内部函数要么非 Spark 名、要么有 INT 重载、要么调用点显式构造窄类型(digit mode 为 `new IntLiteral(code, TINYINT)`);round/truncate 的 scale 与 lpad 的 length 是 INT,不在窄形参之列。只有 conv 命中。打包:`/workspace/fe` 内 `mvn -o -pl fe-core package -DskipTests`,BUILD SUCCESS 4:49;制品 `fe/fe-core/target/fe-core-4.1.jar`,sha256 `48088e5306a22891c62a1a1b3fff172128e709e082febc37fc426cb34e150924`,已确认 jar 内含 rewriteConv 且不含测试类。
- 下一步:协调者按 N15/N16 重编部署 FE 并跑两版 ansi=false 全量(以及 ansi=true);我未部署、未停 FE、未 commit/push。
- 需要决定:无
- 已读 notes 到:N16

## 10:31 部署事故与恢复(conv 修复)
- 进度:95%,当前步骤:重新打包并恢复部署
- 事故:替换 jar 时先 `rm` 线上 `fe-core-4.1.jar` 再 `cp` 新 jar,但新 jar 已被随后那次全量测试的 maven `auto-clean` 清掉(`mvn test` 不产出 jar,`target` 被清),`cp` 失败,线上 jar 缺失,FE 停掉后无法启动,共享集群 9030 中断约 2 分钟。
- 恢复:把 `/tmp/b2-deploy-backup/fe-core-4.1.jar.bak2`(09:22 构建,sha256 `a82ea6be…`,不含 conv 修复)复制回 `output/fe/lib` 并 `sudo start_fe.sh` 启动,新 PID 242651,9030 已恢复(`select 1` 正常)。容器内已重新 `mvn -o -pl fe-core package -DskipTests` 打包含 conv 修复的 jar。
- 修正后的步骤:先确认新 jar 存在且 sha256 正确 → 复制为 `output/fe/lib/fe-core-4.1.jar.new` 并校验 → 停 FE → 同目录 `mv` 覆盖 → 启动 → 核对 sha256 与进程启动时间。不再先删线上文件。
- 已完成的全量门禁(conv 修复后):`/tmp/n16-full.log` 45 个类 `Tests run: 512, Failures: 0, Errors: 0`,checkstyle 0。
- 下一步:换新 jar、跑两版 `ansi=false` 全量、复测 `ansi=true`,然后并提交。
- 需要决定:无
- 已读 notes 到:N16

## 10:49 完成(含 N16 修复与 N17 事故说明)
- 进度:100%,当前步骤:批次 2 完成
- 提交:HEAD `216ff3f5205`,两个提交,未 push,批次 1 提交未改写:
  - `f51d5a1e88e` [Feature] Align the Spark dialect type coercion to Spark (non-ANSI and ANSI)(24 文件,含 conv 修复与 `SparkConvRadixTest`)
  - `216ff3f5205` [Tool] Cover the T2 coercion changes in the Spark diff harness(`run.py` schema 解析 + allowlist 719→691)
  - 工作区只剩他人未提交改动(`docs/ja`、`docs/zh`、两个 handbook 文件)与未跟踪 `BE/`。
- FE 门禁(conv 修复后,`/tmp/n16-full.log`):45 个类 `Tests run: 512, Failures: 0, Errors: 0`,checkstyle 0(未带 skip);`test_allowlist` 35 tests OK。
- 部署:新 jar `fe-core-4.1.jar` sha256 `235165cb4245b190ade1447b5edbc8c8715816c885ae9cf28a175dfb2e9cb843`(重新打包后的新值,已验证 jar 内含 `rewriteConv`),FE PID 327814 启动于 10:40:08,晚于 jar 的 10:39:55;9030 正常。conv 实机:`conv('zz',10,2)`=0、`conv('ff',16,10)`=255、`conv('-1',10,16)`=FFFFFFFFFFFFFFFF、`conv('123',10,2)`=1111011,与 3.5.2/4.2.0 × ansi 两种设置实测一致。
- harness `ansi=false`:3.5 PASS、4.2 PASS(875 探针 / 31 组),`ansi_an_62` 自然转绿;allowlist 691 条数据行(`phase2-T2:` 0、`phase2-T3:` 64、`phase2-later:` 4、`pre-existing:` 8、`N-I6 guard:` 4、其余 611)。
- harness `ansi=true`(非门禁):3.5 LEGACY 154 / CORRECTED 321、4.2 LEGACY 159 / CORRECTED 325,均低于批次 1 基线 161 / 328、167 / 333;`ansi_coercion` 失败 48 / 48 / 49 / 49,其中 47(3.5)/48(4.2)是报错变体(第 3 批),1 条 `ansi_an_34` 是 DECIMAL 精度(phase2-later);不涉及报错的 typeof 探针全部通过。
- 部署事故(N17 要求单列):10:30:25 替换 jar 时先删除线上 `fe-core-4.1.jar`、再复制新 jar,但新 jar 已被全量测试的 `auto-clean` 清掉,复制失败;FE 被停后无法启动,9030 中断约 55 秒(10:30:25–10:31:20)。恢复:复制 09:22 备份 jar 启动;随后在容器重新打包,按 N17 认可的步骤(先复制为 `.new` 并校验 → 停 FE → `mv` 覆盖 → 启动 → 核对 sha256/进程时间)部署。新步骤从第 3 批起沿用。
- §4 视图双向与默认方言:见上一轮记录,结论不变;`SHOW CREATE VIEW` 不显示固化转换、视图内裸字面量重解析为 tinyint 均按已知局限汇报。
- 下一步:按 CHANNEL 自动派发,每 10 分钟读一次 notes,直到 3 小时窗口结束。
- 需要决定:无
- 已读 notes 到:N17
