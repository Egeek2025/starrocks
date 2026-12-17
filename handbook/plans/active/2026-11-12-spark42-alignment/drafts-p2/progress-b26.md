# 第 26 批进度(只在末尾追加)

## 2026-12-17 13:41 开始
- 状态:进行中
- 进度百分比:5%
- 当前步骤:第 1 步 同步(cycle.sh sync)
- 做了:读 notes-b26 N1 与 audit-b26 第 5 节;范围:分页 LIMIT/OFFSET 端到端验证与取值检查修复(Y1、Y2,只改 Spark 方言 SparkRelationBuilder)、不降级端到端用例、参数文档(en/zh);撤改项 Y1/Y2;cycle.sh 已支持 Y 项
- 下一步:sync → fe-ut 6 个类(绿)→ revert Y1/Y2(红)→ checkstyle → build b26fix → deploy b26fix(默认放行)→ sql-record 与回放(b26×2、b24、b23)→ harness(b26_paging,3.5/4.2 × ansi 关/开)
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-17 13:44 第 2 步 FE 单测绿
- 状态:进行中
- 进度百分比:20%,当前步骤:第 3 步 revert Y1/Y2
- 做了:sync + sync --check(148 文件 sha256 一致);fe-ut 6 个类 rc=0,84 例全过(BUILD SUCCESS):SparkOffsetTest 8、SparkDowngradeScopeTest 27、SparkDowngradeTest 8、SparkDowngradeScopeCompletenessTest 2、SparkParserTest 12、SparkVersion42ParserTest 27
- 下一步:revert Y1、Y2(各需 RED)→ checkstyle → build b26fix → deploy b26fix → status
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-17 13:44 revert Y1 被 busy_check 拦住(其他项目 spark-shell),用 ALLOW_BUSY=1 重跑
- 状态:进行中
- 进度百分比:22%,当前步骤:第 3 步 revert Y1/Y2(重跑)
- 做了:第一次 revert Y1:off 后 fe-ut 被 busy_check 拦住(hpdev 上有 /home/app/sparkport-bench 的 spark-shell 在跑),原文 `STOP: hpdev 上还有构建/测试在跑(上面),等它结束或报给需求负责人`;toggle 已 on 回,无 REVERTED 残留,SYNC OK。按既有约定(ALLOW_BUSY=1,非性能测试)设置后重跑
- 下一步:revert Y1、Y2 → checkstyle → build b26fix → deploy b26fix → status
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-17 13:47 读 N2:巡检规则(每 5 分钟看 notes-b26 新条目与新批次 notes-bNN.md)
- 状态:进行中
- 进度百分比:22%,当前步骤:第 3 步 revert Y1/Y2(ALLOW_BUSY=1 重跑中,正在跑 SparkOffsetTest 的 fe-ut)
- 做了:读 N2:开每 5 分钟巡检,看 notes-b26.md 末尾新 N 条目与是否有新批次 notes-bNN.md(含 N1 开工说明),有就照办、没变化不汇报;规则见 README「减少返工」第 4 条。原 5 分钟轮询已改为该巡检
- 下一步:等 revert Y1/Y2 → checkstyle → build b26fix → deploy → status → sql-record/回放 → harness
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-17 13:54 第 3–5 步通过,已部署 b26fix
- 状态:进行中
- 进度百分比:50%,当前步骤:第 6 步 test/sql(sql-record 两个新用例 + 回放)
- 做了:ALLOW_BUSY=1 重跑后 revert Y1、Y2 都通过(脚本走完打印 ALL DONE);checkstyle 通过;build b26fix 成功,deploy b26fix:FE_CORE **df071de119a9147a**,BE **ca86d22dd06352ec**(BE 未变);status 集群一致
- 下一步:sql-record test_spark_b26_paging、test_spark_b26_no_downgrade → 核对 R 与 T → 回放 b26×2、b24、b23 → harness b26_paging(3.5/4.2 × ansi 关/开)
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-17 13:58 第 6 步 test/sql 通过,开始 harness
- 状态:进行中
- 进度百分比:80%,当前步骤:第 6 步 harness `--only b26_paging`(3.5/4.2 × ansi 关/开)
- 做了:
  1. sql-record test_spark_b26_no_downgrade:rc=0 `1 OK`;sql-record test_spark_b26_paging:rc=0 `1 OK`(数秒即完成,无超时)
  2. 回放四组全部 `1 OK`:test_spark_b26_no_downgrade、test_spark_b26_paging、test_spark_b24_size_constructor、test_spark_b23_views
  3. R 与 T 注释逐条核对一致:no_downgrade 的 PARSE_SYNTAX_ERROR 位置与提示文本、5 15、show tables 空;PAGING 的 60000 60000 0(两段)、101/35586 等各条、4 条 `b26_err_*` 与 `b26_err_sum` 均为错误(IS_NEGATIVE 带 offset/limit 说明,DATA_TYPE 带 BIGINT,SUM_OF_LIMIT_AND_OFFSET_EXCEEDS_MAX_INT),`offset 2 + 3` 为 not supported(已知差异)
- 下一步:harness b26_paging 3.5/4.2 × ansi 关/开;全一致后停在拆分提交前
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-17 14:00 暂停(STOP):harness b26_paging 两条探针行序不一致
- 状态:暂停(STOP),等需求负责人(未加 allowlist,未继续)
- 进度百分比:92%,当前步骤:第 6 步 harness(--only b26_paging,3.5/4.2 × ansi 关/开)
- 做了:
  1. 3.5 ansi=false / ansi=true:p19 a0 e7,b26_paging FAIL,各 1 条差异
  2. 4.2 ansi=false / ansi=true:p18 a0 e7,b26_paging FAIL,各 2 条差异
  3. 原文(LEGACY/CORRECTED 相同):
```
3.5: [FAIL] b26_join_after group=b26_paging side=sr
       {"row": 0, "column": "id", "type": "int", "spark": "'11'", "starrocks": "'13'"}
4.2: [FAIL] b26_join_after group=b26_paging side=sr
       {"row": 0, "column": "id", "type": "int", "spark": "'11'", "starrocks": "'14'"}
     [FAIL] b26_union_pages group=b26_paging side=sr
       {"row": 0, "column": "id", "type": "int", "spark": "'3'", "starrocks": "'1027'"}
```
  4. 实际行(4.2 ansi 的 jsonl):
     - b26_join_after:Spark `11,12,13,14`;SR `11,12,14,13`(多重集相同,行序不同)
     - b26_union_pages:Spark `3,4,5,1027,1026`;SR `1027,1026,3,4,5`(多重集相同,行序不同)
  5. 定位(只读):探针 `b26_join_after`(第 24 行)、`b26_union_pages`(第 26 行)外层没有 ORDER BY;run.py 的 1640 行只有 collect 组按多重集比较(`multiset = group == "collect"`),b26_paging 按行序比较,所以只是无序结果的顺序差异;同名单测里 test/sql 的两条都带 `order by a.id` / `order by id`,R 也一致
- 下一步:等 notes-b26(疑为探针需要加外层 ORDER BY,或 run.py 行为另说);未改探针、未加 allowlist、未拆分
- 需要决定:`b26_join_after` / `b26_union_pages` 探针怎么处理(加排序或接受为文本差异)
- 已读 notes 到:N2

## 2026-12-17 14:14 读 N3:两条探针已加外层 ORDER BY,重跑 harness 并补 Y1/Y2 变红证据
- 状态:进行中
- 进度百分比:93%,当前步骤:重跑 harness `--only b26_paging`(3.5/4.2 × ansi 关/开)
- 做了:读 N3:定性为探针写法问题;负责人已给 `b26_join_after` 加 `order by a.id`、`b26_union_pages` 加 `order by id`,不加 allowlist;重跑 harness 中
- 下一步:harness 全过后,重跑 revert Y1/Y2 记录失败用例写入 progress,然后停在拆分提交前
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-17 14:20 harness 四组全过,补 Y1/Y2 变红证据,停在拆分提交前
- 状态:等待需求负责人审查(停在拆分提交前)
- 进度百分比:97%,当前步骤:第 6 步完成
- 做了:
  1. harness 重跑(探针加外层 ORDER BY 后)4 组全部 PASS:`b26_paging PASS p20 a0 e7`(3.5 ansi=false/true、4.2 ansi=false/true 均同)
  2. revert 变红证据(重跑 `revert` 捕获):
```
Y1: SparkDowngradeScopeTest.testOtherTriggersOfTheReproductionAreNotDowngraded:95
      precondition: the Spark parser cannot read select v1 from t0 limit -1 ==> Expected java.lang.RuntimeException to be thrown, but nothing was thrown.
    SparkOffsetTest.testLimitOrOffsetOfAnotherIntegerTypeIsRejected:101 Miss an exception for: select v1 from t0 order by v1 limit 2147483648
    SparkOffsetTest.testNegativeLimitOrOffsetIsRejected:89 Miss an exception for: select v1 from t0 order by v1 limit -1
    RED SparkOffsetTest / SparkDowngradeScopeTest, REVERT OK
Y2: SparkOffsetTest.testLimitAndOffsetMustNotSumAboveTheLargestInt:112 Miss an exception for: select v1 from t0 order by v1 limit 2147483647 offset 1
    RED SparkOffsetTest, REVERT OK
```
- 下一步:等需求负责人审查;按 §6 拆分 3 个提交
- 需要决定:拆分提交放行
- 已读 notes 到:N3

## 2026-12-17 14:29 按 N4 拆成 3 个提交(未 push)
- 状态:等待下一批 notes(保持巡检)
- 进度百分比:99%,当前步骤:提交完成
- 做了:
  1. `5e30919cfc6` [BugFix] Spark dialect: check LIMIT and OFFSET values as Spark does — **3 文件**:SparkRelationBuilder、SparkOffsetTest、SparkDowngradeScopeTest
  2. `e5006ac22ee` [Tool] Spark dialect: paging and no-downgrade tests (batch 26) — **9 文件**:test_spark_b26_paging(T/R)、test_spark_b26_no_downgrade(T/R)、probes/b26_paging.sql、toggle-fixes-y.py、audit-b26.md、cycle.sh、progress-b26.md(提交时的版本)
  3. 〔本提交〕[Doc] Spark dialect: session variables and configuration — docs/en 与 docs/zh 的 Spark_sql_dialect.md,并包含本条完成记录对 progress-b26.md 的更新
  - 每个提交说明末尾都有 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`;未 push;用显式路径 `git add`,提交前核对 `git diff --cached --stat`;cycle.sh 只有 Y 项、docs 只有会话变量一节
- 下一步:无;保持巡检等下一批 notes
- 需要决定:无
- 已读 notes 到:N4
