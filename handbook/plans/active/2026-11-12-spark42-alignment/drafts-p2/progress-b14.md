# 第 14 批实施进度(实施者写,只在末尾追加)

## 2026-12-14 11:35 进行中
- 进度:0%,当前步骤:10.1 sync
- 做了:读 IMPLEMENT-PROMPT-b14.md、notes-b14 N1、audit-b14(§5.3 撤改表、§7.1 裁定、§10 清单)与 batch14-p1-functions.md;工作树 HEAD c6195611426(第 13 批四个提交在其之上);本批只改 FE,跳过 be-ut/revert-be
- 下一步:cycle.sh sync 与 sync --check(期望 SYNC OK,本批前缀内 8 个文件)
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-14 11:36 进行中
- 进度:10%,当前步骤:10.1 sync
- 做了:已读 notes-b14 N1(第 14 批开工);`cycle.sh sync`/`sync --check` 通过:`files 48, total 1MB`,`SYNC OK: 48 个文件两边 sha256 一致`(含本批前缀内 8 个文件);fe-ut tag m1-green 已启动(14 个类,SparkP1FunctionsTest 期望 14 例)
- 下一步:fe-ut 全绿后 10.3 revert M1–M4
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-14 11:38 失败(STOP)
- 进度:10%,当前步骤:10.2 fe-ut(tag m1-green)
- 做了:`cycle.sh fe-ut "<14 类>" m1-green` → `rc=1`;171 tests,**1 failure**,在 SparkP1FunctionsTest(本批新测试),其余 13 个类全绿(SparkP1FunctionsTest 14 例中 13 过)。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-m1-green.log。原文:
```
Failures: 
  SparkP1FunctionsTest.testGetWithAStringIndex:336 select get(array(10, 20, 30), '1'): the index is not Spark's string to INT cast: CastExpr{type=INT} ==> expected: <true> but was: <false>
Tests run: 171, Failures: 1, Errors: 0, Skipped: 0
BUILD FAILURE
```
- 只读定位:用例 `SparkP1FunctionsTest.testGetWithAStringIndex`(4.2 段)先对常量 `get(array(10, 20, 30), '1')` 断言下标里含 `spark_string_to_int` 调用,实际计划里是 `CastExpr{type=INT}`(常量 `spark_string_to_int('1')` 被 `SparkConstantFolding` 折叠掉了);循环里的列用例 `get(array(tc, td), ta)` 没跑到。测试期望与常量折叠的交互问题,不是编译失败
- 下一步:停下等需求负责人裁定(改测试只看列用例,还是实现要保留调用);不改代码/测试
- 需要决定:上述断言的处理方式
- 已读 notes 到:N1

## 2026-12-14 13:51 进行中
- 进度:12%,当前步骤:10.2 fe-ut(按 N2 重跑)
- 做了:已读 N2(裁定为测试期望问题,实现不改;需求负责人已改 `SparkP1FunctionsTest.testGetWithAStringIndex` 的 4.2 段);`cycle.sh sync`/`sync --check` 通过(48 文件);fe-ut tag m1-green2 已启动
- 下一步:全绿后 10.3 revert 仅 M1–M4
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-14 13:58 失败(STOP)
- 进度:12%,当前步骤:10.2 fe-ut(tag m1-green2,N2 改测试后重跑)
- 做了:`cycle.sh sync`/`sync --check` 通过(48 文件);`cycle.sh fe-ut "<14 类>" m1-green2` → `rc=1`;171 tests,**仍是 SparkP1FunctionsTest.testGetWithAStringIndex**,现在失败在更新后的第 341 行。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-m1-green2.log。原文:
```
Failures: 
  SparkP1FunctionsTest.testGetWithAStringIndex:341 select get(array(10, 20, 30), '1'): CastExpr{type=INT} ==> expected: <true> but was: <false>
Tests run: 171, Failures: 1, Errors: 0, Skipped: 0
BUILD FAILURE
```
- 分析(只读):N2 的新断言是"有 spark_string_to_int 调用,或(下标里没有 StringLiteral 且有值为 1 的 IntLiteral)";两者都没满足。断言把 `index` 打成 `CastExpr{type=INT}`,按该条件推断,这个 CastExpr 下面仍有 StringLiteral(`CAST('1' AS INT)` 的形状),或者没有 IntLiteral 1 —— 即 4.2 常量路径这里落到了原生 CAST,而不是折叠成 INT 1。列用例(`from tall`)没有跑到。
- 下一步:停下等需求负责人看常量路径的实际表达式形状(可以在用例里把 index 的子节点也打出来,或在本地 debug);不改代码/测试
- 需要决定:常量下标在 4.2 的实际形状与断言/实现的修法
- 已读 notes 到:N2

## 2026-12-14 14:03 待决定
- 进度:12%,当前步骤:仍停在 10.2 的 STOP(testGetWithAStringIndex)
- 做了:已读 N3:人定"需要部署的默认允许",自本条起 `cycle.sh deploy <name>` 不再等"同意部署",写完待部署确认即可直接部署并记录;仍须请示的:删容器/镜像/卷、改 compose 或集群配置、push、凭据、cycle.sh 以外的部署方式
- 下一步:继续等需求负责人对 testGetWithAStringIndex 常量路径的裁定;裁定后重跑 10.2
- 需要决定:testGetWithAStringIndex 的处理(前一条 STOP)
- 已读 notes 到:N3

## 2026-12-14 14:16 进行中
- 进度:12%,当前步骤:10.2 fe-ut(按 N4 重跑)
- 做了:已读 N4(常量路径实际是 1 基转换后的 IntLiteral 2,实现不改;需求负责人已改测试并打印 index.toSql());`cycle.sh sync`/`sync --check` 通过(48 文件);fe-ut tag m1-green3 已启动
- 下一步:全绿后 10.3 revert 仅 M1–M4;若仍失败,把断言里的 toSql 原文贴进 progress 再停
- 需要决定:无
- 已读 notes 到:N4

## 2026-12-14 14:16 进行中
- 进度:12%,当前步骤:10.2 fe-ut(第一次启动被 busy_check 拦下)
- 做了:m1-green3 第一次启动被拦:hpdev 上有别的项目(alluxio t85 的 `mvn verify -pl integration/hdfs-protocol`)在跑,`cycle.sh` 的 busy_check 拒绝;这不是本项目/本批的进程。按 2026-11-21 人定的 `ALLOW_BUSY=1`(不跑性能测试就放行别的项目的 mvn)重试 fe-ut
- 下一步:ALLOW_BUSY=1 重跑 m1-green3;仍全绿后进入 10.3
- 需要决定:无(沿用既有的 ALLOW_BUSY 约定)
- 已读 notes 到:N4

## 2026-12-14 14:20 失败(STOP)
- 进度:12%,当前步骤:10.2 fe-ut(tag m1-green3,ALLOW_BUSY=1)
- 做了:`ALLOW_BUSY=1 cycle.sh fe-ut "<14 类>" m1-green3` → `rc=1`,`BUILD FAILURE`,**测试编译失败**(N4 改的测试用了 `index.toSql()`,`Expr` 没有这个方法),没有跑到测试。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-m1-green3.log。原文:
```
[ERROR] /workspace/fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkP1FunctionsTest.java:[343,94] cannot find symbol
  symbol:   method toSql()
  location: variable index of type com.starrocks.sql.ast.expression.Expr
[ERROR] Failed to execute goal org.apache.maven.plugins:maven-compiler-plugin:3.1:testCompile (default-testCompile) on project fe-core: Compilation failure
```
- 下一步:停下等需求负责人改第 343 行(换成存在的打印方式,如 `AstToSQLBuilder` 之类);不改代码/测试
- 需要决定:测试里打印 index 的方式
- 已读 notes 到:N4

## 2026-12-14 14:44 进行中
- 进度:12%,当前步骤:10.2 fe-ut(按 N5 重跑)
- 做了:已读 N5(编译错误是我方测试用了 `Expr.toSql()`,已改为 `ExprToSql.toSql(index)`);`cycle.sh sync`/`sync --check` 通过(48 文件);ALLOW_BUSY=1 重跑 fe-ut tag m1-green4 已启动
- 下一步:全绿后 10.3 revert 仅 M1–M4;若断言仍失败,贴 toSql 原文再停
- 需要决定:无
- 已读 notes 到:N5

## 2026-12-14 14:48 失败(STOP)
- 进度:12%,当前步骤:10.2 fe-ut(tag m1-green4)
- 做了:`ALLOW_BUSY=1 cycle.sh fe-ut "<14 类>" m1-green4` → `rc=1`;171 tests,**仍是 testGetWithAStringIndex**,断言信息现在带了 toSql。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-m1-green4.log。原文:
```
Failures: 
  SparkP1FunctionsTest.testGetWithAStringIndex:342 select get(array(10, 20, 30), '1'): CAST(spark_string_to_int_ansi('1') + 1 AS INT) ==> expected: <true> but was: <false>
Tests run: 171, Failures: 1, Errors: 0, Skipped: 0
BUILD FAILURE
```
- 分析(只读):实际下标是 `CAST(spark_string_to_int_ansi('1') + 1 AS INT)`——调用在,但名字是 **`spark_string_to_int_ansi`**(4.2 下 ANSI 变体),而断言只匹配 `spark_string_to_int`;同时常量没有被折叠、下标里也还有字符串字面量,所以"或"分支也不满足。这次是断言名字范围的问题,不是实现问题
- 下一步:停下等需求负责人裁定(断言接受 `_ansi` 变体,或该用例改在非 ANSI 语义下跑);不改代码/测试
- 需要决定:断言里的函数名匹配范围
- 已读 notes 到:N5

## 2026-12-14 15:15 进行中
- 进度:12%,当前步骤:10.2 fe-ut(按 N6 重跑)
- 做了:已读 N6(实现正确:4.2 默认 ansi=true,下标用 `spark_string_to_int_ansi`;测试改为 ansi true/false 各跑一遍并在 finally 恢复);`cycle.sh sync`/`sync --check` 通过(48 文件);ALLOW_BUSY=1 重跑 fe-ut tag m1-green5 已启动
- 下一步:全绿后 10.3 revert 仅 M1–M4;若还不过,贴断言原文再停
- 需要决定:无
- 已读 notes 到:N6

## 2026-12-14 15:20 绿
- 进度:25%,当前步骤:10.2 fe-ut
- 做了:`ALLOW_BUSY=1 cycle.sh fe-ut "<14 类>" m1-green5` → `rc=0`,`Tests run: 171, Failures: 0, Errors: 0`,`BUILD SUCCESS`;SparkP1FunctionsTest 14 例全过。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-m1-green5.log
- 下一步:10.3 revert 只按 M1–M4 逐项撤(不给项的全量 revert 不跑)
- 需要决定:无
- 已读 notes 到:N6

## 2026-12-14 15:29 红(撤改按预期)
- 进度:40%,当前步骤:10.3 revert 仅 M1–M4
- 做了:四轮全部 `REVERT OK`,恢复后 `SYNC OK: 48`;失败用例与 audit §5.3 表一致:
  - M1:`Tests run: 14, Failures: 3, Errors: 4`(testWithinGroupRunsTheNativePercentileCont、CastsTheValue、FilterAndGroupBy、RejectsANonNumericValue、ChecksThePercentage、WindowAndPercentileDisc、InAView 七例)
  - M2:`Failures: 1` — testTheFunctionFormsAreRejected
  - M3:`Failures: 2` — testGetOfAMap、testGetWithAStringIndex
  - M4:`Failures: 1` — testNowTakesNoArgument
  守卫用例(testPercentileAndMedianKeepTheNativePercentileCont、testGetKeepsTheAlignedAccess、testTheDefaultDialectKeepsItsFunctions)均不在失败里
- 下一步:10.4 wide(tag m1-wide)
- 需要决定:无
- 已读 notes 到:N6

## 2026-12-14 15:43 绿
- 进度:55%,当前步骤:10.4 wide
- 做了:`ALLOW_BUSY=1 cycle.sh fe-ut "**/connector/parser/spark/**/*Test,**/sql/analyzer/**/*Test,**/sql/plan/*Test" m1-wide` → `rc=0`,`BUILD SUCCESS`,0 failures / 0 errors(仅 PrivilegeCheckerTest 1 skipped,与前几批相同)。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-m1-wide.log
- 下一步:10.5 checkstyle,然后 build m1fix
- 需要决定:无
- 已读 notes 到:N6

## 2026-12-14 15:46 绿
- 进度:65%,当前步骤:10.5 checkstyle
- 做了:`ALLOW_BUSY=1 cycle.sh checkstyle` → `rc=0`,`You have 0 Checkstyle violations.`
- 下一步:`cycle.sh build m1fix`(期望 fe-core 变、starrocks_be 与 l1fix4 的 `501c8e24c4750d67` 相同)
- 需要决定:无
- 已读 notes 到:N6

## 2026-12-14 15:49 待部署确认
- 进度:75%,当前步骤:10.6 构建完成,10.7 待部署确认 m1fix
- 做了:`cycle.sh build m1fix` 成功(日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/build-m1fix.log),三个 sha 前缀:
  - fe-lib/fe-core-4.1.jar `bcefd9d12a426581`
  - fe-lib/fe-grammar-spark-4.1.jar `f67aef92d055b687`
  - starrocks_be `501c8e24c4750d67`(与 l1fix4 相同,符合"本批不改 BE"的预期)
- 下一步:按 N3(部署默认允许)直接 `cycle.sh deploy m1fix` + `status`,然后跑 10.9 四个 test/sql 与 10.10 harness
- 需要决定:无(人已在 N3 默认放行部署)
- 已读 notes 到:N6

## 2026-12-14 15:50 已部署
- 进度:80%,当前步骤:10.8 deploy(N3 默认放行)
- 做了:`cycle.sh deploy m1fix` 成功;`cycle.sh status`:`cluster fe-core bcefd9d12a426581 be 501c8e24c4750d67`(与 stage 一致),进程 `Mon Dec 14 15:49:28`(BE)、`15:49:38`(FE),cluster 名 m1fix
- 下一步:10.9 四个 test/sql 逐个跑,然后 10.10 harness
- 需要决定:无
- 已读 notes 到:N6

## 2026-12-14 15:51 绿
- 进度:85%,当前步骤:10.9 test/sql
- 做了:四个用例逐个跑(不用 &&),全部 `1 OK`:test_spark_b14_p1_functions、test_spark_b13_p0_functions、test_spark_b9_agg_pushdown、test_spark_b9_rounding
- 下一步:10.10 harness(p1_functions 3.5/4.2、aggregates、datetime、complex)
- 需要决定:无
- 已读 notes 到:N6

## 2026-12-14 15:52 进行中
- 进度:88%,当前步骤:10.10 harness
- 做了:三个回归组 PASS:aggregates `p52 a0 e0`、datetime `p57 a7 e1`(CORRECTED `p50 a14 e1`)、complex `p14 a2 e0`;但 `--only p1_functions` 两次都报 `HARNESS ERROR: unknown probe group(s): p1_functions`,rc=2——hpdev 上没有本批的 `tools/spark-compat/diff/probes/p1_functions.sql`(本机有;第 14 批探针提交 c6195611426 在 07:48 那次 hpd.sh sync 之后)
- 下一步:用 `hpd.sh sync`(已排除 gensrc/build,第 13 批沿用)把 tools/ 同步过去,再重跑 p1_functions 3.5/4.2;回归组不用重跑(它们的 allowlist 行未变)
- 需要决定:无(hpd.sh sync 是之前人确认过的探针同步方式)
- 已读 notes 到:N6

## 2026-12-14 15:57 待决定(停在 10.11 之前)
- 进度:95%,当前步骤:10.10 harness 完成,等需求负责人补 allowlist
- 做了:
  - 回归组 PASS:aggregates `PASS p52 a0 e0`;datetime `PASS p57 a7 e1`(CORRECTED `p50 a14 e1`);complex `PASS p14 a2 e0`
  - p1_functions 3.5:`FAIL p24 a2 e11`(12 条 drift);4.2:`FAIL p25 a2 e10`(12 条 drift)
  - 12 条 drift 全部是 audit §5.4 列出的 6 个探针 × 2 策略(p1_pc_window、p1_pc_disc、p1_pd_points、p1_pd_desc、p1_pd_types、p1_pd_even),原因都是 `allowlist entry has no recorded expected values`(sr_expected 为 null);`a2` 是 p1_now_typeof、p1_median_window;没有其它非登记差异
  - 这些探针的 SR 侧原文(3.5/4.2、LEGACY/CORRECTED 六份完全一致,只有两种文案):
```
p1_pc_window: ERROR 1064 (HY000) ... Detail message: percentile_cont(p) WITHIN GROUP (ORDER BY x) with OVER is not supported in the Spark dialect; compute it with GROUP BY and join the result back.
p1_pc_disc / p1_pd_points / p1_pd_desc / p1_pd_types / p1_pd_even: ERROR 1064 (HY000) ... Detail message: percentile_disc(p) WITHIN GROUP (ORDER BY x) is not supported in the Spark dialect: Spark's discrete percentile differs from the native percentile_disc.
```
  - 完整 JSON 在 hpdev:`/usr/local/devstack/workspaces/starrocks/port41/tools/spark-compat/diff/results/{results.json,results_4.2.json}`(失败项的 `sample.observed.sr_error`)
- 下一步:按 10.11 停在拆分提交之前,等需求负责人审查并把上述 6 个探针的 SR 值补进 allowlist(两种策略);补完后我重跑 p1_functions 3.5/4.2,全 PASS 再拆提交
- 需要决定:allowlist 六条的 SR 值写法(上面的原文可直接用)
- 已读 notes 到:N6

## 2026-12-14 16:14 进行中
- 进度:95%,当前步骤:按 N7 重跑 harness 前的同步
- 做了:已读 N7(allowlist 24 行 sr_expected 已补、代码审查通过、放行拆分提交);`cycle.sh sync`/`sync --check` 通过(48 文件);`hpd.sh sync` 已启动把 tools/ 同步到 hpdev
- 下一步:重跑 harness p1_functions 3.5/4.2(期望两版 PASS,`a2` 仍为 p1_now_typeof、p1_median_window),然后按 §10.11 拆三个提交
- 需要决定:无
- 已读 notes 到:N7

## 2026-12-14 16:16 绿
- 进度:98%,当前步骤:10.10 harness(N7 allowlist 补完后重跑)
- 做了:`hpd.sh sync` 后核对 hpdev allowlist 的 32 条 p1 行均无空 sr_expected;重跑 harness:
  - `--only p1_functions --spark-version 3.5` → `PASS p24 a8 e11`,`RESULT: PASS`,rc=0
  - `--only p1_functions --spark-version 4.2` → `PASS p25 a8 e10`,`RESULT: PASS`,rc=0
  - (此前)回归组 aggregates/datetime/complex PASS
- 下一步:按 N7 拆三个提交(FE / 英文文档 / 审计材料),不 push
- 需要决定:无
- 已读 notes 到:N7

## 2026-12-14 16:16 完成
- 进度:100%,当前步骤:10.11 拆分提交完成(未 push)
- 做了:
  - harness p1_functions 补 allowlist 后:3.5 `PASS p24 a8 e11`、4.2 `PASS p25 a8 e10`(rc=0);回归组 aggregates/datetime/complex PASS
  - 三个提交(Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com,未 push):
    1. `2b427d6bb80` [Feature] Align get, now and percentile_cont WITHIN GROUP with Spark in the Spark dialect (FE) — **11 个文件**:fe main 6(5 改 + SparkP1Functions.java)、fe test 1(SparkP1FunctionsTest.java)、`tools/spark-compat/golden/function_status.csv`(CRLF 保持)、`tools/spark-compat/diff/allowlist.csv`、`test/sql/test_spark_b14_p1_functions/{T,R}` 2
    2. `7d5f60201cf` [Doc] Document percentile_cont WITHIN GROUP and localtimestamp of the Spark dialect — **1 个文件**(docs/en)
    3. `6ae0d2fbbe0` [Doc] Record the batch 14 audit material — **8 个文件**:audit-b14.md、notes-b14.md、progress-b14.md、IMPLEMENT-PROMPT-b14.md、plan-audit/toggle-fixes-m.py、cycle/cycle.sh、notes-b13.md、progress-b13.md
  - 与本批无关的未跟踪文件(b12/ 包、drafts-p1 harness、research-ext 等)没有带上;没有用 `git add -A`
- 下一步:等需求负责人审查;如收到整改按 notes 处理
- 需要决定:无
- 已读 notes 到:N7

## 2026-12-14 16:40 完成
- 进度:100%,当前步骤:第 14 批收尾
- 做了:已读 N8:第 14 批审查通过,三个提交(2b427d6bb80、7d5f60201cf、6ae0d2fbbe0)文件清单与 N7 一致,未 push;重点核对(get 识别、视图回读、FILTER/DESC)均无问题;遗留 R1(无别名时的列名)与 R2(常量非字面量 p 越界的报错时机)不在本批修;实施者无后续动作
- 下一步:等下一批派发或整改通知
- 需要决定:无
- 已读 notes 到:N8
