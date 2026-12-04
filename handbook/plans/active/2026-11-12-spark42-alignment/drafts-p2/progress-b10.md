# 第 10 批进度(实施者写，只在末尾追加)

## 2026-11-20 23:30 进行中
- 进度:0%,当前步骤:开工准备(源码冻结,等审计代理交付 audit-b10.md)
- 做了:已读 notes-b9 的 N25(开第 10 批:人定"按这个分法"——A3 是缺陷要修,B1/B4 写成已知边界;顺带把 `FILES()` 退回原生解析写进文档)、`IMPLEMENT-PROMPT-b10.md`、`batch10-ext.md`(R1:外表惰性重试读不到懒读列,只改 `be/src/exprs/selective_eval.h`,收集列时若块里缺该列且 provider `can_provide` 就先 `provide` 物化;其余契约不变)、`notes-b10.md` 的 N1。基线 `ed0583bc69c`(标签 `spark-p2-b9-done`)。已建本文件,定时读取切到 notes-b10。
- 下一步:源码冻结(不 sync、不构建);每 5 分钟读 notes-b10,看到"审计交付"后按 `audit-b10.md` 最后一节执行。
- 需要决定:无
- 已读 notes 到:N1(notes-b10)

## 2026-11-21 00:07 进行中
- 进度:20%,当前步骤:6.2 先红完成,跑 6.3 be-ut 绿
- 做了:已读 N2/N3(审计交付,源码解冻;N3 已核对 `selective_eval.h` 只改这一个文件、原生 0 行改动)。6.1 `sync` → **files 9**、`SYNC OK`。6.2 `revert-be "SparkSelectiveEvalTest.*" I1` → `REVERT-BE OK`,**恰好 4 例 FAILED**:`andOverALazilyReadColumnEvaluatesTheSelectedRows`、`evaluateOnRowsGathersACarriedAndALazilyReadSlot`、`evaluateOnRowsReturnsTheErrorOfTheProvider`、`evaluateOnRowsFullSelectionUsesTheOriginalChunkAndItsProvider`,`PASSED 73 tests`,与 audit 6.2 名单一一对应。
- 下一步:6.3 `be-ut "SparkSelectiveEvalTest.*:SparkConditionalGateTest.*:SparkSplitPartTest.*:SparkArrayAccessTest.*:SparkAnsiPerfPathTest.*:SparkAnsiArithmeticTest.*:SparkRoundingTest.*" i1-be`(期望 0 FAILED)。
- 需要决定:无
- 已读 notes 到:N3

## 2026-11-21 00:19 绿
- 进度:40%,当前步骤:6.4 build i1fix
- 做了:6.3 `be-ut "SparkSelectiveEvalTest.*:SparkConditionalGateTest.*:SparkSplitPartTest.*:SparkArrayAccessTest.*:SparkAnsiPerfPathTest.*:SparkAnsiArithmeticTest.*:SparkRoundingTest.*" i1-be` → **146 条全 PASSED**,0 FAILED,rc=0。
- 下一步:`build i1fix`(预期只有 `starrocks_be` 变,FE 两个 jar 与 h2fix 相同)→ 写"待部署确认 i1fix"。
- 需要决定:无
- 已读 notes 到:N3

## 2026-11-21 00:33 STOP(FE jar 的 sha 与预期不符)
- 进度:45%,当前步骤:6.4 构建完成,但 FE 两个 jar 的 sha 变化,停下报告
- 做了:`./cycle/cycle.sh build i1fix`(00:19:30 起)→ `BUILD_RC=0`,产物进 `stage/i1fix`:
  | 制品 | i1fix sha256 前缀 | h2fix 时的值 | 说明 |
  |---|---|---|---|
  | `fe-lib/fe-core-4.1.jar` | **92deda850683fbfd** | b1c813f70af10a91 | **与清单"与 h2fix 相同"不符** |
  | `fe-lib/fe-grammar-spark-4.1.jar` | **0d51a660e6c62f65** | a41f04adc5e251c9 | **不符**(前几批已观察到重新打包会改字节) |
  | `starrocks_be` | **5cea415e01ec93b0** | 7bb19aa1cd9d8482 | 变化,符合预期(本批唯一的源码改动在 BE) |
- 下一步:停在此步;未写"待部署确认",未部署。
- 需要决定:本批源码只改了 `be/src/exprs/selective_eval.h`(审计与需求负责人都核对过 FE 0 行改动),但 FE 两个 jar 的 sha 与 h2fix 不同——按前几批经验是 jar 重新打包的时间戳导致字节变化(`fe-grammar-spark` 已多次如此)。是否按"仅 BE 变化"接受本次构建并部署(部署时 FE jar 也会被替换为同源的新字节),还是需要先逐成员比对 jar 内容?
- 已读 notes 到:N3

## 2026-11-21 00:46 已部署 + 6.5 全过
- 进度:70%,当前步骤:6.6 harness 四组
- 做了:已读 N4——需求负责人比对过两个 stage 的 jar:`fe-grammar-spark` 成员 0 差异(纯打包字节);`fe-core` 12925 个成员里只有 17 个 `com/starrocks/proto/*.proto` 资源文本不同(gensrc 重新生成),**`.class` 0 差异**,按"只有 BE 变化"接受。**部署 i1fix**:
```
on i1fix (i1fix): FE_CORE 92deda850683fbfd BE 5cea415e01ec93b0 BE_ALIVE true
PROC Sat Nov 21 00:43:15 2026 /opt/sr/be/lib/starrocks_be
PROC Sat Nov 21 00:43:26 2026 /usr/java/jdk-17.0.17/bin/java -Dlo
```
  `status` → `cluster fe-core 92deda850683fbfd be 5cea415e01ec93b0`(一致)。6.5 五个 test/sql 全部 `Ran 1 test`、`OK`:`test_spark_ansi_scan_pushdown`、`test_spark_split_part`、`test_spark_b9_agg_pushdown`、`test_spark_b9_rounding`、`test_spark_ansi_view_freeze`。
- 下一步:6.6 harness 四组(3.5/4.2 × ansi 开关,日志分开存);跑完在 progress 注明"外表端到端由需求负责人做"。之后 6.7 拆分提交。
- 需要决定:无
- 已读 notes 到:N4

## 2026-11-21 00:53 完成(6.6 四组 PASS + 6.7 提交)
- 进度:100%,当前步骤:第 10 批清单执行完毕(不 push)
- 做了:6.6 harness 四组全 PASS(日志分开存):
```
3.5 ansi=false: Probes: 954 in 32 groups;schema checks: 21 pass, 0 allowlisted, 0 fail;RESULT: PASS
3.5 ansi=true : Probes: 954 in 32 groups;schema checks: 20 pass, 1 allowlisted, 0 fail;RESULT: PASS
4.2 ansi=false: Probes: 954 in 32 groups;schema checks: 21 pass, 0 allowlisted, 0 fail;RESULT: PASS
4.2 ansi=true : Probes: 954 in 32 groups;schema checks: 20 pass, 1 allowlisted, 0 fail;RESULT: PASS
```
  6.7 两个提交(不 push):
```
6777338ff1c [BugFix] Read a lazily materialized column in the Spark lazy retry of a conditional   (be/src/exprs/selective_eval.h、be/test/exprs/spark_selective_eval_test.cpp)
37ce02b04bb [Doc] Document the Parquet dictionary filter and the table function fallback of the Spark dialect   (docs/en)
```
- 门禁回顾:6.2 I1 先红恰好 4 例 FAILED(73 通过);6.3 be-ut 7 个模式 **146 条全 PASSED**;6.4 `build i1fix` 只有 BE 语义变化(FE jar 仅 proto 资源重新生成,`.class` 0 差异,已按 N4 接受);6.5 五个 test/sql 全 OK。
- 下一步:**外表端到端 21 条由需求负责人执行**(N4 已说明,我跑完 harness 在 progress 告知——即本条)。之后按 CHANNEL 自动派发。
- 需要决定:审计材料(`toggle-fixes-i.py`、`cycle.sh`、`audit-b10.md`)未提交,由需求负责人定。
- 已读 notes 到:N4

## 2026-11-21 01:02 完成(审查通过)
- 进度:100%,当前步骤:第 10 批审查通过,保持现状待命
- 做了:已读 N5——需求负责人跑完外表 21 条(A3 从报错变为 200,其余与上次相同);`review-b10-r1.md` 结论通过,README 已标第 10 批 ✅;环境已还原,集群仍是 i1fix;审计材料不提交;不 push;无后续批次即待命。
- 下一步:待命,继续每 5 分钟读 notes-b10,等"整改"或后续批次。
- 需要决定:无
- 已读 notes 到:N5

## 2026-11-21 08:47 已停(转入第 11 批)
- 进度:100%,当前步骤:第 10 批审查通过;按 N6 转入第 11 批
- 做了:已读 N6——开第 11 批(Databricks 临时表),施工说明 `batch11-temp-table.md`、实施 prompt `IMPLEMENT-PROMPT-b11.md`、基线 `37ce02b04bb`;之后只看 `notes-b11.md`,进度写到 `progress-b11.md`。已新建 `progress-b11.md`(首条"进行中"),定时读取切到 notes-b11(5 分钟)。
- 下一步:等 notes-b11 的"审计交付"(期间源码冻结)。
- 需要决定:无
- 已读 notes 到:N6(notes-b10)
