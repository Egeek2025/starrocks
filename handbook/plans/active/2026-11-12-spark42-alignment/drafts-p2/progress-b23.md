# 第 23 批进度(只在末尾追加)

## 2026-12-16 11:18 开始
- 状态:进行中
- 进度百分比:5%
- 当前步骤:第 1 步 同步(cycle.sh sync)
- 做了:读 notes-b23 N1、batch23-views.md、audit-b23.md 第 9、10 节;核对工作树里审计代理留下的改动齐全:32 个已跟踪文件改动 + 新文件 SparkViewDefinition.java、SparkViewAliases.java、SparkErrorText.java、SparkViewReadBackTest.java、SparkSetOperationOrderByTest.java、test_spark_b23_views/T、test_multi_distinct_const/T、b23/ 三个 sql、plan-audit/toggle-fixes-u.py;基线 acc7e6385fa
- 下一步:sync 后跑 FE 单测(b23-green)
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-16 11:23 暂停(STOP)
- 状态:暂停(STOP),等需求负责人判断
- 进度百分比:20%,当前步骤:第 2 步 FE 单测(日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-b23-green.log,rc=1)
- 做了:同步 OK(139 文件);按第 2 步跑 32 个类,529 例:Failures 2,Errors 30。失败原文如下(未改任何代码、断言或 R):
```
Failures: 
  SparkViewReadBackTest.testGeneratedAliasesAreRejected:264 with c as (select tc + 1 from tall) select * from c ==> Expected com.starrocks.sql.common.StarRocksPlannerException to be thrown, but nothing was thrown.
  DistinctAggTest.testDistinctArrayAggOnConstantSubqueryColumns:152->PlanTestNoneDBBase.assertContains:116 PLAN FRAGMENT 0
Errors: 
  SparkAnsiReuseAcrossSessionsTest.testAnsiViewConjunctsStayGroupedInLegacyAndStarRocksSessions:368->createView:258 » Semantic Getting analyzing error. Detail message: [CREATE_PERMANENT_VIEW_WITHOUT_ALIAS] Not allowed to create the permanent view `spark_catalog`.`test`.`spark_r6_where_view` without explicitly assigning an alias for the expression "v1"..
  SparkAnsiViewFreezeTest.testAnsiViewKeepsItsAnsiTypeInference:134->createView:75 » [CREATE_PERMANENT_VIEW_WITHOUT_ALIAS] ... `v5b_nvl_ansi` ... expression "id".
  SparkAnsiViewFreezeTest.testAnsiViewStaysAnsiInALegacySession:111->createView:75 » `v5b2_legacy_session` expression "id".
  SparkAnsiViewFreezeTest.testAnsiViewStaysAnsiInTheNativeDialect:124->createView:75 » `v5b2_native_session` expression "id".
  SparkAnsiViewFreezeTest.testAnsiViewStoresTheAnsiRewrite:102->createView:75 » `v5b2_ansi` expression "id".
  SparkAnsiViewFreezeTest.testLegacyViewColumnKeepsTheFoldedCastTypeInAnAnsiSession:171->createView:75 » `v5b_cast_type` expression "id".
  SparkAnsiViewFreezeTest.testLegacyViewKeepsItsLegacyTypeInference:144->createView:75 » `v5b_nvl_legacy` expression "id".
  SparkAnsiViewFreezeTest.testLegacyViewKeepsTheLenientCastInAnAnsiSession:156->createView:75 » `v5b_cast_legacy` expression "id".
  SparkB16LeftoversTest.testViewKeepsOrdinalsAndIntegerArguments:454->viewDefinition:514 » `b16_ordinals` expression "tc".
  SparkCurrentLikeTest.testViewOfTheColumnKeepsTheColumn:287->createView:94 » `v_cl_column` expression "current_date".
  SparkNativeDecimalAggregateTest.testViewStoresTheNativeFormAndKeepsTheSparkTypes:425->createView:418 » `v_b6_sum_avg` expression "k".
  SparkPinnedReturnTypeViewTest.testAnsiViewKeepsThePinnedTypes:222->assertViewKeepsThePinnedTypes:173->createView:115 » `v_b7_pinned_ansi` expression "k".
  SparkPinnedReturnTypeViewTest.testLegacyViewKeepsThePinnedTypes:217->assertViewKeepsThePinnedTypes:173->createView:115 » `v_b7_pinned_legacy` expression "k".
  SparkRoundingFunctionTest.testAnsiViewKeepsTheSparkTypes:529->assertViewKeepsTheTypes:444->createView:416 » `v_b9_ansi` expression "k".
  SparkRoundingFunctionTest.testFloatRoundingKeepsItsTypeInAView:505->createView:416 » `v_b9_float` expression "k".
  SparkRoundingFunctionTest.testLegacyViewKeepsTheSparkTypes:524->assertViewKeepsTheTypes:444->createView:416 » `v_b9_legacy` expression "k".
  SparkStatementDdlTest.testCreateViewAnalyze:220->SparkTestBase.analyzeSuccess:119 » `spark_ddl_v3` expression "v1".
  SparkStoredArrayAccessTest.testViewKeepsTheSparkArrayAccesses:166 » `v_p02_arr_legacy` expression "c0".
  SparkViewReadBackTest.testACapturedBodyIsStaleWhenTheSparkDefinitionChanges:234->createSparkView:66 » `vb23_key` expression "tc".
  SparkViewReadBackTest.testFloatingKeysAreNormalizedInTheView:136->createSparkView:66 » `vb23_group` expression "tf".
  SparkViewReadBackTest.testNestedViews:173->createSparkView:66 » `vb23_inner` expression "tf".
  SparkViewReadBackTest.testTheAlterViewLogCarriesTheDefinition:206->createSparkView:66 » `vb23_alter` expression "tc".
  SparkViewReadBackTest.testTheBodyResolvesNamesWithoutCase:166->createSparkView:66 » `vb23_case` expression "TC".
  SparkViewReadBackTest.testTheDefinitionSurvivesTheImage:188->createSparkView:66 » `vb23_image` expression "tf".
  SparkViewReadBackTest.testTheViewStoresItsSparkDefinition:98->createSparkView:66 » `vb23_def` expression "tc".
  SparkViewReadBackTest.testUnqualifiedNamesAreTheDatabaseOfTheView:157->createSparkView:66 » `vb23_names` expression "tc".
  SparkViewStoredTypeTest.testAnsiViewHasTheSparkTypesOfTheExpectedFile:242->assertViewKeepsTheTypes:208->createView:143 » `v_b8_ansi` expression "k".
  SparkViewStoredTypeTest.testAnsiViewKeepsTheTypesOfTheImplicitCasts:252->assertViewKeepsTheTypes:208->createView:143 » `v_b8_more_ansi` expression "k".
  SparkViewStoredTypeTest.testLegacyViewHasTheSparkTypesOfTheExpectedFile:237->assertViewKeepsTheTypes:208->createView:143 » `v_b8_legacy` expression "k".
  SparkViewStoredTypeTest.testLegacyViewKeepsTheTypesOfTheImplicitCasts:247->assertViewKeepsTheTypes:208->createView:143 » `v_b8_more_legacy` expression "k".
Tests run: 529, Failures: 2, Errors: 30, Skipped: 0
BUILD FAILURE
```
- 判断(只陈述事实,等负责人定):
  1. 30 个 Error 全是自动别名检查把**裸列引用**判成"自动别名"。按 9.2 的规则,列引用不算自动别名;这些用例的第一列都是 `id`/`tc`/`k`/`c0`/`TC`/`tf`/`v1`/`current_date` 这类裸列。例:`select tc, typeof(nvl('a', 1)) t from tall` 报 expression "tc";`select id, case when a <> 0 then 10 div a + 1 end c1, ...` 报 "id"。这与 9.2 规则和 SparkViewAliases 自己的注释矛盾,倾向是 `generatesAlias`/`SparkViewAliases` 的缺陷,不是既有用例该改。
  2. `testGeneratedAliasesAreRejected` 的 CTE 例(`with c as (select tc + 1 from tall) select * from c`)没被拒(应报 "(tc + 1)"),与 9.2"标记经 CTE 传递"不符,倾向同类缺陷。
  3. `DistinctAggTest.testDistinctArrayAggOnConstantSubqueryColumns` 断言计划里不应有 `array_agg_distinct`;U3 改写后两个 DISTINCT array_agg 会被换掉,可能是预期变化(用例归负责人改),但需负责人确认改写在这里是否正确。
- 下一步:等 notes-b23 回复(整改/同意改断言);未继续 checkstyle/构建
- 需要决定:上述 1、2 是否按缺陷修(改代码由负责人侧);3 的用例断言是否由负责人改
- 已读 notes 到:N1

## 2026-12-16 11:29 读 N2
- 状态:暂停(STOP)未变
- 进度百分比:20%,当前步骤:等第 2 步 FE 单测失败的整改决定
- 做了:读 N2:会话变量 `spark_allow_auto_generated_alias_for_view` 保留(默认关),harness 建视图前打开;基线以实际 HEAD `303a4c7de15` 为准(差两个 notes 文档提交,不影响代码)。照 N1 继续,无需改动
- 下一步:仍等 notes-b23 对 FE 单测 32 个失败(自动别名误判裸列 + CTE 传递 + DistinctAggTest 断言)的判断;未继续 checkstyle/构建
- 需要决定:同上一条
- 已读 notes 到:N2

## 2026-12-16 11:34 读 N3
- 状态:暂停(STOP)未变,等审计代理修
- 进度百分比:20%,当前步骤:等 N4 的重跑指令(在那之前不 sync)
- 做了:读 N3:第 1、2 条(裸列误判自动别名、CTE 传递漏判)确认为代码缺陷,审计代理修,现有用例不改;第 3 条 `DistinctAggTest` 由审计代理查本意,改写对就改断言,不对就修 U3。N4 会写明从哪一步重跑;在那之前不要 sync
- 下一步:等 notes-b23 的 N4;不跑 sync、单测或构建
- 需要决定:无(等 N4)
- 已读 notes 到:N3

## 2026-12-16 11:44 读 N4,从第 1 步重跑
- 状态:进行中
- 进度百分比:25%,当前步骤:第 1 步同步(重跑)
- 做了:读 N4 与 audit 9.8/10.1:①裸列误判已改为 `primary()` 并覆盖 current_date/列清单/select *,新增 testColumnsAndRenamedCtesAreNotGeneratedAliases;②CTE 显式列名用 `hasColumnNamesOfItsOwn` 区分;③DistinctAggTest 是预期计划变化,断言已改,并已在 U3 红用例清单加一条。改动只在审计代理工作树(SparkRelationBuilder、SparkViewAliases、SparkViewReadBackTest、DistinctAggTest、toggle-fixes-u.py),未编译
- 下一步:sync 后按第 2 步重跑 FE 单测(期望 530 全过),再第 3→8 步
- 需要决定:无
- 已读 notes 到:N4

## 2026-12-16 11:50 第 2 步 FE 单测绿
- 状态:进行中
- 进度百分比:35%,当前步骤:第 3 步 逐项撤改 U1–U8
- 做了:重跑 FE 单测(b23-green2):Tests run: 530, Failures: 0, Errors: 0, Skipped: 0;BUILD SUCCESS(日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-b23-green2.log)
- 下一步:按第 3 步逐项撤改 U1–U8,每轮要 RED 且 REVERT OK
- 需要决定:无
- 已读 notes 到:N4

## 2026-12-16 12:09 暂停(STOP):U7 撤改后仍是绿的
- 状态:暂停(STOP),等需求负责人
- 进度百分比:45%,当前步骤:第 3 步撤改(U1–U6 通过,U7 未变红,U8 未跑)
- 做了:逐项撤改结果(原文):
```
U1: SparkSetOperationOrderByTest.testTheOrderByOfASetOperationKeepsTheRewrite:68 » Semantic ... slot type shouldn't be invalid. -> RED, REVERT OK
U2: SparkSetOperationOrderByTest.testRollupCubeAndGroupingSetsKeysKeepTheRewrite:87 » 'spark_divide(...)' must be an aggregate expression or appear in GROUP BY clause. -> RED, REVERT OK
U3: DistinctAggGuardTest.testDefaultDialectDeduplicatesSeveralDistinctCallsOfTheSinglePhase:51 与 testSparkDialectDeduplicatesSeveralDistinctCallsOfTheSinglePhase:44 -> RED, REVERT OK
U4: SparkViewReadBackTest 4 Failures + 1 Error(spark_normalize_floating 缺失、BIGINT/INT、镜像往返、vb23_sum_distinct 解析失败) -> RED, REVERT OK
U5: SparkViewReadBackTest.testColumnsAndRenamedCtesAreNotGeneratedAliases:307 与 testGeneratedAliasesAreRejected:264 -> RED, REVERT OK
U6: SparkViewReadBackTest.testErrorsPrintTheColumnAsSparkDoes:315 » Cannot resolve "`t18v`.`b` + 1" ... -> RED, REVERT OK
U7: fe-ut revert rc=0
  Tests run: 14, Failures: 0, Errors: 0, Skipped: 0 ... SparkViewReadBackTest
  BUILD SUCCESS
  NOT RED  SparkViewReadBackTest
  SYNC OK
  STOP: 有类在撤改后没有变红
U8: 未跑(for 循环在 U7 后 break)
```
- 判断(只陈述观察到的事实):`testABackQuoteInAColumnNameIsEscaped` 用的是 `create view vb23_quote as select 1 as `a``b``(`select * from vb23_quote`),别名打印走 `AST2SQLVisitor` 第 258/286 行的 `ParseUtil.backquote(...)`,不走 U7 撤的 `quote()`(第 130 行;用于表名/视图列清单),所以撤掉 U7 该用例不会红。按 audit 9.5 的预期,红用例需要覆盖到 `quote()` 的路径(如视图列清单或表名带反引号)
- 下一步:等 notes-b23 的整改/放行;未继续 checkstyle、构建
- 需要决定:U7 的红用例怎么补(负责人侧),以及 U8 是否现在单跑
- 已读 notes 到:N4

## 2026-12-16 12:39 读 N5:补 U7 用例,继续第 3、4 步
- 状态:进行中
- 进度百分比:50%,当前步骤:sync 后单跑 SparkViewReadBackTest(绿)→ revert U7(红)→ revert U8 → 第 4 步 checkstyle+构建 b23fix
- 做了:读 N5:测试没覆盖到(外层 select * 打印星号,未走 quote());负责人已改 testABackQuoteInAColumnNameIsEscaped,新增三个会打印带反引号列引用的视图(按名引用、带表别名、CTE 列清单),实现未改。按指示只重跑该类的 CRUD 与 U7/U8 撤改,U1–U6 不重跑
- 下一步:sync → fe-ut SparkViewReadBackTest → revert U7 → revert U8 → checkstyle → build b23fix
- 需要决定:无
- 已读 notes 到:N5

## 2026-12-16 12:48 暂停(STOP):U7 撤改后仍是绿的(第二次)
- 状态:暂停(STOP),等需求负责人
- 进度百分比:55%,当前步骤:第 3 步 U7 重跑(N5 的补用例之后)
- 做了:按 N5 顺序执行:sync OK(140)→ fe-ut "SparkViewReadBackTest" b23-u7green 全绿(14 例)→ revert U7 仍是绿的。原文:
```
== revert U7 ==
U fixes off U7
fe-ut revert 开始 2026-12-16 12:44:19,日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-revert.log
rc=0
Tests run: 14, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.108 s -- in com.starrocks.connector.parser.spark.SparkViewReadBackTest
Tests run: 14, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
U fixes on U7
NOT RED  SparkViewReadBackTest  ([INFO] Tests run: 14, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.108 s -- in com.starrocks.connector.parser.spark.SparkViewReadBackTest)
files 140, total 4MB
SYNC OK: 140 个文件两边 sha256 一致
STOP: 有类在撤改后没有变红
```
  U8、checkstyle、build b23fix 都没跑(脚本在 U7 退出)
- 核对过的事实:
  1. 工作树里的测试已是 N5 的新版(mtime 12:34:38),sync 在 12:39:45,140 个文件含该测试;`testABackQuoteInAColumnNameIsEscaped` 确有 vb23_quote_named / vb23_quote_qualified / vb23_quote_cte 三个视图并逐个回读
  2. 撤改走的仍是 `cycle.sh revert`(hpdev 上 toggle off → fe-ut → toggle on),U1–U6 用同一入口都能变红,sync --check 也通过
  3. 按代码读:原生视图的 inlineViewDef 由 `AstToSQLBuilder.toSQLWithCredential`→`AST2SQLVisitor` 生成,`LocalMetastore.createView` 会 `checkInlineViewDef` 重新解析;U7 撤掉后 `quote()` 不再双写反引号,这几个视图的定义理应解析失败。与实测不符,原因未定位,按规矩不自行改测试/实现
- 下一步:等 notes-b23;未继续 checkstyle、构建
- 需要决定:U7 为何仍绿(是否要在测试里打印/断言存储定义,或确认撤改是否作用到编译产物)
- 已读 notes 到:N5

## 2026-12-16 13:41 读 N6:改为断言存储定义,重跑 U7/U8
- 状态:进行中
- 进度百分比:55%,当前步骤:sync → fe-ut SparkViewReadBackTest(应绿)→ revert U7(应红)→ revert U8 → 第 4 步
- 做了:读 N6:推断是回读走了缓存主体,没重新解析定义;负责人改为对四个视图逐个断言 `getInlineViewDef()` 能被 SqlParser 解析且含转义后的 ``` `` ```,撤掉 U7 后 contains("``") 必红。实现未改
- 下一步:按 N6 重跑;U8 之后接 checkstyle 与 build b23fix
- 需要决定:无
- 已读 notes 到:N6

## 2026-12-16 13:47 暂停(STOP):N6 重跑的第 2 步(应绿)红了
- 状态:暂停(STOP),等需求负责人
- 进度百分比:55%,当前步骤:N6 重跑,green 步失败;已中止后续步骤并恢复现场
- 做了:按 N6 执行 sync(OK)→ fe-ut "SparkViewReadBackTest" b23-u7green,结果 1 个 Failure:
```
rc=1
Tests run: 14, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 3.785 s <<< FAILURE! -- in com.starrocks.connector.parser.spark.SparkViewReadBackTest
Failures: 
  SparkViewReadBackTest.testABackQuoteInAColumnNameIsEscaped:338 SELECT `test`.`vb23_quote`.`ab`
Tests run: 14, Failures: 1, Errors: 0, Skipped: 0
BUILD FAILURE
```
  - 注意:存储定义里的列名打印成了 `ab`,连反引号本身都没有(不是"没双写",而是丢了),与 U7 无关;这条在撤改前就红了
  - 脚本的 fe-ut 包装返回 0(rc=1 只打在日志里),所以继续进了 revert U7;我已中止整个后台任务,并用 `cycle.sh sync` + `sync --check` 把 hpdev 恢复(140 文件 sha256 一致),没有留下撤改状态
- 下一步:等 notes-b23;U8、checkstyle、build b23fix 都没继续
- 需要决定:列名 `a``b` 在存储定义里变成 `ab` 的根因(是分析期名字处理还是打印),以及测试断言怎么写
- 已读 notes 到:N6

## 2026-12-16 14:39 读 N7:撤回 U7,改跑 U4/U8
- 状态:进行中
- 进度百分比:60%,当前步骤:sync → fe-ut SparkViewReadBackTest(应绿)→ revert U4(应红)→ revert U8 → 第 4 步
- 做了:读 N7:根因是原生解析器 AstBuilder 把反引号标识符里的反引号全删掉(`getText().replace("`", "")`),原生 SQL 写不出含反引号的名字,U7 整体撤回(AST2SQLVisitor 已回 HEAD,toggle 删 U7);V8 真实场景是 Spark 视图自动生成含反引号的列名再套视图,按方案 B 由 U4 覆盖;测试换成 testAGeneratedNameWithBackQuotesResolvesInAViewOverAView(打开自动别名变量、Spark 方言建 to_json(struct<a:int>) 视图再套 select * 视图,断言能出计划)
- 备注(按 N7 要求记下):`cycle.sh fe-ut` 包装在容器 rc=1 时仍返回 0;以后日志里看到 rc=1 立即停,不只依赖退出码(本次脚本已改为检查输出里的 rc=);上一轮误继续已用 sync 恢复现场
- 下一步:按 N7 重跑 U4(红用例应含新用例)与 U8,然后 checkstyle、build b23fix
- 需要决定:无
- 已读 notes 到:N7

## 2026-12-16 14:44 暂停(STOP):N7 重跑的 green 步构建失败(rc=1)
- 状态:暂停(STOP),等需求负责人
- 进度百分比:60%,当前步骤:N7 重跑的第 2 步
- 做了:按 N7 执行 sync + sync --check(139 文件,少了 AST2SQLVisitor,与 U7 撤回一致)→ fe-ut "SparkViewReadBackTest" b23-u4green,结果:
```
fe-ut b23-u4green 开始 2026-12-16 14:39:54,日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-b23-u4green.log
rc=1
BUILD FAILURE
  mvn <args> -rf :fe-core
STOP: fe-ut rc != 0
```
  - 输出里没有 `Tests run:` 行,判断不是用例失败而是编译没通过;具体报错在 hpdev 日志里,固定入口不打印,我按规矩没有自己拼 ssh 去看
  - 脚本的 rc 检查生效,已停在第 2 步;没有做任何撤改,hpdev 与本机一致(139 文件 sha256 一致)
- 下一步:等 notes-b23(需要人看 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-b23-u4green.log 的编译报错)
- 需要决定:编译失败原因
- 已读 notes 到:N7

## 2026-12-16 15:34 读 N8:checkstyle 两处已修,重跑
- 状态:进行中
- 进度百分比:62%,当前步骤:sync → fe-ut SparkViewReadBackTest(应绿)→ revert U4(应红)→ revert U8 → 第 4 步
- 做了:读 N8:上一轮 rc=1 是 checkstyle(N7 改测试留下的两处:`SparkViewReadBackTest` 第 27 行未用的 `StatementBase` import、第 319 行一段旧 javadoc),已删并本机核对。按 N7 的第一步重做
- 下一步:重跑 U4/U8,然后 checkstyle、build b23fix
- 需要决定:无
- 已读 notes 到:N8

## 2026-12-16 15:51 第 3、4 步通过,构建完成,等部署放行
- 状态:进行中(等"同意部署 b23fix")
- 进度百分比:70%,当前步骤:第 4 步完成,停在部署前
- 做了:
  1. sync + sync --check:139 文件 sha256 一致
  2. fe-ut "SparkViewReadBackTest" b23-u4green:Tests run: 14, Failures: 0, Errors: 0,**BUILD SUCCESS**
  3. revert U4:RED,REVERT OK;红用例 6 条(含 N7 新用例):testAGeneratedNameWithBackQuotesResolvesInAViewOverAView(回读报 Column '`test`.`vb23_quote`.`spark_to_json(...)`' cannot be resolved)、testFloatingKeysAreNormalizedInTheView、testLiteralsAndTypeofReadBackInEverySession、testNestedViews、testTheDefinitionSurvivesTheImage、testDistinctAggregatesAndGeneratorsWithoutFrom
  4. revert U8:RED,REVERT OK(testTheBodyResolvesNamesWithoutCase:Unknown database 'TEST')
  5. checkstyle:0 Checkstyle violations,BUILD SUCCESS
  6. build b23fix:BUILD 成功;sha256:fe-core-4.1.jar **661c27bc5a739134**,fe-grammar-spark-4.1.jar **12e6a4e1863817b9**,starrocks_be **8835c085760cd053**(BE 与 b21fix 相同,本批只动 FE)
- 下一步:等需求负责人回复"同意部署 b23fix"后做第 5 步,再第 6–8 步(sql-record、重启 FE 核对、harness)
- 需要决定:是否同意部署 b23fix
- 已读 notes 到:N8

## 2026-12-16 16:34 读 N9:同意部署 b23fix,继续第 5–8 步
- 状态:进行中
- 进度百分比:72%,当前步骤:第 5 步 部署 b23fix
- 做了:读 N9:同意部署 b23fix;部署与重启 FE 默认放行,后面不再逐步停下等;现有视图回读结果有变化仍要贴差异 STOP;停在拆分提交前
- 下一步:部署 → sql-record(test_spark_b23_views、test_multi_distinct_const)→ 既有 test/sql 回放 → 重启 FE 核对 → harness
- 需要决定:无
- 已读 notes 到:N9

## 2026-12-16 16:39 暂停(STOP):sql-record 的 R 与 T 注释有两处不一致
- 状态:暂停(STOP),等需求负责人
- 进度百分比:75%,当前步骤:第 6 步 sql-record 完成,核对 R 与 T 注释
- 做了:部署 b23fix(集群 fe-core **661c27bc5a739134** / be **8835c085760cd053**);两个新用例 sql-record 均 rc=0:
  - `test_multi_distinct_const`:C1–C7、T1/T2、S1–S5、V1 全部与 T 注释一致(2 3;2 3 3 4;1 2 3 / 2 1 5;[1,2] 2;2 3;2 3.50;2 3;3 6;1 2 3 / 2 1 3;各阶段 2 3;2 3)
  - `test_spark_b23_views`:V1–V7、K1–K4、N1、A2、F1、E1/E2、U1/U2、O1、S1 均一致;不一致两处:
```
第 116 行(A1):
E: (1064, '... [CREATE_PERMANENT_VIEW_WITHOUT_ALIAS] ... `spark_catalog`.`test_db_d2709e79c4764250ba4d5dff9b1e571c`.`v23_bad` ... "(id + 1)"..')
T 注释:A1 ... (CREATE_PERMANENT_VIEW_WITHOUT_ALIAS; Spark names the view `spark_catalog`.`default`.`v23_bad` for its database)
→ R 里的库名是本次随机测试库 test_db_d2709e79c4764250ba4d5dff9b1e571c,与注释的 default 不同;每次跑随机库名会变(第 18 批同类问题用 [REGEX] 处理)

第 189–192 行(X1,native 方言回读 v23_outer):
None	1
0	2
1.5	1
nan	2
T 注释:X1 ... NULL 1; 0.0 2; 1.5 1; NaN 2
→ 值一致,但 native 的 cast(double as string) 打印为 0 / nan(NULL 打印 None),不是 Spark 的 0.0 / NaN
```
- 下一步:等 notes-b23 决定 A1 行是否改固定库名或加 [REGEX]、X1 注释是否按 native 打印改写;之后继续既有 test/sql 回放、重启 FE 核对、harness
- 需要决定:上述两处如何改(T/R),我不自行重录/改断言
- 已读 notes 到:N9

## 2026-12-16 17:19 读 N10:两处已处理,开始回放 test/sql
- 状态:进行中
- 进度百分比:78%,当前步骤:回放 test_spark_b23_views(不重录)与既有 test/sql
- 做了:读 N10:A1 的 R 第 116 行已改 `[REGEX]`;X1 的 R 是对的、T 注释已改成本地打印文本;不再 sql-record,直接 sql 回放,期望 1 OK
- 下一步:b23_views/multi_distinct_const 回放 → 12 个既有套件回放 → 重启 FE 核对 → harness
- 需要决定:无
- 已读 notes 到:N10

## 2026-12-16 17:22 第 6 步 test/sql 全部 OK
- 状态:进行中
- 进度百分比:82%,当前步骤:第 7 步 重启 FE 后回读核对
- 做了:14 个套件全部 `1 OK`(test_spark_b23_views、test_multi_distinct_const、b18_semantics、b21_float_keys、b16_leftovers、ansi_view_freeze、b15_leftovers、b13_p0、b14_p1、b7、b8、b9、decimal_sum_avg、b11_temp_table);既有套件没有视图结果变化,无需 STOP
  - 备注:`cycle.sh sql` 在没有失败时也返回 1(sqlfails 的 grep 无匹配),判断要看输出里的 `FAIL:`/`ERROR:` 行,不能只看退出码
- 下一步:第 7 步——legacy 建视图 → 再次 deploy b23fix 重启 FE → status 核对启动时间 → native 回读/EXPLAIN/ SHOW CREATE VIEW → drop
- 需要决定:无
- 已读 notes 到:N10

## 2026-12-16 17:29 第 7 步通过(重启 FE 后仍按 Spark 方言读);b23/restart-*.sql 注释行有坑
- 状态:进行中
- 进度百分比:88%,当前步骤:第 8 步 harness
- 做了:
  1. 直接按清单跑 `query legacy b23/restart-create.sql spark_diff` **失败**,原文:
```
ERROR 1064 (HY000) at line 2: No statement found
rc=1
```
     读/删文件同样失败(read: `Getting syntax error at line 1, column 59 ... Unexpected input '<EOF>'`)
  2. 原因:query 入口把 `set ...;` 前缀拼在同一行,`restart-create.sql` 首行注释以 `)` 结尾尚可、`restart-read.sql` 首行注释里含 `;`(第 59 列),语句被切开;为确认文件主体没问题,我用去掉注释行的副本(job tmp 下,未改 b23/*.sql)执行
  3. 建视图(legacy):`count(1) 2`、`t s = string 9223372036854775804`、`c s = 2 3`
  4. 再次 `deploy b23fix` 重启 FE(17:25:41 的 java 进程晚于建视图),status 集群 fe-core 661c27bc5a739134 / be 8835c085760cd053
  5. 原生回读:2;string 9223372036854775804;2 3;EXPLAIN 含 `spark_normalize_floating(7: c_double)`;SHOW CREATE VIEW 显示 Spark 原文 `SELECT c_double x, count(*) n FROM diff_edges WHERE id IN (1, 2, 3) GROUP BY c_double;`
  6. drop 视图 rc=0
- 下一步:第 8 步 harness——`--view-check` 3.5/4.2,再 `--only distinct,b18_semantics` 3.5/4.2
- 需要决定:b23/restart-*.sql 的注释行(首行的 `;`)要不要改;我未改计划文件
- 已读 notes 到:N10

## 2026-12-16 17:34 读 N11:restart 文件注释已移出,第 7 步结果认可
- 状态:进行中
- 进度百分比:88%,当前步骤:第 8 步 harness(后台运行中)
- 做了:读 N11:负责人已把三个 restart-*.sql 的注释行移到同名 .README,SQL 只剩语句;第 7 步核对结果认可;`cycle.sh sql` 无失败也返回 1 的坑已记录,以后以输出里的 FAIL/ERROR 行为准;harness 跑完停在拆分提交前
- 下一步:等 harness(view-check 3.5/4.2、distinct+b18_semantics 3.5/4.2)结果,贴 summary 后停
- 需要决定:无
- 已读 notes 到:N11

## 2026-12-16 19:04 第 8 步 harness 完成,停在拆分提交前
- 状态:等待需求负责人(allowlist 由负责人改;停在拆分提交前)
- 进度百分比:95%,当前步骤:第 8 步完成
- 做了:
  1. `--view-check` 3.5:pass 2605,both_error 368,create 17,read/value/type/harness/skipped 全 0;4.2:pass 2608,both_error 365,create 17,其余 0。**create/read/value/type 里没有 V1–V8 探针**;17 条 create 全是 "Duplicate column name"(如 b18_nan_join/b21_join_* 的 `id`、b18_cast_ts_* 的 `c_ts`、v42_ts_int_column 的 `dt`),属视图列重名的既有行为,不是本批 V 项
  2. `--only distinct,b18_semantics` 3.5:distinct FAIL(p16 a0 e0),b18_semantics PASS(p71 a15 e26);4.2 同样 distinct FAIL,b18_semantics PASS(p73 a13 e26)
  3. distinct 的 FAIL 全部是 allowlist **stale**(两侧已相同),每版 4 行,共 8 行:
     - 3.5 LEGACY #265 / CORRECTED #266:dist_double_signed_zero(第 21 批浮点 DISTINCT 规范化后 +0.0 与 -0.0 已与 Spark 一致)
     - 3.5 LEGACY #1210 / CORRECTED #1211:err_distinct_unrewritten(U3 后与 Spark 一致,返回 2 3)
     - 4.2 LEGACY #316 / CORRECTED #546:dist_double_signed_zero
     - 4.2 LEGACY #1212 / CORRECTED #1213:err_distinct_unrewritten
  4. b18 的 DATATYPE_MISMATCH 文本没有漂移
- 下一步:等需求负责人审查;allowlist 的 8 行由负责人删除;之后按提交建议拆两个提交
- 需要决定:allowlist 删除与提交放行
- 已读 notes 到:N11

## 2026-12-16 19:39 读 N12:审查通过,按 4 个提交拆分
- 状态:进行中
- 进度百分比:98%,当前步骤:拆分提交(未 push)
- 做了:读 N12:allowlist 已由负责人删除 12 行(dist_double_signed_zero、err_distinct_unrewritten,含 ansi=true 4 行),四次 distinct/errors 均 PASS;view-check 的 17 条 create 即 V9(列重名,Spark 同样),不算缺陷。按指定拆 4 个提交,提交说明末尾加 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`
- 下一步:逐个提交并贴提交号与 `git status --short | grep -v '^??'`
- 需要决定:无
- 已读 notes 到:N12

## 2026-12-16 19:40 按 N12 拆成 4 个提交(未 push)
- 状态:等待需求负责人审查提交
- 进度百分比:99%,当前步骤:提交完成
- 做了:
  1. `59aee94386a` [BugFix] Deduplicate several DISTINCT calls of a single phase aggregate (FE planner) — **6 文件**:PlanFragmentBuilder、SparkDistinctAggChecker、DistinctAggGuardTest、DistinctAggTest、test/sql/test_multi_distinct_const 的 T、R;说明里写了 rebase 到含 #86958 的上游时丢弃本提交
  2. `0853e8b2769` [BugFix] Read Spark dialect views back with the Spark parser (FE) — **31 文件**:FE main 23(含新 SparkViewDefinition、SparkViewAliases、SparkErrorText)、FE test 2(新 SparkViewReadBackTest、SparkSetOperationOrderByTest)、test_spark_b23_views 的 T/R、b18 的 R、run.py、allowlist.csv(删 12 行)
  3. `830b226b4a2` [Doc] Document Spark dialect views and the auto alias variable — **2 文件**
  4. 〔本提交〕[Doc] Record the batch 23 audit material — **12 文件**:toggle-fixes-u.py、cycle.sh、b23/ 六个(三个 sql 与三个 .README)、audit-b23.md、notes-b23.md、progress-b23.md,以及第 21 批遗留的 progress-b21.md(N5 验收条目,提交说明仍按本批材料)
  - 每个提交说明末尾都有 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`
  - 提交后 `git status --short | grep -v '^??'` 无输出;未 push;相关未跟踪文件未带
- 下一步:等需求负责人审查这四个提交
- 需要决定:无
- 已读 notes 到:N12
