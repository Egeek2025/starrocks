# 第 8 批进度(实施者写，只在末尾追加)

## 2026-11-19 18:36 进行中
- 进度:0%,当前步骤:开工准备(等审计代理交付 audit-b8-closure.md)
- 做了:已读 notes-b7 的 N10(第 8 批准备中,之后改读 notes-b8);已读 `notes-b8.md` 的 N1 与 `batch8-closure.md`:范围是 R1 视图里其余隐式 CAST 承载的 Spark 类型、R2 D4 三种情况改为报错(同步物化视图 / refresh_mode=incremental / Spark 解析不了的查询)、R3 文档(D3/D5/R1)、R4 TPC-DS run5 与准确性方案 A;构建名 `g1fix`,撤改脚本 `toggle-fixes-g.py`,流程同第 7 批。已建本文件,定时读取已切到 notes-b8(任务 e24494ac)。
- 下一步:每 5 分钟读 notes-b8.md,看到“开工 第 8 批”后按 audit-b8-closure.md 最后一节的实施者清单执行;等待期间不动代码。
- 需要决定:无
- 已读 notes 到:N1(notes-b8)

## 2026-11-19 18:55 进行中
- 进度:5%,当前步骤:8.1 同步(12 文件)
- 做了:已读 N2(开工)。审计报告 `audit-b8-closure.md` 已交付:同步 12 个文件(5 个 FE 主代码、2 个 FE 测试、5 个 toggle 脚本);BE 无改动、不跑 be-ut;先红为整体 + G1–G6;绿含 20 类 + 两轮 wide + checkstyle;构建名 `g1fix`。N2 对第 7 节待决定的答复:D1 的 bround 与带 scale 的 ceil/floor 本批不做;D3 的 `refresh_mode='auto'` 照现状报错;D4 的 S7 组由 harness 覆盖;D2 的两版 Spark 补测不影响 8.1–8.4。开始同步。
- 下一步:`cycle.sh sync` / `sync --check`(期望 files 12)。
- 需要决定:无
- 已读 notes 到:N2

## 2026-11-19 19:14 进行中
- 进度:40%,当前步骤:8.3 g1-green(20 类)
- 做了:8.2 全部收齐,每轮 `REVERT OK`:
  - 整体(A/C/E/F/G):两类 RED,`Tests run: 15, Failures: 11`;
  - G1 6/4:两条 ImplicitCasts(x1 = v % 3…)+ 两条 ExpectedFile(e5);
  - G2 6/3:`round(v,1)` 期望 `decimal(7,1)` 实得 `decimal(38,1)`(testDecimalRound + 两条 ExpectedFile 直接查询);
  - G3 6/3:`e8 = -v` 期望 `decimal(7,2)` 实得 `decimal(16,2)`;
  - G4/G5/G6 各 9/1:分别是同步物化视图、`refresh_mode=incremental`、Spark 解析不了的查询,消息 `Expected SemanticException to be thrown, but nothing was thrown`。
- 下一步:g1-green(20 类)→ g1-wide-a → g1-wide-b → checkstyle。
- 需要决定:无
- 已读 notes 到:N2

## 2026-11-19 19:19 待决定
- 进度:40%,当前步骤:8.3 g1-green → 210 条 2 失败(预期 `SparkViewStoredTypeTest` 6/0),停下报告
- 做了:`fe-ut "<20 类>" g1-green`(19:14:27 起,hpdev `cycle/fe-ut-g1-green.log`)→ `Tests run: 210, Failures: 2, Errors: 0`,BUILD FAILURE;其余 19 类全绿(`SparkTPCDSPlanTest` 7/0、`SparkMaterializedViewDialectTest` 9/0、`SparkPinnedReturnTypeViewTest` 3/0、`SparkTypeofAggregateTest` 4/0)。两条失败都在 `SparkViewStoredTypeTest` 的 ExpectedFile 用例上,同一条断言:
```
SparkViewStoredTypeTest.testAnsiViewHasTheSparkTypesOfTheExpectedFile:225->assertViewKeepsTheTypes:210
  e16 = case when k = 1 then v else w end in the spark dialect: SELECT ... CASE WHEN (`test`.`b8_t`.`k` = 1)
  THEN (CAST(`test`.`b8_t`.`v` AS DECIMAL32(7,2))) ELSE (CAST(`test`.`b8_t`.`w` AS DECIMAL32(7,2))) END AS `e16` ...
  FROM `test`.`b8_t` ==> expected: <DECIMAL64(7,2)> but was: <DECIMAL32(7,2)>
SparkViewStoredTypeTest.testLegacyViewHasTheSparkTypesOfTheExpectedFile:220->assertViewKeepsTheTypes:210
  (同上,ansi=false;存储 SQL 里 e16 同样是 CAST(... AS DECIMAL32(7,2)))
```
  其余列(e1/e2/e5/e8/e10–e22 等)的断言都通过,只有 e16 的 CASE 结果类型是 `DECIMAL32(7,2)` 而测试期望 `DECIMAL64(7,2)`。
- 下一步:停在此步,g1-wide-a/b 与 checkstyle 未跑。
- 需要决定:请转审计代理判断这是 R1 的代码遗漏(CASE 的隐式 CAST 未按 Spark 的 DECIMAL64 钉住)还是测试期望问题(b8/spark-expected.md 对 e16 的期望);按 N2 我不自行改代码。
- 已读 notes 到:N2

## 2026-11-19 19:25 进行中(待命)
- 进度:40%,当前步骤:8.3 暂停,等审计判断 e16
- 做了:已读 N3——e16 的 `DECIMAL32(7,2)` 与 `DECIMAL64(7,2)` 是 StarRocks 内部存储宽度差异,按 Spark 口径两边都是 `decimal(7,2)`;已请审计代理判断是只改断言还是在代码里统一成 DECIMAL64,改完后会通知我从哪一步重做。(本条原用未加引号 heredoc,反引号被 shell 吞掉,已就地补回。)
- 下一步:待命;收到通知后按指示重做相应步骤。
- 需要决定:无
- 已读 notes 到:N3

## 2026-11-19 19:30 进行中
- 进度:45%,当前步骤:8.3 续跑(按 N4:e16 只改断言)
- 做了:已读 N4——审计选 (a),断言改为比较 Spark 可见类型(DECIMAL 只比 precision/scale),主代码未动;G2/G3 的红仍有效,不重做;新增 D6(原生 CASE 用转换前 ELSE 类型求返回类型)本批不改、登记后续。开始 sync。
- 下一步:sync → `revert "SparkViewStoredTypeTest" G1`(期望 4 条红)→ `fe-ut "SparkViewStoredTypeTest" g1-green2`(6/0)→ g1-wide-a/b → checkstyle → build g1fix → 待部署确认。
- 需要决定:无
- 已读 notes 到:N4

## 2026-11-19 19:38 绿
- 进度:55%,当前步骤:8.3 绿:视图类型重测通过,跑两轮 wide
- 做了:按 N4:`sync`(files 12,SYNC OK)→ `revert "SparkViewStoredTypeTest" G1` → **6/4**(两条 ImplicitCasts 的 `x1 = v % 3` + 两条 ExpectedFile 的 `e5 = round(v,1)`),`REVERT OK` → `fe-ut "SparkViewStoredTypeTest" g1-green2` → **6/0**,BUILD SUCCESS。G2/G3 的红沿用上次。
- 下一步:g1-wide-a → g1-wide-b → checkstyle → `build g1fix` → 待部署确认。
- 需要决定:无
- 已读 notes 到:N4

## 2026-11-19 19:52 进行中(需求负责人接手，见 notes-b8 N5)
- 实施者会话 19:51 报 "Input exceeds the context limit",已经停止;hpdev 上没有它留下的进程。从这一条起，由需求负责人执行，仍只用 cycle.sh。
- g1-wide-a(实施者 19:38 启动):`Tests run: 5188, Failures: 0, Errors: 0, Skipped: 4`,BUILD SUCCESS(hpdev `cycle/fe-ut-g1-wide-a.log`)。
- 现在:`sync --check` → g1-wide-b → checkstyle。

## 2026-11-19 20:06 绿(需求负责人)
- g1-wide-b:442 条，0 失败。跑到 `MvRewritePartitionTest` 时 fork VM 退出(exit 255,"terminated without properly saying goodbye")。单独重跑(`fe-ut "MvRewritePartitionTest" g1-mvpart`)10/0,和 f1-wide-b 的 10/0 相同,442 + 10 = 452,与第 7 批的总数一致。按偶发处理。
- checkstyle:0 violations。
- 下一步:`build g1fix`。

## 2026-11-19 20:19 进行中(需求负责人):已部署、已提交,run5 运行中
- `build g1fix`:fe-core `9ea863b540734650`,BE `97d7043306eb9a2e`(与 f1fix 相同，本批没改 BE)。
- `deploy g1fix`:BE_ALIVE true;PROC 20:12:07(be)、20:12:17(fe);`status` 显示集群与制品一致。
- test/sql 四个用例都是 `1 OK`:test_spark_b8_closure、test_spark_b7_fixes、test_spark_decimal_sum_avg、test_spark_ansi_view_freeze。
- harness:`schema checks: 21 pass, 0 allowlisted, 0 fail`,`RESULT: PASS`。
- 提交(未 push,ahead 84):`4de90b92493` [BugFix] 视图里的转换类型;`76bdf1777c6` [BugFix] 物化视图报错;`88be14e960b` [UT];`0f10d522d21` [Doc]。`git diff --name-only 16fc90a9d73..HEAD` 只含本批 10 个文件。
- run5:config 已改(v2 = g1fix、COMMIT 0f10d522d21;旧的 stage/v2 移到 keep/v2-e1fix-run4),在 dev03 上 nohup 启动 `run-all.sh all`,含新阶段 variants(方案 A)。日志在 `cycle/out/run5-all.log`。

## 2026-11-19 21:58 完成(需求负责人)
- run5 全部阶段跑完，集群已 restore 到 v2(g1fix),sha 一致。摘要见 `tpcds/report-run5.md`,方案 A 见 `tpcds/run5/variants.md`(DIFF 0)。审查记录：`review-b8-r1.md`。

## 2026-11-19 22:09 收尾(需求负责人)
- 按人的"按推荐，不push":D6 写进 docs/en 已知差异(`816c3ff363c`,[Doc]);后续项汇总到 `phase2-later.md`。没有 push(ahead 85)。

## 2026-11-20 10:00 已停(转入第 9 批)
- 进度:100%,当前步骤:第 8 批由需求负责人收尾完成;按 notes-b8 N6 转入第 9 批
- 做了:已读 N6——人对第 9 批选定"都用方案 A",`round(DOUBLE, d)` 选"一起改";实施 prompt 为 `IMPLEMENT-PROMPT-b9.md`,进度改写到 `progress-b9.md`,之后改读 `notes-b9.md`。已新建 progress-b9.md(首条"进行中"),定时读取切到 notes-b9。
- 下一步:源码冻结,等 notes-b9 的"审计交付"。
- 需要决定:无
- 已读 notes 到:N6(notes-b8)
