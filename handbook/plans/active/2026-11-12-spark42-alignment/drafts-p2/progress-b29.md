# 第 29 批进度(只在末尾追加)

## 2026-12-17 19:24 开始
- 状态:进行中
- 进度百分比:5%
- 当前步骤:第 1 步 同步(cycle.sh sync)
- 做了:读 notes-b29 N1 与 audit-b29 第 7 节、第 10 节(4、5、8、9、10 节);范围:Spark 日期模式按 Spark 默认策略(3.5 EXCEPTION、4.2 CORRECTED)以 DateTimeFormatter 规则解析与格式化(新 BE spark_datetime_formatter,LEGACY 与原生不动);一参 unix_timestamp(string) 按策略;harness SR 侧按策略各跑一次;DT1–DT6 撤改项(FE 用 revert,BE 项 DT2–DT4 与 DT5 BE 部分用 revert-be)
- 下一步:sync → 先 be-ut("SparkDateFunctionsTest.*:SparkDateTimeFormatterTest.*")→ fe-ut 15 个类 → revert DT1–DT6 → checkstyle → build/deploy b29fix → test/sql 录制与回放 → 回放子集 → harness(test_allowlist、四组全量、prune/update、重跑)
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-17 19:25 第 1 步同步完成,开始 be-ut
- 状态:进行中
- 进度百分比:10%,当前步骤:be-ut "SparkDateFunctionsTest.*:SparkDateTimeFormatterTest.*"
- 做了:sync + sync --check(166 文件 sha256 一致);检查改动:be 7、gensrc 1、fe 7、docs en/zh、harness run.py/test_allowlist/README、probes/b29_datetime_patterns.sql、test/sql/test_spark_b29_datetime_patterns、toggle-fixes-dt.py;FE 测试类 SparkRaisingFunctionsTest 不存在,已从列表去掉(14 个类)
- 下一步:be-ut → fe-ut 14 个类 → revert DT1–DT6(含 revert-be)→ checkstyle → build/deploy b29fix → test/sql → harness
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-17 19:38 第 2 步 be-ut 绿,开始 fe-ut
- 状态:进行中
- 进度百分比:20%,当前步骤:fe-ut 14 个类(b29-fe-green)
- 做了:be-ut "SparkDateFunctionsTest.*:SparkDateTimeFormatterTest.*" b29-be-green:rc=0,[ PASSED ] 40 tests
- 下一步:fe-ut → revert DT1–DT6 → checkstyle → build/deploy b29fix → test/sql → harness
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-17 19:43 第 3 步 FE 单测绿,开始 revert DT1–DT6
- 状态:进行中
- 进度百分比:30%,当前步骤:revert DT1–DT6(FE 项用 revert,BE 项用 revert-be)
- 做了:fe-ut 14 个类 b29-fe-green:rc=0,151 例全过(BUILD SUCCESS),含 SparkB29DatetimePatternsTest 5、SparkDateTimeFormatAlignmentTest 14、SparkDateTimeFoldingTest 5、SparkTryFunctionVersionTest 7
- 下一步:revert DT1(FE)、DT2/DT3/DT4(revert-be)、DT5(FE;audit §5 注明 BE 一半没有单测)、DT6(FE)→ checkstyle → build b29fix → deploy → status
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-17 19:56 DT1–DT6 撤改全部变红,开始 checkstyle 与构建
- 状态:进行中
- 进度百分比:45%,当前步骤:checkstyle → build b29fix → deploy → status
- 做了:撤改结果(方法吻合 audit §5/§10):
  - DT1(FE revert SparkB29DatetimePatternsTest):4 Failures(testExceptionPolicyRaisesInEveryEvalMode、testFormattingTakesThePolicy、testOneArgumentUnixTimestampOfAStringFollowsThePolicy、testParsingTakesThePolicyBeforeTheEvalMode)→ RED,REVERT OK
  - DT2(revert-be SparkDateTimeFormatterTest.*):6 个方法红(parsesTheFraction…、parsesStrictlyAndWholly、placesTheWallClock…、exceptionPolicyRaises…、patternErrorsFollowSpark、invalidConstantPattern…),REVERT-BE OK
  - DT3(revert-be):3 个红(patternErrorsFollowSpark、formatsLikeDateTimeFormatter、fromUnixtimeFormatsTheInstant),REVERT-BE OK
  - DT4(revert-be):1 个红(exceptionPolicyRaisesWhenOnlyTheLegacyParserAccepts),REVERT-BE OK
  - DT5(FE revert SparkB29DatetimePatternsTest,同时撤掉 FE 与 BE 编辑;audit §5 注明 BE 一半没有单测):2 Failures(testExceptionPolicyRaisesInEveryEvalMode、testOneArgumentUnixTimestampOfAStringFollowsThePolicy)→ RED,REVERT OK
  - DT6(FE revert SparkB29DatetimePatternsTest,SparkDateTimeFoldingTest):4 Failures(testConstantsStillFoldUnderEveryPolicy、testDayPartitionsArePruned、testFromUnixtimeFoldsLikeTheBackend、testToDateFoldsLikeTheBackend)→ RED,REVERT OK
- 下一步:checkstyle → build b29fix → deploy b29fix(默认放行)→ status → test/sql 录制与回放 → 回放子集 → harness(test_allowlist、四组全量、prune/update、重跑)
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-17 20:15 checkstyle/构建部署通过,开始 test/sql
- 状态:进行中
- 进度百分比:55%,当前步骤:sql-record test_spark_b29_datetime_patterns
- 做了:checkstyle:0 violations,BUILD SUCCESS;build b29fix + deploy b29fix:FE_CORE **9dc7a4aea3346e3a**,BE **3eb681606f6d1036**,status 一致,进程 20:13:19/20:13:30
- 下一步:sql-record → 对照 T 注释 → 回放 b28、b27、b26、b24 → 回放子集 → harness
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-17 20:17 暂停(STOP):sql-record 的 R 与 T 注释不一致(一处结果 + 三条缺结果记录)
- 状态:暂停(STOP),等需求负责人
- 进度百分比:60%,当前步骤:test/sql 录制后逐条对照
- 做了:sql-record test_spark_b29_datetime_patterns rc=0 `1 OK`;逐条对照 T 注释,大部分一致(K5/K3/optional、K4 常量模式、yy、zones、EXCEPTION 报错、格式化的 S/Q/F/z 等、4.2 CORRECTED 各条、LEGACY 段都一致),两处问题:
  1. **一处结果不一致**:T 第 25–26 行的 `select to_timestamp('2024-01-05 25:00', 'yyyy-MM-dd HH:mm'), to_timestamp('2024-01-05 10 PM', 'yyyy-MM-dd HH a'), to_date('2024-02-29 200', 'yyyy-MM-dd DDD'), to_date('2024-366', 'yyyy-DDD'), to_date('2023-366', 'yyyy-DDD'), to_date('060', 'DDD');`
     - T 注释期望:`STRICT resolution: NULL NULL NULL 2024-12-31 NULL 1970-03-01`
     - R 录到:
```
E: (1064, '[INCONSISTENT_BEHAVIOR_CROSS_VERSION.PARSE_DATETIME_BY_NEW_PARSER] You may get a different result due to the upgrading to Spark >= 3.0: Fail to parse \'2024-01-05 10 PM\' in the new parser. You can set "spark.sql.legacy.timeParserPolicy" to "LEGACY" to restore the behavior before Spark 3.0, or set to "CORRECTED" and treat it as an invalid datetime string.: BE:11001')
```
     即第二个表达式 `to_timestamp('2024-01-05 10 PM', 'yyyy-MM-dd HH a')` 报了 INCONSISTENT_BEHAVIOR_CROSS_VERSION.PARSE_DATETIME_BY_NEW_PARSER,而 T/audit §2.1 的 Spark 默认期望是 NULL
  2. **三条 `select unix_timestamp...` 在 R 里没有结果记录**(statement 后面直接是下一条;原因是 `test/lib/skip.py` 的 `skip_res_cmd` 含 `"select unix_timestamp"`,sql-tester 跳过记录其结果):T 注释的三条期望(`unix_timestamp: 1704449472 -1 0`、单参/两参报 INCONSISTENT_BEHAVIOR_CROSS_VERSION、4.2 报 CANNOT_PARSE_TIMESTAMP)在 R 中无对应结果,无法核对
- 下一步:等 notes-b29 判断两处如何处理;未跑回放、未跑 harness、未拆分
- 需要决定:上面第 1 条是 BE 解析器的缺陷还是预期;第 2 条 skip 列表是否处理(不改 T/R)
- 已读 notes 到:N1

## 2026-12-17 20:48 读 N2:BE 时字段核对已改并加 DT7/DT8,按 §11.4 重跑(构建名 b29fix2)
- 状态:进行中
- 进度百分比:62%,当前步骤:sync → be-ut → revert-be DT7、DT8
- 做了:读 N2 与 audit §11:第 1 处是 BE 缺陷(`resolve_civil_fields` 不核对时字段,EXCEPTION 复核过宽;新引擎 `HH`/`hh` 同类),已修并加 DT7、DT8;第 2 处是 sql-tester 对 `select unix_timestamp` 开头语句的结果跳过,T 已改为 `select cast(unix_timestamp(...) as bigint)` 并加时字段一致性用例;探针加 b29_hour_conflict、b29_hour_agree;FE 未改,DT1/DT5/DT6 与 FE 单测不重跑;构建名改用 b29fix2
- 下一步:sync → be-ut → revert-be DT7/DT8 → build/deploy b29fix2 → status → sql-record 并对照 T → 回放 b28/b27/b26/b24 → 子集回放 → harness §10.4
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-17 20:50 be-ut 绿,开始 revert-be DT7、DT8
- 状态:进行中
- 进度百分比:66%,当前步骤:revert-be DT7、DT8
- 做了:be-ut "SparkDateFunctionsTest.*:SparkDateTimeFormatterTest.*" b29-be-green2:rc=0,[ PASSED ] 41 tests
- 下一步:revert-be DT7、DT8 → build/deploy b29fix2 → status → sql-record 对照 T → 回放 b28/b27/b26/b24 → 子集回放 → harness
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-17 20:52 DT7/DT8 撤改变红,开始构建 b29fix2
- 状态:进行中
- 进度百分比:70%,当前步骤:build b29fix2 → deploy → status
- 做了:revert-be DT7:2 FAILED(legacyParsingRejectsConflictingHourFields、exceptionPolicyRaisesWhenOnlyTheLegacyParserAccepts),REVERT-BE OK;revert-be DT8:2 FAILED(parsesStrictlyAndWholly、exceptionPolicyRaisesWhenOnlyTheLegacyParserAccepts),REVERT-BE OK
- 下一步:build/deploy b29fix2 → status → 备份并移走旧 R 后重录 test_spark_b29_datetime_patterns 并对照 T → 回放 b28/b27/b26/b24 → 子集回放 → harness
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-17 20:57 b29fix2 已部署,重录通过,开始回放四组 test/sql
- 状态:进行中
- 进度百分比:76%,当前步骤:回放 b28、b27、b26、b24
- 做了:build b29fix2 + deploy b29fix2:FE_CORE **661fb096e11991f7**,BE **ae04230dd247b47b**,status 一致,进程 20:55:59/20:56:10;备份并移走旧 R,重录 test_spark_b29_datetime_patterns rc=0 `1 OK`;R 与 T 注释逐条一致(含修正的 STRICT 行 `None None None 2024-12-31 None 1970-03-01`、时字段一致性行、三条 `unix_timestamp` 结果 1704449472 -1 0 / 报错、LEGACY 段)
- 下一步:回放 b28/b27/b26/b24 → 回放子集(audit-b27 2.2 节)→ harness §10.4
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-17 20:58 test/sql 回放 4 组 OK,开始回放子集
- 状态:进行中
- 进度百分比:82%,当前步骤:回放子集(存 b29/replay)
- 做了:回放 4 组全部 `1 OK`:test_spark_b28_replay_defects、test_spark_b26_paging、test_spark_b26_no_downgrade、test_spark_b24_size_constructor(test/sql 下无 b27 目录)
- 下一步:回放子集 s35/s42a 与 b28fix 基线(3.5 1065、4.2 1233)比较 → harness §10.4
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-17 21:03 回放子集通过,开始 harness §10.4
- 状态:进行中
- 进度百分比:86%,当前步骤:harness 四组全量(先只看结果,不改 allowlist)
- 做了:`test_allowlist.py` 44 个通过;回放子集存 `b29/replay/s35-b29fix.*`、`s42a-b29fix.*`;总数 3.5 **1087**(b28 基线 1065)、4.2 **1255**(基线 1233);只有 date(56→57/55→56)与 timestamp(34→55/28→49)上升,其余文件无变化
- 下一步:harness 四组全量(3.5/4.2 × ansi 关/开)→ 核对 LEGACY 与 b28fix 相同 → `--prune-allowlist --update-allowlist` 四组并贴出删/增/漂移 → 停在拆分提交前
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-17 21:06 读 N3:剩余步骤并行;重起 harness 四组全量(按 ansi 两轮,每轮 3.5/4.2 两路)
- 状态:进行中
- 进度百分比:86%,当前步骤:harness 四组全量,ansi=false 轮(3.5 与 4.2 并行)
- 做了:读 N3(README「减少返工」第 5 条):回放子集已跑完(本次 s35/s42a 都已完成,无需重跑);harness 四组全量按 ansi 分两轮、每轮 3.5 与 4.2 两路同时跑(后台 & 加 wait,各写各日志,不超过两路);`--prune-allowlist --update-allowlist` 重整与复跑一律串行。刚起的串行首组尚未出结果,已停止并按规则重起并行两轮
- 下一步:ansi=false 轮(3.5/4.2 并行)→ ansi=true 轮(3.5/4.2 并行)→ 核对 LEGACY 与 b28fix 相同、CORRECTED 差异分类 → prune/update(串行)并贴出删/增/漂移 ← STOP
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-17 21:45 harness 四组全量完成,开始串行 prune/update allowlist
- 状态:进行中
- 进度百分比:90%,当前步骤:四组各跑 --prune-allowlist --update-allowlist(串行)
- 做了:四组全量(两轮并行)均 rc=1(需人工决定);summary 数字与 side 分类:
  - 3.5 ansi=false:LEGACY 3 条(全 allowlist drift:v42_date_minus_*);CORRECTED 218(sr 2:dt_unix_timestamp_1、i2_review_date_year_zero;allowlist 3;stale 213)
  - 4.2 ansi=false:LEGACY 4 条(含 v42_date_plus_null drift);CORRECTED 218(sr 2 同上?;allowlist 4;stale 212)
  - 3.5/4.2 ansi=true:LEGACY 45/46 条(多为既有 sr/spark 差异: b15/b18/matrix_edges/p0/p1 等与 b29 无关;allowlist 3/4 drift;stale 2 v42_date_int*),CORRECTED 254(sr 32/26、spark 9/15、allowlist 4/5、stale 209/208);无 harness 侧失败
  - 结论:ANSI 关时 LEGACY 仅既有 drift;ANSI 开时差异都是与本批无关的既有项,未见 b29 引入的新 LEGACY 失败;CORRECTED 的 stale 为旧 spark 侧日期条目(待 prune)
- 下一步:prune/update 四组(串行)→ 核对 allowlist.csv 的 git diff(删除的键数、新增行、drift)→ 贴出来停下等需求负责人
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-17 22:52 暂停(STOP):prune/update 完成,贴出删/增/漂移等需求负责人
- 状态:暂停(STOP),等需求负责人(TODO 行 reason 未写)
- 进度百分比:95%,当前步骤:allowlist 重整完成,停在审查前
- 做了:按 §10.4 串行跑四组 `--prune-allowlist --update-allowlist`(结果文件仍在 tools/spark-compat/diff/results)
  1. **删除(prune)**:四组分别删 stale 条目 213 / 212 / 211 / 210 条,合计 **846** 条;`git diff tools/spark-compat/diff/allowlist.csv`: **846 deletions, 166 insertions**。删掉的键主要是 `policy=CORRECTED, side=spark` 的旧日期条目(dt_date_format_common、dtf_to_date_S、fmt_*、parse_*、ycount_*、pre1582_*、dt_dst_* 等),与 audit §10.2 预期一致
  2. **新增 TODO 行 166 条**(reason 均为 `TODO: verify and justify`,未自行填写):
     - 3.5 ansi=false:2 行 —— `dt_unix_timestamp_1,3.5,false,CORRECTED,sr`、`i2_review_date_year_zero,3.5,false,CORRECTED,sr`
     - 4.2 ansi=false:2 行 —— 同两条 4.2
     - 3.5 ansi=true:81 行 —— 42 个探针 × (LEGACY,CORRECTED) 或单策略:CORRECTED/sr 的 `dt_unix_timestamp_1`;其余为 LEGACY+ CORRECTED 探针:b15_mfe_{column_zero,float_neg_zero,neg_zero_key,zero_dup}、b18_{cast_ts_dbl,cast_ts_frac,datepart_types,extract_dow,fl_const,fl_neg_zero,gl_zero_col,gl_zero_col3,nan_between,nan_cmp_const_lhs,nan_cmp_const_rhs,nan_cmp_float,nan_float_int,nan_where_gt}(sr)、b18_rej_bool_pos(spark)、b22_nested(sr)、me_date_max_add_{col,const}(sr)、me_str_{nan,neginf,negzero,posinf}_div_{col,const}(spark)、p0_{encode_other,to_json_options}(sr)、p1_{median_window,now_typeof,pc_disc,pc_window,pd_desc,pd_even,pd_points,pd_types}(sr)
     - 4.2 ansi=true:81 行 —— 39 个探针 × 两策略:同 3.5 但更少若干(无 b15_mfe_column_zero/float_neg_zero/zero_dup、b18_cast_ts_*、me_str_* 同、p0 仅 to_json_options),另加 `me_d38_{min,max}_{neg,abs}_{col,const}(spark)`、`b18_rej_bool_pos`、`me_str_*`
     - 注:这些 TODO 大部分是 **ansi=true 的既有差异**(b15/b18/p0/p1/matrix_edges 等,与本批日期改动无关),不是 audit 10.2 预计的"只有 4.3 已知差异";只有 ansi=false 的 4 行(dt_unix_timestamp_1、i2_review_date_year_zero)属日期改动相关(详见下条 drift)
  3. **漂移条目(drift, --update-allowlist 不能吸收,仍需人工决定)**:按运行列出(side=allowlist):
     - 3.5 ansi=false:LEGACY/CORRECTED 各 3 条: `v42_date_minus_date_interval`、`v42_timestamp_minus_timestamp_interval`、`v42_date_minus_timestamp_interval`
     - 4.2 ansi=false:LEGACY/CORRECTED 各 4 条:同上 3 条 + `v42_date_plus_null`
     - 3.5 ansi=true:LEGACY 3 条(同上);CORRECTED 4 条(同上 3 条 + `i2_review_date_year_zero`)
     - 4.2 ansi=true:LEGACY 4 条(同 4.2 false);CORRECTED 5 条(同上 4 条 + `i2_review_date_year_zero`)
     - 详情:v42_date_*_interval 的 drift 是错误文本从 `Spark interval result is not supported yet: '2026-11-12' - '2026-11-01'` 变成带括号 `('2026-11-12' - '2026-11-01')`(推测来自第 23 批 SparkErrorText/第 27 批改动,不是本批);`v42_date_plus_null` 同;`i2_review_date_year_zero` 仅在 ansi=true CORRECTED:expect error `[CANNOT_PARSE_TIMESTAMP] Unparseable date: "0000-01-05"`,actual `rows: [[null]]`(与第 4.3 节"年份超范围"一致)
  4. 重整后各 run 的 RESULT 行:`RESULT: FAIL (6 / 8 / 7 / 9 drifted/stale/harness failures need a manual decision)`(即上述 drift 条目;无 harness 侧失败)
- 下一步:等需求负责人处理 TODO 行 reason 与 drift 条目;之后按 §10.4 第 3 步复核四组全量(此时应 PASS 或仅余人工接受项)、再停在拆分提交前
- 需要决定:TODO 行的 reason 如何写(尤其 162 条 ansi=true 既有差异是否都接受);drift 条目(4/8/7/9)怎么改
- 已读 notes 到:N3

## 2026-12-18 07:33 读 N4:allowlist 已审完,复核四组全量(两轮并行,不改 allowlist)
- 状态:进行中
- 进度百分比:96%,当前步骤:harness 四组全量复核(ansi=false 轮)
- 做了:读 N4 与 audit §12:846 删全部成立;166 TODO 中 130 写 reason、36 缺陷移出(me_str_*_div_* 32 条、b18_fl_const 4 条)、30 行漂移更新;文件无 TODO。按 N4 用两轮并行复核(不带 --update-allowlist/--prune-allowlist):期望 ansi=false 两组 PASS;ansi=true 两组各只剩 18 条 side=spark/sr(9 探针 × 2 策略:me_str_{nan,neginf,negzero,posinf}_div_{col,const}、b18_fl_const);漂移/stale/harness 侧均为 0
- 下一步:四组复核 → 核对结果 → 停在拆分提交前
- 需要决定:两个缺陷怎么处理由需求负责人回复
- 已读 notes 到:N4
## 2026-12-18 07:39 读 N5:N4 第 2 步改由需求负责人在 hpdev 跑
- 状态:进行中(等当前轮收尾后停)
- 进度百分比:97%,当前步骤:本机 ansi=false 轮(3.5/4.2 并行)已跑到约 1400/3098,跑完后停,不再起 ansi=true 轮
- 做了:读 N5:N4 第 2 步四组全量复核不要在本机跑,需求负责人在 hpdev 新容器 sr-sparkcompat 跑(验证新环境 cycle.sh harness);本机已开始的跑完当前这一轮(ansi=false)就停下并记一笔;等 N6 贴出四组结果后直接进入拆分提交前审查停点
- 下一步:等本机 ansi=false 轮结束 → 停后台任务,记录结果;等待 N6
- 需要决定:无
- 已读 notes 到:N5
## 2026-12-18 07:51 按 N5 收尾:本机 ansi=false 轮已结束并停掉任务,未起完整 ansi=true 轮
- 状态:暂停(STOP,等 N6),本机 harness 已全部停止
- 进度百分比:97%,当前步骤:停在拆分提交前,等需求负责人 N6 贴出 hpdev 四组结果
- 做了:
  1. N5 要求本机已开始的跑完当前这一轮就停。本机 ansi=false 两路(3.5/4.2,并行,07:33 启动)跑完,结果 rc=1、`RESULT: FAIL (non-allowlisted differences above)`:
     - 3.5 ansi=false:LEGACY/CORRECTED 各 2 条: `agg_two_phase_dec`(aggregates, sr, rows [[null,null]])、`collect_list_str`(collect, sr, `ERROR 5502: Unknown table 'spark_diff.diff_t'`)
     - 4.2 ansi=false:LEGACY/CORRECTED 各 2 条: `agg_percentile`(aggregates, sr, rows [[null,null,null,null]])、`collect_list_str`(collect, sr, `Unknown table 'spark_diff.diff_t'`)
     - 漂移/stale/harness 侧均 0;失败均为 side=sr。
  2. 原因判断:与 hpdev 的 N4 复核重叠导致 harness 互相删建 `spark_diff` 表(正是 N5 说的干扰)。本机 results 目录里出现 `hp-verify/`(07:36-07:38,hpdev 的 `/workspace/.../hp-verify` 结果):其中 3.5 ansi=false 也有 3 条失败(`b16_map_column_key` sr `Unknown table 'spark_diff.diff_t'`、`b16_mfa_column_key` sr rowcount 1→0、`b16_map_column_dup` spark DUPLICATED_MAP_KEY),4.2 ansi=false `RESULT: PASS`。两边的 "Unknown table" 都指向同一现象:本机 07:33–07:50 与 hpdev 07:36–07:38 同时在跑。
  3. 本机 ansi=false 轮结束(07:50)后立即停掉后台任务;ansi=true 两路刚启动即被终止(log 仅 322 字节,停在 LEGACY `running 3098 of 3098 probes ...`),确认无 `run.py` 进程残留。本机不再跑任何 harness。
  4. 本机这轮失败数据因干扰无效,不据此判断 allowlist;`tools/spark-compat/diff/results/hp-verify/` 不是我的改动,未动。
- 下一步:等 N6;需求负责人在 hpdev 重跑(建议 3.5 ansi=false 重跑一次排除上述 3 条干扰失败)后,我直接进入拆分提交前审查停点
- 需要决定:本机这次干扰是否需要我做什么(目前已完全停止本机 harness)
- 已读 notes 到:N5
## 2026-12-18 08:08 读 N6:hpdev 独立集群复核通过,等 N7(b29fix3)
- 状态:进行中(等 N7),本机 harness 已停
- 进度百分比:98%,当前步骤:停在拆分提交前,等 N7 施工步骤(两个缺陷并入第 29 批,构建名 b29fix3)
- 做了:读 N6:
  1. 环境:以后 harness 与回放只在 hpdev 跑(`sr-sparkcompat-35`/`sr-sparkcompat-42` 两个常驻容器,各 32 核 80G,各自单 FE+单 BE,时区 UTC),用 `cycle.sh harness <3.5|4.2> <false|true> --tag <名字>`、`cycle.sh replay ...`;`cycle.sh deploy <name>` 后自动 `compat-deploy` 两个容器;本机不再跑 `run.py`/`replay.py`。
  2. 复核结果(b29fix2,`--tag b29-recheck2`):3.5/4.2 ansi=false 都 PASS;ansi=true 两组只剩 18 条(me_str_*_div_* side=spark、b18_fl_const side=sr,× LEGACY/CORRECTED);漂移/stale/harness 侧都是 0,与 N4 期望一致。
  3. 人定:两个缺陷发布前修,并入第 29 批;审计代理在改,施工步骤写在 N7(构建名 b29fix3),等 N7。
  4. 本机干扰不用处理;本机 `diff/results` 根目录被改动的结果文件不提交(该目录未被 git 跟踪,工作区无相关改变)。
- 下一步:等 N7 → 按 N7 执行(b29fix3)
- 需要决定:无
- 已读 notes 到:N6
## 2026-12-18 08:23 读 N7:开工 b29fix3(§12.4 两个缺陷修复)
- 状态:进行中
- 进度百分比:98%,当前步骤:按 N7 第 1 步 sync
- 做了:读 N7 与 audit §13:改动只在 FE(SparkFunctionRewriter、SparkExpressionAnalysis、SparkTypeCoercion、SparkExprBuilder、ConstantOperator;新单测 SparkB29StringDivideAndFloatConstantTest;撤改项 DT9/DT10;test/sql 新 test_spark_b29_string_divide_float、b18_semantics 改 b18_fl_const 行;allowlist 删 b18_fl_const 4 行;文档 en/zh);按顺序 s1 sync、s2 fe-ut b29-fe-green3、s3 revert DT9/DT10 应红、s4 checkstyle、s5 build/deploy/status b29fix3、s6 sql-record + 回放、s7 harness 四组(先 false 后 true,每轮两路并行)
- 下一步:s1 sync → sync --check
- 需要决定:无
- 已读 notes 到:N7
## 2026-12-18 08:28 STOP(N7 第 2 步):fe-ut b29-fe-green3 1 个失败
- 状态:暂停(STOP)
- 进度百分比:99%,当前步骤:s2 fe-ut 失败,等待需求负责人
- 做了:N7 第 1 步 `cycle.sh sync` + `sync --check` 通过(168 文件 sha256 一致)。N7 第 2 步 `cycle.sh fe-ut "<§13.4 20 个类>" b29-fe-green3`:rc=1,310 个测试中 1 个失败(其余 19 个类全过,含 SparkB29StringDivideAndFloatConstantTest 7 个中 6 个过)。
- 原始输出(容器 rc=1,日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-b29-fe-green3.log):
```
fe-ut b29-fe-green3 开始 2026-12-18 08:23:55,日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-b29-fe-green3.log
rc=1
Tests run: 17, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.930 s -- in com.starrocks.connector.parser.spark.SparkTypeCoercionFunctionTest
Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 3.483 s -- in com.starrocks.connector.parser.spark.SparkB29DatetimePatternsTest
Tests run: 9, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 3.814 s -- in com.starrocks.connector.parser.spark.SparkVersion42PlanTest
Tests run: 34, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.862 s -- in com.starrocks.connector.parser.spark.SparkFunctionAlignmentTest
Tests run: 13, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.789 s -- in com.starrocks.connector.parser.spark.SparkTypeCoercionAnalyzerTest
Tests run: 16, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 3.567 s -- in com.starrocks.connector.parser.spark.SparkP0FunctionsTest
Tests run: 13, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.127 s -- in com.starrocks.connector.parser.spark.SparkB16LeftoversTest
Tests run: 27, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 5.272 s -- in com.starrocks.connector.parser.spark.SparkParserBasicTest
Tests run: 10, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.248 s -- in com.starrocks.connector.parser.spark.SparkConstantFoldingTest
Tests run: 14, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 3.399 s -- in com.starrocks.connector.parser.spark.SparkDateTimeFormatAlignmentTest
Tests run: 13, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 3.921 s -- in com.starrocks.connector.parser.spark.SparkAnsiLazyEvaluationTest
Tests run: 28, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.151 s -- in com.starrocks.connector.parser.spark.SparkAnsiArithmeticRewriteTest
Tests run: 17, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.759 s -- in com.starrocks.connector.parser.spark.SparkTypeCoercionTest
Tests run: 19, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 3.979 s -- in com.starrocks.connector.parser.spark.SparkP1FunctionsTest
Tests run: 14, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 5.024 s -- in com.starrocks.connector.parser.spark.SparkOutputColumnNameTest
Tests run: 18, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.545 s -- in com.starrocks.connector.parser.spark.SparkB18SemanticsTest
Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.768 s -- in com.starrocks.connector.parser.spark.SparkStringCastTypeTest
Tests run: 7, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 3.466 s <<< FAILURE! -- in com.starrocks.connector.parser.spark.SparkB29StringDivideAndFloatConstantTest
Tests run: 13, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 3.552 s -- in com.starrocks.sql.optimizer.rewrite.scalar.FoldConstantsRuleTest
Tests run: 17, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.556 s -- in com.starrocks.sql.optimizer.operator.operator.ConstantOperatorTest
Failures: 
  SparkB29StringDivideAndFloatConstantTest.testFloatConstantWidensWithTheFloatValue:223->SparkTestBase.assertPlanContains:151 expected is: 0.10000000149011612 but plan is 
Tests run: 310, Failures: 1, Errors: 0, Skipped: 0
BUILD FAILURE
  mvn <args> -rf :fe-core
rc=0
```
- 失败定位:test 第 223 行(按源码行号)是 `assertPlanContains("select cast(cast(0.1D as float) as double) from t0", "0.10000000149011612");`(0.1 的第一条 assert 在第 222 行,已过;第 223 行失败;assertPlanContains 报 "expected is: 0.10000000149011612 but plan is " 后换行接 plan,cycle.sh 的 grep 只保留首行)。未改代码/测试/R,未继续后面步骤。
- 下一步:等需求负责人处理该失败
- 需要决定:testFloatConstantWidensWithTheFloatValue 第 223 行(`0.1D` 字面量 `cast(cast(0.1D as float) as double)`)未折成 0.10000000149011612,请处理
- 已读 notes 到:N7
## 2026-12-18 08:48 读 N8:失败已修(§13.5),从 sync 起重跑 b29fix3 验证
- 状态:进行中
- 进度百分比:99%,当前步骤:N8 第 1 步 sync
- 做了:读 N8:根因 ReduceCastRule 把 cast(cast(0.1D as float) as double) 合并(Spark 方言禁止中间为 FLOAT 的合并,DT10 加一处,另加两条列断言,T 加两行);从 N7 第 1 步重跑:sync/sync --check(fe 多 ReduceCastRule.java)→ fe-ut(类列表加 ReduceCastRuleTest)→ revert DT9/DT10 → checkstyle → build/deploy b29fix3 → test/sql → harness 四组 → 停拆分提交前
- 下一步:N8 s1 sync → sync --check
- 需要决定:无
- 已读 notes 到:N8
## 2026-12-18 08:54 STOP(N8 第 2 步):fe-ut b29-fe-green3b 仍有 1 个失败(移到第 224 行)
- 状态:暂停(STOP)
- 进度百分比:99%,当前步骤:s2 fe-ut 失败,等待需求负责人
- 做了:N8 第 1 步 sync/sync --check 通过(169 文件);fe-ut 首跑被 busy_check 拦住(别的项目 sparkport-bench java 进程,原文 `STOP: hpdev 上还有构建/测试在跑(上面),等它结束或报给需求负责人`),按既有约定 ALLOW_BUSY=1 重跑 b29-fe-green3b:rc=1,325 个测试中 1 个失败(其余 20 个类全过,含 ReduceCastRuleTest 15 例;N7 第 223 行失败已消失)。
- 原始输出摘要(容器 rc=1,日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-b29-fe-green3b.log):
```
Tests run: 7, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 4.080 s <<< FAILURE! -- in com.starrocks.connector.parser.spark.SparkB29StringDivideAndFloatConstantTest
Tests run: 15, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.630 s -- in com.starrocks.sql.optimizer.rewrite.scalar.ReduceCastRuleTest
Failures: 
  SparkB29StringDivideAndFloatConstantTest.testFloatConstantWidensWithTheFloatValue:224->SparkTestBase.assertPlanContains:151 expected is: 0.100000001490116120 but plan is 
Tests run: 325, Failures: 1, Errors: 0, Skipped: 0
BUILD FAILURE
  mvn <args> -rf :fe-core
```
- 失败定位:test 第 224 行 `assertPlanContains("select cast(cast(0.1 as float) as decimal(20,18)) from t0", "0.100000001490116120");`(第 222/223 行 `0.1`、`0.1D` → double 已通过;decimal(20,18) 仍不匹配,plan 后续行被 cycle.sh grep 截掉)。未改代码/测试/R,未继续后续步骤。
- 下一步:等需求负责人处理该失败
- 需要决定:第 224 行 `cast(cast(0.1 as float) as decimal(20,18))` 期望 0.100000001490116120 但仍不匹配
- 已读 notes 到:N8
## 2026-12-18 08:58 读 N9:第 224 行期望已改,从 sync 起重跑 N8
- 状态:进行中
- 进度百分比:99%,当前步骤:从 sync 起按 N8 重跑
- 做了:读 N9:第 224 行是测试期望写错(FLOAT 已按实际值拓宽,转 DECIMAL 在 BE 做,计划为 `spark_cast_decimal(0.10000000149011612, 20, 18, 0)`),已改为 `spark_cast_decimal(0.10000000149011612, 20, 18`;运行时值由 test_spark_b29_string_divide_float T 第 30 行录 R 核对;按 N8 重跑(fe-ut 类列表同 N8,被占时 ALLOW_BUSY=1),之后同 N7
- 下一步:sync → sync --check → fe-ut b29-fe-green3b
- 需要决定:无
- 已读 notes 到:N9
## 2026-12-18 09:03 STOP(N9 重跑):fe-ut b29-fe-green3b 仍有 1 个失败(移到第 228 行)
- 状态:暂停(STOP)
- 进度百分比:99%,当前步骤:s2 fe-ut 失败,等待需求负责人
- 做了:N9 后从 sync 重跑(sync/sync --check 通过,169 文件);ALLOW_BUSY=1 fe-ut b29-fe-green3b:rc=1,325 个测试中 1 个失败(第 224 行已通过;其余 20 个类全过,含 ReduceCastRuleTest 15 例)。
- 原始输出摘要(容器 rc=1,日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-b29-fe-green3b.log):
```
Tests run: 7, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 3.399 s <<< FAILURE! -- in com.starrocks.connector.parser.spark.SparkB29StringDivideAndFloatConstantTest
Failures: 
  SparkB29StringDivideAndFloatConstantTest.testFloatConstantWidensWithTheFloatValue:228->SparkTestBase.assertPlanContains:151 expected is: 339999995214436420000 but plan is 
Tests run: 325, Failures: 1, Errors: 0, Skipped: 0
BUILD FAILURE
  mvn <args> -rf :fe-core
```
- 失败定位:test 第 228 行 `assertPlanContains("select cast(cast(3.4e38 as float) as double) from t0", "339999995214436420000");`(0.1/0.1D → double、decimal(20,18) 通过;3.4e38 仍不匹配,plan 后续行被 cycle.sh grep 截掉)。未改代码/测试/R,未继续后续步骤。
- 下一步:等需求负责人处理该失败
- 需要决定:第 228 行 `cast(cast(3.4e38 as float) as double)` 期望 339999995214436420000 仍不匹配
- 已读 notes 到:N9
## 2026-12-18 09:17 读 N10:第 228 行期望已改,从 sync 起重跑 N8
- 状态:进行中
- 进度百分比:99%,当前步骤:从 sync 起按 N8 重跑
- 做了:读 N10:第 228 行同样是期望写法错(计划按科学计数法打印 DOUBLE `3.3999999521443642E38`,期望原写成十进制展开),已改为 `3.3999999521443642E38`;后面断言已核过;从 sync 起按 N8 重跑,之后同 N7
- 下一步:sync → sync --check → fe-ut b29-fe-green3b
- 需要决定:无
- 已读 notes 到:N10
## 2026-12-18 09:29 N10 重跑通过:fe-ut 全绿,DT9/DT10 red 通过,checkstyle 通过;开始 build b29fix3
- 状态:进行中
- 进度百分比:99%,当前步骤:N8 s5 build b29fix3(后台)
- 做了:
  1. `ALLOW_BUSY=1 cycle.sh fe-ut "<N8 21 类>" b29-fe-green3b`:rc=0,`Tests run: 325, Failures: 0, Errors: 0, Skipped: 0`,BUILD SUCCESS(SparkB29StringDivideAndFloatConstantTest 7 例、ReduceCastRuleTest 15 例全过)
  2. `revert "SparkB29StringDivideAndFloatConstantTest" DT9`:RED,失败方法正是预期三个(testAnsiStringDividePromotesToBigintWithAnIntegral:143、testAnsiStringDivideWithoutANumericPromotionFails:165、testTryArithmeticPromotesAStringWithoutRaising:181),恢复后 `REVERT OK` + SYNC OK
  3. `revert "SparkB29StringDivideAndFloatConstantTest" DT10`:RED,失败方法正是预期两个(testExponentLiteralIsADouble:246、testFloatConstantWidensWithTheFloatValue:222),恢复后 `REVERT OK` + SYNC OK
  4. `ALLOW_BUSY=1 cycle.sh checkstyle`:rc=0,`You have 0 Checkstyle violations.`,BUILD SUCCESS
  5. `ALLOW_BUSY=1 cycle.sh build b29fix3` 后台启动
- 下一步:build b29fix3 → deploy b29fix3(自动 compat-deploy 两个对照容器)→ status → s6 test/sql → s7 harness 四组 → 停拆分提交前
- 需要决定:无
- 已读 notes 到:N10
## 2026-12-18 09:35 N8 s5 完成:deploy b29fix3 成功,status 一致;开始 s6 sql-record
- 状态:进行中
- 进度百分比:99%,当前步骤:N8 s6 sql-record test_spark_b29_string_divide_float(后台)
- 做了:`deploy b29fix3`(自动 compat-deploy):共享集群 FE_CORE 2840d93c6afec0cf / BE ae04230dd247b47b(仅 fe-core 变化,BE 未变),进程 09:32 晚于构建 09:29;status:集群 fe-core 2840d93c6afec0cf be ae04230dd247b47b;SR-CLUSTER sr-sparkcompat-35/42 均 fe-core 2840d93c6afec0cf be ae04230dd247b47b alive true tz Etc/UTC
- 下一步:s6 sql-record test_spark_b29_string_divide_float → R 与 T 注释逐条对照 → 回放 b18/b29_datetime/b15/p0 → s7 harness 四组
- 需要决定:无
- 已读 notes 到:N10
## 2026-12-18 09:37 STOP(N8 s6):sql-record test_spark_b29_string_divide_float 已录,但与 T 注释有 1 处不一致
- 状态:暂停(STOP)
- 进度百分比:99%,当前步骤:s6 新用例 R 与 T 注释对照发现不一致,等待需求负责人
- 做了:`cycle.sh sql-record sql/test_spark_b29_string_divide_float`:rc=0、`1 OK`,生成 `test/sql/test_spark_b29_string_divide_float/R/test_spark_b29_string_divide_float`(3977 字节)。逐条对照 R 与 T 注释:
  - 错误类(`CAST_INVALID_INPUT`、`DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE`)与 T 注释一致;
  - TRY 形式(`try_divide('1.5',2)` 等 = None)、列的 TRY、FLOAT 常量拓宽前三项、decimal(20,18)=0.100000001490116120、指数/列值等与 T 注释一致;
  - **不一致 1 处(值不同)**:T 注释 `-- FLOAT constants: ... 16777216 3.3999999521443642E38` 中第 5 个表达式
    `cast(cast(16777217 as float) as bigint)` Spark 期望 **16777216**,R 实测 **16777217**。
    原始 R 行:
```
select cast(cast(0.1 as float) as double), cast(0.1 as float) + 0.1D, cast(0.1 as float) = 0.1D, cast(cast(0.1 as float) as decimal(20,18)), cast(cast(16777217 as float) as bigint), cast(cast(3.4e38 as float) as double);
-- result:
0.10000000149011612	0.20000000149011612	0	0.100000001490116120	16777217	3.3999999521443642e+38
```
  - **格式差异(供确认)**:T 注释写 `16777216`,R 打印 `16777216.0`(两处 `cast(cast(16777216 + id as float) as double)`);T 注释写 `3.3999999521443642E38`,R 打印 `3.3999999521443642e+38`(大小写/e+)。另 R 的 `CAST_INVALID_INPUT` 报错文本尾部带 `backend [id=11001] [`,错误类正确。
- 下一步:未继续回放(b18 等)与 harness;等需求负责人确认这处不一致/格式
- 需要决定:`cast(cast(16777217 as float) as bigint)` R=16777217 vs T 注释 Spark=16777216 如何处理;`16777216.0` 与 `e+38` 格式差异是否接受
- 已读 notes 到:N10
## 2026-12-18 09:48 读 N11:开工 b29fix4(FLOAT 常量转整数折叠修复 §13.6)
- 状态:进行中
- 进度百分比:99%,当前步骤:N11 s1 sync
- 做了:读 N11:根因 foldConstantIntegralCast/constantIntegral/constantFloating,已修(含 ANSI 关无穷值折成 0),DT10 加 3 处,单测加 5 条,T 在 4.2 ANSI 关加一行;顺序:sync → fe-ut(同 N8 列表) → revert DT9/DT10(DT10 应红方法仍是 testFloatConstantWidensWithTheFloatValue、testExponentLiteralIsADouble) → checkstyle → build/deploy/status b29fix4 → 删已录 R 重录并逐条对照 T(打印格式差异照旧接受;新行期望 `0 3 16777216 2147483647 -9223372036854775808`) → b18/b29_datetime/b15/b13 回放 → harness 四组两轮并行 `--tag b29fix4` 期望全 PASS → 停拆分提交前
- 下一步:s1 sync → sync --check
- 需要决定:无
- 已读 notes 到:N11
## 2026-12-18 10:04 N11 b29fix4:fe-ut/DT/checkstyle/build/deploy 通过,R 重录对照一致,4 回放全 1 OK;harness 四组中
- 状态:进行中
- 进度百分比:99%,当前步骤:N11 s7 harness 四组两轮并行(`--tag b29fix4`,后台)
- 做了:
  1. sync/sync --check 通过(169);`ALLOW_BUSY=1 fe-ut "<N8 21 类>" b29-fe-green4`:rc=0,325/0,BUILD SUCCESS
  2. revert DT9 RED(预期 3 方法)、revert DT10 RED(预期 testExponentLiteralIsADouble、testFloatConstantWidensWithTheFloatValue),均 REVERT OK + SYNC OK
  3. `ALLOW_BUSY=1 checkstyle`:rc=0,0 violations
  4. `ALLOW_BUSY=1 build b29fix4`:FE core 37c4c4b43f5ed619;grammar 从 5742b71380de1612 变为 ec004b87513b65f3(本批未改 grammar 源码,待需求负责人确认是否构建时间戳);BE 未变 ae04230dd247b47b
  5. `deploy b29fix4`:共享集群 FE_CORE 37c4c4b43f5ed619 / BE ae04230dd247b47b,进程 10:01 晚于构建 09:57;status 一致;sr-sparkcompat-35/42 均 37c4c4b43f5ed619 alive true tz Etc/UTC
  6. 删旧 R 后 `sql-record sql/test_spark_b29_string_divide_float`:rc=0、`1 OK`;R vs T 注释一致(`cast(cast(16777217 as float) as bigint)`=16777216;新 4.2 ANSI 关行=`0 3 16777216 2147483647 -9223372036854775808`;`16777216.0`/`e+38` 格式差异照 N11 接受)
  7. 回放 `test_spark_b18_semantics`、`test_spark_b29_datetime_patterns`、`test_spark_b15_leftovers`、`test_spark_b13_p0_functions`:全部 `1 OK`
  8. harness 四组(不带 update/prune,先 false 后 true,每轮 3.5/4.2 并行,`--tag b29fix4`)后台启动
- 下一步:等 harness 四组结果(期望都 PASS;否则 STOP 贴 side 与样本)→ 停拆分提交前
- 需要决定:grammar jar sha 变化是否正常
- 已读 notes 到:N11
## 2026-12-18 10:10 N11 完成:harness 四组全部 PASS,停在拆分提交前等审查
- 状态:暂停(STOP,停在拆分提交前,等需求负责人审查)
- 进度百分比:100%,当前步骤:等待审查/拆分提交指示
- 做了:`cycle.sh harness` 四组复核(不带 --update/--prune,两轮并行,`--tag b29fix4`,hpdev 对照容器):
  - 3.5 ansi=false:`RESULT: PASS`(rc=0,results.json:probes 3098,stale [])
  - 4.2 ansi=false:`RESULT: PASS`(rc=0,results_4.2.json:probes 3098,stale [])
  - 3.5 ansi=true:`RESULT: PASS`(rc=0,results_ansi.json:probes 3098,stale [])
  - 4.2 ansi=true:`RESULT: PASS`(rc=0,results_4.2_ansi.json:probes 3098,stale [])
  结果已拉回本机 `tools/spark-compat/diff/results/hp-35/b29fix4/`、`hp-42/b29fix4/`(未被 git 跟踪)。
  本批 b29fix4 全流程已过:sync、fe-ut b29-fe-green4(325/0)、revert DT9/DT10(red 通过)、checkstyle(0 violations)、build/deploy/status b29fix4(FE core 37c4c4b43f5ed619,BE 未变 ae04230dd247b47b,两对照容器同构建)、sql-record 新用例 R 与 T 一致、4 个回放 1 OK、harness 四组全 PASS。
- 下一步:等需求负责人审查,指示拆分提交后再提交(当前所有 b29 改动仍未提交)
- 需要决定:build b29fix4 的 grammar jar sha 从 5742b71380de1612 变为 ec004b87513b65f3(本批未改 grammar 源码;b29fix3→b29fix4 间只有 SparkFunctionRewriter.java 与测试/T 改动),是否正常
- 已读 notes 到:N11
## 2026-12-18 10:13 读 N12:grammar jar sha 变化正常
- 状态:暂停(STOP,停在拆分提交前,等需求负责人审查)
- 进度百分比:100%,当前步骤:等待审查/拆分提交指示(N11 已全部完成)
- 做了:读 N12:fe-grammar*.jar 每次构建 sha 都变,内容相同只是打包时间戳不同,不用处理;N11 已完成(harness 四组全 PASS),当前所有 b29 改动仍未提交
- 下一步:等需求负责人审查与拆分提交指示
- 需要决定:无
- 已读 notes 到:N12
## 2026-12-18 10:24 N13:审查通过,按 6 个提交拆分提交(第 29 批结束)
- 状态:完成
- 进度百分比:100%,当前步骤:拆分提交完成,不 push
- 做了:读 N13(审查通过,放行按 6 个提交拆分、显式路径 git add、末尾 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`、不 push):
  1. `6e899c2c010` [Feature] backend date patterns(8 文件)
  2. `4f996ddb43b` [Feature] FE time parser policy / ANSI 字符串除法 / TRY 算术 / FLOAT 拓宽(13 文件)
  3. `9efa4ff68c6` [Test] batch 29 用例与探针(7 文件)
  4. `e018fcc2f35` [Doc] en/zh 文档(2 文件)
  5. `e306025be19` [Tool] spark-compat harness 与 allowlist(4 文件)
  6. 本提交 [Tool] revert 项与记录(`plan-audit/toggle-fixes-dt.py`、`audit-b29.md`、`progress-b29.md`)
  未提交:`tools/spark-compat/diff/results/`、`diff/work*`、`plan-audit/logs/c-*-full.log.gz`;未 push。
- 下一步:第 29 批结束,等下一批 notes
- 需要决定:无
- 已读 notes 到:N13
