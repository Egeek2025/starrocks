## 2026-12-18 11:05 读 N1:第 30 批开工(发布前全量门禁)
- 状态:进行中
- 进度百分比:0%,当前步骤:第 0 步 sync + 源码一致核对 + 重建 b30rc1
- 做了:读 notes-b30 N1 与 batch30-release-gate.md、audit-b30.md(待读全文):按 gate-b30 脚本顺序执行门禁 0/A/B/C/D/收尾;N1 已给三项授权(同意部署 b30rc1、同意建容器 r30-ut-base、同意部署 v0 仅用于 A-sql 第 3 步且 B/C 已结束、复核完切回 b30rc1);Q3=v0/merge1/v3,Spark 方言 merge1 vs v3 DIFF 时 STOP 报人;Q4 FE 全量离线、缺依赖允许用 nexus settings 补一次并记录;Q5 spark-ref 重跑不沿用 run7;第 23 批用例 R 若因 U7 撤回失败 STOP 不重录
- 下一步:第 0 步 `cycle.sh sync` → `a0-ship.sh` → manifest verify → `cycle.sh build b30rc1`(N1 已有部署授权,构建后按文档部署)→ `deploy b30rc1` → `s1-check.sh`
- 需要决定:无
- 已读 notes 到:N1
## 2026-12-18 11:06 第 0 步:sync 与全树核对通过,build b30rc1 进行中
- 状态:进行中
- 进度百分比:3%,当前步骤:第 0 步 build b30rc1(后台)
- 做了:`cycle.sh sync`:files 170,`SYNC OK`(含 AST2SQLVisitor.java);`a0-ship.sh`:branch.manifest 12266 files、base.manifest 11911 files,shipped 16 scripts and 2 manifests;`tree-manifest.py verify`:checked 12266 files: 0 differ, 0 missing, 0 wrong mode, 0 extra;读 audit-b30 全文(发现 F1–F8 与脚本说明)
- 下一步:build b30rc1 完成 → 按 N1 授权 deploy b30rc1 → s1-check.sh → A 准备(a1-base-sync;N1 已授权建容器 r30-ut-base 后 a2)
- 需要决定:无
- 已读 notes 到:N1
## 2026-12-18 11:12 第 0 步完成:deploy b30rc1 成功,s1-check PASS
- 状态:已部署
- 进度百分比:8%,当前步骤:A 准备(dev03 a1-base-sync.sh)
- 做了:`cycle.sh build b30rc1`:FE core 21ea78e0578f5bb0、grammar 60e01f87be8729ca、BE ae04230dd247b47b;按 N1「同意部署 b30rc1」`deploy b30rc1`(自动 compat-deploy):共享集群 FE_CORE 21ea78e0578f5bb0 BE ae04230dd247b47b BE_ALIVE true,进程 11:09 晚于制品;SR-CLUSTER sr-sparkcompat-35/42 均 fe-core 21ea78e0578f5bb0 be ae04230dd247b47b alive true tz Etc/UTC;`s1-check.sh` 全项 ok,最后 `result: PASS`(stage/cluster 一致、进程晚于文件、全树 12266 0 differ、replication 3、目录齐、tester config 200.100.152.126:9030)
- 下一步:A 准备:`a1-base-sync.sh` → N1 已授权 `a2-base-container.sh` → hpdev `a3-prep.sh` / `be-env.sh` / `a4-check.sh`
- 需要决定:无
- 已读 notes 到:N1
## 2026-12-18 11:13 A 准备完成:a4-check PASS,开始 BE 分支构建
- 状态:进行中
- 进度百分比:15%,当前步骤:A-BE 分支构建(be-build.sh branch)
- 做了:`a1-base-sync.sh`:archive 4MB,`BASE TREE OK: /home/app/b30-upstream = 19dcb0cfb24 (11911 files)`;N1 授权后 `a2-base-container.sh`:created r30-ut-base(sleep infinity);hpdev `a3-prep.sh`:root-owned 2587->0、r5bapp 条目、基线 CMakeCache/gensrc、prep done;`be-env.sh branch/base`:两侧 verbatim ok / no build/run lines ok;`a4-check.sh`:全项 ok,最后 `result: PASS`
- 下一步:`be-build.sh branch`(后台,日志 /home/app/b30-gate/be-build-branch.log) → 启动 `be-build.sh base`(nohup 2–3 小时);期间按顺序做分支 BE 冒烟/列表/selftest、分支 FE 冒烟+全量、B、C、A-sql 第 2 步
- 需要决定:无
- 已读 notes 到:N1
## 2026-12-18 11:19 A-BE 分支构建完成,基线构建已启动;B/C 运行中
- 状态:进行中
- 进度百分比:20%,当前步骤:A-BE 分支冒烟/列表/selftest(基线构建 11:17 起后台,2–3 小时);B/C 并行
- 做了:`be-build.sh branch`:rc=0,`[100%] Built target starrocks_test`,冻结清单 branch/bin.sha(starrocks_test a83dbbd223f7e3b3、starrocks_dw_test 99d153c089e46822);随后 hpdev 启动 `nohup ./be-build.sh base`(日志 /home/app/b30-gate/be-build-base.log,11:17:28 开始);门禁 B harness false/true 两轮已结束(B 脚本继续回放中);门禁 C 运行中
- 下一步:分支 BE 冒烟/列表/selftest → 分支 FE 冒烟+全量 → A-sql 第 2 步;等基线 BE 构建完成 → base 侧冒烟/列表/selftest/主跑/复核/报告
- 需要决定:无
- 已读 notes 到:N1
## 2026-12-18 11:20 分支 BE 检查通过,开始分支 FE 冒烟+全量
- 状态:进行中
- 进度百分比:24%,当前步骤:A-FE 分支侧(fe-smoke.sh branch → fe-run.sh branch,后台)
- 做了:分支 `be-smoke.sh branch`:`SMOKE PASS`(rc=0 run=103 failed=0);`be-list.py branch`:starrocks_test 1782 suites/7356 cases、starrocks_dw_test 303 suites/4039 cases;`be-run.sh branch plan.tsv --selftest`:3 行 pass、`binaries unchanged: ok`;启动 `fe-smoke.sh branch | tee fe-smoke-branch.log && fe-run.sh branch > fe-run-branch.out`(后台)
- 下一步:FE 分支冒烟/全量结果 → A-sql 第 2 步(等 C 结束);等基线 BE 构建完成后做 base 侧
- 需要决定:无
- 已读 notes 到:N1
## 2026-12-18 11:23 门禁 B 与 C 均 PASS;A-sql 第 2 步启动
- 状态:进行中
- 进度百分比:30%,当前步骤:A-FE 分支侧运行中 + A-sql s2-run 后台运行中;基线 BE 构建后台
- 做了:
  1. 门禁 B:`cycle.sh harness` 四组(3.5/4.2 × false/true,`--tag b30`)均 `RESULT: PASS`;回放 `replay s35 subset:b27` TOTAL 1087(≥1087)、`s42a` TOTAL 1255(≥1255),vs b29fix 0 lower/0 higher;`b-check.py`:`GATE B PASS`
  2. 门禁 C:`./c-run.sh`:28/28 OK,`GATE C PASS`
  3. `./s1-check.sh` 再跑:`result: PASS`;启动 `./s2-run.sh > /home/app/workspaces/starrocks/b30-gate/sql/s2.out`(后台)
- 下一步:等分支 FE 冒烟+全量 → A-sql 第 2 步结果 → 基线 BE 构建完成
- 需要决定:无
- 已读 notes 到:N1
## 2026-12-18 11:44 基线 BE 构建完成,base 侧检查通过;等分支 FE 全量完成后启动两侧 BE 主跑
- 状态:进行中
- 进度百分比:42%,当前步骤:A-FE 分支侧全量运行中/A-sql s2 运行中;等分支 FE 结束后启动 be-run branch+base 主跑
- 做了:基线 BE 构建 11:43 完成(`rc=0`,`Built target starrocks_test`,冻结清单 base/bin.sha:starrocks_test 0fb6231f188f6498、starrocks_dw_test ba1d887223bb4f9b);`be-env.sh base` verbatim/no build lines ok;`be-smoke.sh base`:`SMOKE PASS`(rc=0 run=98 failed=0);`be-list.py base`:starrocks_test 1720 suites/6699 cases、starrocks_dw_test 294 suites/3774 cases;`be-run.sh base plan.tsv --selftest`:3 行 pass、`binaries unchanged: ok`
- 下一步:分支 FE 全量完成后 `be-run.sh branch plan.tsv` 与 `be-run.sh base plan.tsv` 两侧并行主跑(每 20 分钟报 run-*.log 尾行与 results.tsv 行数)
- 需要决定:无
- 已读 notes 到:N1
## 2026-12-18 11:48 分支 FE 全量结束,启动两侧 BE 主跑
- 状态:进行中
- 进度百分比:45%,当前步骤:A-BE 主跑(branch/base 两侧并行后台);A-sql s2 运行中
- 做了:分支 FE:`fe-smoke.sh branch` SMOKE PASS(BUILD SUCCESS 4:55);`fe-run.sh branch` 结束(rc=0,run.log:Tests run: 23235, Failures: 1, Errors: 1, Skipped: 91, BUILD SUCCESS;待 fe-report 统计复核);启动 `be-run.sh branch plan.tsv`(run-branch.log,11:46 起运行,已到 [199/2305])与 `be-run.sh base plan.tsv`(run-base.log,首次 nohup 因 cwd 失败,已重新在 bin 目录启动)
- 下一步:每 20 分钟报 run-*.log 尾行与两侧 results.tsv 行数;两侧完成后 SLOW、复核、`be-report.py final`;之后 A-FE base 侧(基线 BE 跑完后)
- 需要决定:无
- 已读 notes 到:N1
## 2026-12-18 11:53 A-sql 第 2 步结束:10 个文件仍失败,按 N1 授权切基线 v0 复核(s3-base)
- 状态:进行中
- 进度百分比:50%,当前步骤:A-sql 第 3 步 s3-base.sh(共享集群临时切基线 v0 复核 10 个失败文件;后台);BE 主跑 branch/base 并行中
- 做了:`s2-run.sh` 结束:rc=0,`branch done: 22 runs, 10 failing files rerun alone, 10 still failing; default_replication_num back to: 3`;`branch/alone.tsv` 10 行均 `FAILED (failures=1)`:test_agg_with_exception、test_agg_with_limit_seq、test_streaming_agg、test_jodatime_format、test_named_argments、test_expr_key_partition_hash_join、test_force_partition_hash_join、test_join_with_exception、test_partition_join_query_cache_lane_reset、test_invalid_json;按 gate 文档进入第 3 步;N1 已授权「同意部署 v0」(只用于 A-sql 第 3 步且 B、C 已结束,B/C 均已 PASS,复核完立即切回 b30rc1)
- 下一步:`s3-base.sh | tee .../sql/s3.out` → 确认打印 `branch artifacts restored: identical to stage/b30rc1/MANIFEST` → `s4-report.py` 并贴 report.md;BE 主跑每 20 分钟报进度
- 需要决定:无
- 已读 notes 到:N1
## 2026-12-18 11:58 A-sql 复核完成:branch only 0;BE 主跑进度(branch 1388/base 1142)
- 状态:进行中
- 进度百分比:55%,当前步骤:A-BE 主跑 branch/base 并行(1388/2305、1142/2224);A-sql 门禁通过
- 做了:s3-base.sh 切 v0 复核 10 个失败文件均 both sides 失败,自动切回 b30rc1 并打印 branch artifacts restored: identical to stage/b30rc1/MANIFEST;s4-report.py 完成(report.md 全文如下),not rechecked on the baseline: 0,branch only: 0;BE 主跑 run-branch.log 1388/2305、run-base.log 1142/2224,results.tsv 1388/1142 行
- 下一步:等 BE 主跑两侧完成 → SLOW/复核/be-report final;之后 FE base 侧(be 基线测试完成后)
- 需要决定:无
- 已读 notes 到:N1

```
# 第 30 批门禁 A:test/sql 原生目录(hpdev 集群,分支 stage/b30rc1,基线 stage/v0)

## directories (branch; '@seq' = the @sequential cases, -c 1 -a sequential)

| run | ran | result | seconds | failing cases |
|---|---|---|---|---|
| test_analyzer | 3 | OK | 323 | 0 |
| test_cast | 5 | OK | 10 | 0 |
| test_array | 14 | OK | 27 | 0 |
| test_array_fn | 33 | OK | 139 | 0 |
| test_agg | 22 | OK | 454 | 0 |
| test_agg@seq | 3 | FAILED (failures=3) | 5 | 3 |
| test_agg_function | 40 | OK | 173 | 0 |
| test_agg_function@seq | 1 | OK | 4 | 0 |
| test_datetime | 15 | FAILED (failures=1) | 26 | 1 |
| test_function | 52 | FAILED (failures=1) | 105 | 1 |
| test_function@seq | 3 | OK | 12 | 0 |
| test_join | 30 | OK | 176 | 0 |
| test_join@seq | 10 | FAILED (failures=4) | 104 | 4 |
| test_json | 26 | FAILED (failures=1) | 61 | 1 |
| test_cte | 2 | OK | 30 | 0 |
| test_complex_type_prune | 3 | OK | 9 | 0 |
| test_grouping_sets | 5 | OK | 14 | 0 |
| test_limit | 1 | OK | 6 | 0 |
| test_push_down_predicate | 7 | OK | 18 | 0 |
| test_olap_partition_scan_limit | 1 | OK | 4 | 0 |
| test_extract_range_predicate_from_scalar_apply | 0 | no-summary | 2 | 0 |
| test_extract_range_predicate_from_scalar_apply@seq | 1 | OK | 39 | 0 |

## failing files, alone (-c 1, plus -a sequential when the file has such cases)

| file | branch alone | failing cases (branch) | base alone | failing cases (base) | verdict |
|---|---|---|---|---|---|
| sql/test_agg/R/test_agg_with_exception | FAILED (failures=1) | sql/test_agg/R/test_agg_with_exception:test_agg_with_exception | FAILED (failures=1) | sql/test_agg/R/test_agg_with_exception:test_agg_with_exception | both sides |
| sql/test_agg/R/test_agg_with_limit_seq | FAILED (failures=1) | sql/test_agg/R/test_agg_with_limit_seq:test_agg_with_limit_seq | FAILED (failures=1) | sql/test_agg/R/test_agg_with_limit_seq:test_agg_with_limit_seq | both sides |
| sql/test_agg/R/test_streaming_agg | FAILED (failures=1) | sql/test_agg/R/test_streaming_agg:test_streaming_agg | FAILED (failures=1) | sql/test_agg/R/test_streaming_agg:test_streaming_agg | both sides |
| sql/test_datetime/R/test_jodatime_format | FAILED (failures=1) | sql/test_datetime/R/test_jodatime_format:test_jodatime_format | FAILED (failures=1) | sql/test_datetime/R/test_jodatime_format:test_jodatime_format | both sides |
| sql/test_function/R/test_named_argments | FAILED (failures=1) | sql/test_function/R/test_named_argments:test | FAILED (failures=1) | sql/test_function/R/test_named_argments:test | both sides |
| sql/test_join/R/test_expr_key_partition_hash_join | FAILED (failures=1) | sql/test_join/R/test_expr_key_partition_hash_join:test_expr_key_partition_hash_join | FAILED (failures=1) | sql/test_join/R/test_expr_key_partition_hash_join:test_expr_key_partition_hash_join | both sides |
| sql/test_join/R/test_force_partition_hash_join | FAILED (failures=1) | sql/test_join/R/test_force_partition_hash_join:test_force_partition_hash_join | FAILED (failures=1) | sql/test_join/R/test_force_partition_hash_join:test_force_partition_hash_join | both sides |
| sql/test_join/R/test_join_with_exception | FAILED (failures=1) | sql/test_join/R/test_join_with_exception:test_join_with_exception | FAILED (failures=1) | sql/test_join/R/test_join_with_exception:test_join_with_exception | both sides |
| sql/test_join/R/test_partition_join_query_cache_lane_reset | FAILED (failures=1) | sql/test_join/R/test_partition_join_query_cache_lane_reset:test_partition_join_query_cache_lane_reset | FAILED (failures=1) | sql/test_join/R/test_partition_join_query_cache_lane_reset:test_partition_join_query_cache_lane_reset | both sides |
| sql/test_json/R/test_invalid_json | FAILED (failures=1) | sql/test_json/R/test_invalid_json:test_invalid_json | FAILED (failures=1) | sql/test_json/R/test_invalid_json:test_invalid_json | both sides |

runs without a summary (run.py printed no OK/FAILED line): 1 test_extract_range_predicate_from_scalar_apply
not rechecked on the baseline: 0
branch only: 0
```

## 2026-12-18 12:08 STOP(N2):`cycle.sh sql sql/test_extract_range_predicate_from_scalar_apply` 仍无结果行(0 no-summary rc=1)
- 状态:待决定
- 进度百分比:56%,当前步骤:按 N2 单跑该目录,仍无结果行已 STOP 等需求负责人;BE 主跑继续后台(branch 1994/2305、base 1899/2224)
- 做了:读 N2;跑 `cycle.sh sql sql/test_extract_range_predicate_from_scalar_apply`(分支 b30rc1):输出末尾 `0\tno-summary`,`rc=1`;未切集群到 v0。
- 原始输出:
```
0	no-summary
rc=1
```
- 日志 `/tmp/r5b-final-sql/cycle-test_extract_range_predicate_from_scalar_apply.log` 末尾:
```
[Data check]
▶ SSB                  ... NO
▶ STREAM_LOAD          ... YES
▶ TPCDS                ... NO
▶ TPCH                 ... NO
▶ OSS/HDFS/HIVE/KAFKA/MYSQL/AWS/TRINO-CLIENT/HIVE-CLIENT/SPARK-CLIENT ... NO
[Miss config] arrow_port
case num: 0
------------------------------------------------------------
** INFO: No case! **
```
- 定位:该目录只有 `@sequential` 用例,普通轮(`-a` 非 sequential)选到 0 个用例 → `No case!`;同目录 `@seq` 轮在 s2 中为 `OK`(1 case)。按 N2 "仍无结果行或失败:STOP 等我;不要切集群到 v0"。
- 下一步:等需求负责人指示;BE 主跑不受影响继续运行(branch/base 并行)
- 需要决定:该目录普通轮无用例(`No case!`)是否接受 @seq 轮的 OK 作为结论
- 已读 notes 到:N2
## 2026-12-18 12:21 BE 主跑两侧完成,开始 SLOW 与复核
- 状态:进行中
- 进度百分比:62%,当前步骤:A-BE SLOW 两侧并行(plan-slow.tsv),随后 be-report recheck → 复核 → final
- 做了:branch `run-branch.log` 完成:`binaries unchanged: ok`,`done: 2305 lines`(results.tsv 2305 行);base `run-base.log` 完成:`binaries unchanged: ok`,`done: 2224 lines`(results.tsv 2224 行);启动 `be-run.sh branch plan-slow.tsv` 与 `be-run.sh base plan-slow.tsv` 两侧并行(后台)
- 下一步:SLOW 完成 → `be-report.py recheck` → `be-run.sh branch/base plan-recheck.tsv` → `be-report.py final` 并贴 be-report.md
- 需要决定:无(另 A-sql 补查 N2 STOP 待回复,不影响当前 BE 步骤)
- 已读 notes 到:N2
## 2026-12-18 12:23 读 N3:A-sql 结论接受,继续 A-BE
- 状态:进行中
- 进度百分比:63%,当前步骤:A-BE SLOW 两侧并行(各已 1/11)
- 做了:读 N3:`test_extract_range_predicate_from_scalar_apply` 只有 `@sequential @slow` 一个用例,普通轮按设计 `No case!`,s2 的 `@seq` 轮 OK(1 case);A-sql 按 `branch only: 0` 通过,该文件记为"只有 @sequential 用例,@seq 轮 OK";继续 A-BE。当前 slow-branch.log 1/11(134s pass)、slow-base.log 1/11(148s pass)
- 下一步:等两侧 SLOW 11/11 完成 → `be-report.py recheck` → 复核 → `be-report.py final` 并贴 be-report.md
- 需要决定:无
- 已读 notes 到:N3
## 2026-12-18 12:27 A-BE 完成(branch only 71 均有理由),开始 A-FE base 侧
- 状态:进行中
- 进度百分比:70%,当前步骤:A-FE base 侧(fe-smoke.sh base → fe-run.sh base,后台)
- 做了:两侧 SLOW 完成(各 11 项:10 pass + ParquetCLIReaderTest.SLOW_ReadArrowFuzzingParquetFiles crash rc=139,两侧一致);be-report.py recheck:plan-recheck.tsv 0 cases,both 侧 recheck 完成;be-report.py final 生成 be-report.md:branch absent=71 crash=1 failed=2 ok=11284 skipped=55;base absent=993 crash=1 failed=2 ok=10362 skipped=55;branch only=71(逐条核对:70 条是套件名数字后缀变化导致的同名方法重命名——70 个方法在 branch 新增列表里都存在,如 ArrowConverterTest1163.test_decimalv2→ArrowConverterTest1473.test_decimalv2;1 条 SortKeySamplerSegmentTest.path_b_pads_char_columns_to_schema_width 已被 branch 提交 983cad893ff 从源码删除(backport #85132));both sides=3(KVStoreTest.calc_rocksdb_write_buffer_size_test、LakeDataSourceTest.test_warmup_pk_index_sst_files failed,ParquetCLIReaderTest.SLOW_ReadArrowFuzzingParquetFiles crash,均两侧相同);new in branch=993,not ok=0
- 下一步:fe-smoke.sh base → fe-run.sh base → fe-report.py → fe-recheck branch/base → fe-report.py 并贴 fe/report.md;之后门禁 D(需所有测试/B/C 结束,hpdev 空闲)
- 需要决定:无(若需逐条理由列表见下全文)
- 已读 notes 到:N3

be-report.md 全文:
```
# 第 30 批门禁 A:BE 单测报告

## counts

- branch: absent=71, crash=1, excluded-disabled=13, excluded-s3=40, failed=2, ok=11284, skipped=55
- base: absent=993, crash=1, excluded-disabled=13, excluded-s3=40, failed=2, ok=10362, skipped=55

## branch only (71)

| binary | test | branch | base |
|---|---|---|---|
| starrocks_dw_test | SortKeySamplerSegmentTest.path_b_pads_char_columns_to_schema_width | absent | ok |
| starrocks_test | ArrowConverterTest1163.test_decimalv2 | absent | ok |
| starrocks_test | ArrowConverterTest1197.test_decimal32 | absent | ok |
| starrocks_test | ArrowConverterTest1226.test_decimal64 | absent | ok |
| starrocks_test | ArrowConverterTest1260.test_decimal128 | absent | ok |
| starrocks_test | ArrowConverterTest135.test_copyable_converter_int8 | absent | ok |
| starrocks_test | ArrowConverterTest1383.test_map_to_json | absent | ok |
| starrocks_test | ArrowConverterTest1414.test_convert_list_array | absent | ok |
| starrocks_test | ArrowConverterTest1436.test_convert_list_array_cast | absent | ok |
| starrocks_test | ArrowConverterTest147.test_copyable_converter_uint64 | absent | ok |
| starrocks_test | ArrowConverterTest1483.test_convert_nest_list_array | absent | ok |
| starrocks_test | ArrowConverterTest1506.test_convert_nullable_list_array | absent | ok |
| starrocks_test | ArrowConverterTest1544.test_convert_map | absent | ok |
| starrocks_test | ArrowConverterTest1561.test_convert_nullable_map | absent | ok |
| starrocks_test | ArrowConverterTest1589.test_convert_struct | absent | ok |
| starrocks_test | ArrowConverterTest1619.test_convert_struct_null | absent | ok |
| starrocks_test | ArrowConverterTest162.test_assignable_converter_float | absent | ok |
| starrocks_test | ArrowConverterTest1649.test_convert_struct_less_column | absent | ok |
| starrocks_test | ArrowConverterTest1688.test_convert_struct_more_column | absent | ok |
| starrocks_test | ArrowConverterTest176.test_nullable_copyable_converter_int32 | absent | ok |
| starrocks_test | ArrowConverterTest192.test_nullable_assignable_converter_uint16 | absent | ok |
| starrocks_test | ArrowConverterTest382.test_binary_strict | absent | ok |
| starrocks_test | ArrowConverterTest393.test_binary_nonstrict | absent | ok |
| starrocks_test | ArrowConverterTest404.test_nullable_binary_strict | absent | ok |
| starrocks_test | ArrowConverterTest415.test_nullable_binary_nonstrict | absent | ok |
| starrocks_test | ArrowConverterTest456.test_char_fail_strict | absent | ok |
| starrocks_test | ArrowConverterTest460.test_varchar_fail_strict | absent | ok |
| starrocks_test | ArrowConverterTest464.test_char_fail_nonstrict | absent | ok |
| starrocks_test | ArrowConverterTest468.test_varchar_fail_nonstrict | absent | ok |
| starrocks_test | ArrowConverterTest472.test_binary_fail_strict | absent | ok |
| starrocks_test | ArrowConverterTest476.test_binary_fail_nonstrict | absent | ok |
| starrocks_test | ArrowConverterTest610.PARALLEL_TESTixed_size_string_pass | absent | ok |
| starrocks_test | ArrowConverterTest630.PARALLEL_TESTixed_size_string_fail | absent | ok |
| starrocks_test | ArrowConverterTest642.PARALLEL_TESTixed_size_binary_pass | absent | ok |
| starrocks_test | ArrowConverterTest662.PARALLEL_TESTixed_size_binary_fail | absent | ok |
| starrocks_test | ArrowConverterTest862.test_date32_to_date | absent | ok |
| starrocks_test | ArrowConverterTest874.test_date32_to_datetime | absent | ok |
| starrocks_test | ArrowConverterTest885.test_date64_to_date | absent | ok |
| starrocks_test | ArrowConverterTest896.test_date64_to_datetime | absent | ok |
| starrocks_test | ArrowConverterTest907.test_timestamp_to_date | absent | ok |
| starrocks_test | ArrowConverterTest930.test_timestamp_to_datetime | absent | ok |
| starrocks_test | ArrowConverterTest966.test_timestamp_convert_naive_preserves_wall_clock | absent | ok |
| starrocks_test | JsonParserTest421.test_json_array_parser | absent | ok |
| starrocks_test | JsonParserTest479.test_json_document_stream_parser_with_jsonroot | absent | ok |
| starrocks_test | JsonParserTest540.test_json_array_parser_with_jsonroot | absent | ok |
| starrocks_test | JsonParserTest601.test_expanded_json_document_stream_parser_with_jsonroot | absent | ok |
| starrocks_test | JsonParserTest663.test_expanded_json_array_parser_with_jsonroot | absent | ok |
| starrocks_test | JsonParserTest723.test_illegal_document_stream | absent | ok |
| starrocks_test | JsonParserTest754.test_big_illegal_document_stream | absent | ok |
| starrocks_test | JsonParserTest783.test_illegal_json_array | absent | ok |
| starrocks_test | JsonParserTest816.test_big_illegal_json_array | absent | ok |
| starrocks_test | JsonParserTest848.test_big_value | absent | ok |
| starrocks_test | JsonParserTest871.test_big_json | absent | ok |
| starrocks_test | JsonParserTest894.test_document_stream_parser_invalid_type_array | absent | ok |
| starrocks_test | JsonParserTest913.test_document_stream_parser_invalid_type_not_object | absent | ok |
| starrocks_test | JsonParserTest931.test_document_stream_parser_with_jsonroot_invalid_type_array | absent | ok |
| starrocks_test | JsonParserTest955.test_array_parser_with_jsonroot_invalid_type_array | absent | ok |
| starrocks_test | StreamLoadPipeTest125.cancel | absent | ok |
| starrocks_test | StreamLoadPipeTest147.append_buffer | absent | ok |
| starrocks_test | StreamLoadPipeTest186.append_and_read_buffer | absent | ok |
| starrocks_test | StreamLoadPipeTest220.append_large_chunk | absent | ok |
| starrocks_test | StreamLoadPipeTest268.compressed_reader | absent | ok |
| starrocks_test | StreamLoadPipeTest299.append_after_finish | absent | ok |
| starrocks_test | StreamLoadPipeTest328.non_blocking_read | absent | ok |
| starrocks_test | StreamLoadPipeTest352.non_blocking_cancel_with_ok_status | absent | ok |
| starrocks_test | StreamLoadPipeTest86.append_bytes2 | absent | ok |
| starrocks_test | VecFieldFunctionsTest104.fieldDecTest | absent | ok |
| starrocks_test | VecFieldFunctionsTest158.fieldIntTest2 | absent | ok |
| starrocks_test | VecFieldFunctionsTest207.fieldIntTest3 | absent | ok |
| starrocks_test | VecFieldFunctionsTest240.fieldIntTest4 | absent | ok |
| starrocks_test | VecFieldFunctionsTest57.fieldIntTest | absent | ok |

## both sides (3)

| binary | test | branch | base |
|---|---|---|---|
| starrocks_dw_test | KVStoreTest.calc_rocksdb_write_buffer_size_test | failed | failed |
| starrocks_dw_test | LakeDataSourceTest.test_warmup_pk_index_sst_files | failed | failed |
| starrocks_test | ParquetCLIReaderTest.SLOW_ReadArrowFuzzingParquetFiles | crash | crash |

## new in the branch (993, not ok: 0)

| binary | test | branch |
|---|---|---|
| starrocks_dw_test | BaseCompactionTest.overwrite_recalculates_cumulative_point | ok |
| starrocks_dw_test | BaseCompactionTest.overwritten_overlapping_rowset_can_be_cumulatively_compacted | ok |
| starrocks_dw_test | BinaryDictPageTest.TestReserveDictionary | ok |
| starrocks_dw_test | BinaryDictPageTest.TestShrinkingSavesASizeClass | ok |
| starrocks_dw_test | BinaryPlainPageTest.test_buffer_grows_with_the_page | ok |
| starrocks_dw_test | BinaryPlainPageTest.test_buffer_stays_near_the_page | ok |
| starrocks_dw_test | BinaryPlainPageTest.test_full_dictionary_page_stays_within_the_page | ok |
| starrocks_dw_test | BinaryPlainPageTest.test_growing_long_pages_keep_the_buffer | ok |
| starrocks_dw_test | BinaryPlainPageTest.test_last_page_leaves_the_buffer_alone | ok |
| starrocks_dw_test | BinaryPlainPageTest.test_page_in_a_larger_buffer_is_handed_out_in_its_size_class | ok |
| starrocks_dw_test | BinaryPlainPageTest.test_page_is_not_copied_in_finish | ok |
| starrocks_dw_test | BinaryPlainPageTest.test_pages_after_the_buffer_holds_a_page | ok |
| starrocks_dw_test | BinaryPlainPageTest.test_pages_after_the_buffer_is_swapped | ok |
| starrocks_dw_test | BinaryPlainPageTest.test_swapped_buffer_grows_before_the_next_page | ok |
| starrocks_dw_test | BinaryPlainPageTest.test_uncompressed_page_is_handed_out_in_its_size_class | ok |
| starrocks_dw_test | BinaryPlainPageTest.test_value_longer_than_the_page_leaves_room_for_the_trailer | ok |
| starrocks_dw_test | BitShufflePageTest.TestBufferGrowsToAFullPage | ok |
| starrocks_dw_test | BitShufflePageTest.TestBufferHasRoomForThePadding | ok |
| starrocks_dw_test | BuiltinInvertedIndexTest.test_ne_and_not_in_seek_drop_null_rows | ok |
| starrocks_dw_test | BuiltinInvertedIndexTest.test_numeric_ne_and_not_in_seek_drop_null_rows | ok |
| starrocks_dw_test | ChunkHelperTest.reject_if_over_capacity_reports_column_failure_context | ok |
| starrocks_dw_test | ColumnZoneMapLegacyNaNTest.DoubleNaNBoundsDoNotSkip | ok |
| starrocks_dw_test | ColumnZoneMapLegacyNaNTest.FloatNaNBoundsDoNotSkip | ok |
| starrocks_dw_test | ColumnZoneMapNaNTest.DoubleNaNAcrossBatchesAndPages | ok |
| starrocks_dw_test | ColumnZoneMapNaNTest.DoubleNaNPositions | ok |
| starrocks_dw_test | ColumnZoneMapNaNTest.FloatNaNAcrossBatchesAndPages | ok |
| starrocks_dw_test | ColumnZoneMapNaNTest.FloatNaNPositions | ok |
| starrocks_dw_test | CumulativeCompactionTest.test_vertical_compaction_streams_every_flat_json_column | ok |
| starrocks_dw_test | DefaultCompactionPolicyTest.cross_version_nonoverlap_keeps_shortcut_compaction | ok |
| starrocks_dw_test | DefaultCompactionPolicyTest.cross_version_overlap_disables_shortcut_compaction | ok |
| starrocks_dw_test | FlatJsonColumnCompactTest.testCompactionKeepsPathOnlySomeInputsFlatten | ok |
| starrocks_dw_test | FlatJsonColumnCompactTest.testCompactionReadLayoutKeepsValuesAcrossSegmentTypes | ok |
| starrocks_dw_test | FlatJsonColumnCompactTest.testCompactionWritesWholeJsonPastBufferWithoutFlatLayout | ok |
| starrocks_dw_test | FlatJsonColumnCompactTest.testDataDerivedLayoutLeavesPrefixConflictToRemain | ok |
| starrocks_dw_test | FlatJsonColumnCompactTest.testMixedInputsStreamExactValuesAndRefineNextCompaction | ok |
| starrocks_dw_test | FlatJsonColumnCompactTest.testReadKeyWithPathsBelowAndValuesInRemain | ok |
| starrocks_dw_test | FlatJsonColumnCompactTest.testReadVarcharSubColumnAsJsonKeepsStrings | ok |
| starrocks_dw_test | FlatJsonColumnCompactTest.testStreamingThresholdCountsJsonValueMemory | ok |
| starrocks_dw_test | FlatJsonColumnCompactTest.testStreamingThresholdIsSharedByTheJsonColumns | ok |
| starrocks_dw_test | FlatJsonColumnCompactTest.testValueStatsWithUnknownTypeBitsReadAsJson | ok |
| starrocks_dw_test | LakeColumnModeFlatJsonConfigTest.compaction_keeps_json_values_of_delta_column_groups | ok |
| starrocks_dw_test | LakeColumnModeFlatJsonConfigTest.compaction_streams_json_of_delta_column_groups_flat | ok |
| starrocks_dw_test | LakeColumnModeFlatJsonConfigTest.vertical_compaction_keeps_json_values_of_delta_column_groups | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.batch_after_txn_published_alone_keeps_its_rows/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.batch_after_txn_published_alone_keeps_its_rows/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.batch_after_txn_published_alone_reads_every_statement_log/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.batch_after_txn_published_alone_reads_every_statement_log/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.batch_retry_with_more_txns_applies_txn_again/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.batch_retry_with_more_txns_applies_txn_again/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.batch_retry_with_txn_first_applies_txn_again/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.batch_retry_with_txn_first_applies_txn_again/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_leaves_txn_logs_to_vacuum/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_leaves_txn_logs_to_vacuum/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_complete_sources_write_the_configured_format/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_complete_sources_write_the_configured_format/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_defaults_to_group_format/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_defaults_to_group_format/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_group_write_uses_its_own_file/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_group_write_uses_its_own_file/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_materializes_single_statement_that_logged_the_tablet/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_materializes_single_statement_that_logged_the_tablet/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_materializes_statements_that_logged_the_tablet/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_materializes_statements_that_logged_the_tablet/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_preserves_sources_on_target_probe_failure/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_preserves_sources_on_target_probe_failure/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_rejects_corrupt_group_without_overwriting_it/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_rejects_corrupt_group_without_overwriting_it/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_rejects_corrupt_prefix_with_missing_sources/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_rejects_corrupt_prefix_with_missing_sources/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_rejects_group_omitting_a_logged_statement/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_rejects_group_omitting_a_logged_statement/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_rejects_inconsistent_existing_group/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_rejects_inconsistent_existing_group/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_rejects_wrong_legacy_identity_with_missing_sources/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_rejects_wrong_legacy_identity_with_missing_sources/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_repairs_truncated_legacy_target_from_sources/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_repairs_truncated_legacy_target_from_sources/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_retry_across_enabling_group_writes_reads_the_legacy_log/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_retry_across_enabling_group_writes_reads_the_legacy_log/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_reuses_existing_group_with_writes_disabled/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_reuses_existing_group_with_writes_disabled/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_reuses_valid_legacy_with_missing_sources/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_reuses_valid_legacy_with_missing_sources/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_single_statement_keeps_legacy_format/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_single_statement_keeps_legacy_format/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_writes_legacy_format_with_group_writes_disabled/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.publish_log_version_writes_legacy_format_with_group_writes_disabled/1 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.retry_after_txn_published_alone_reads_every_statement_log/0 | ok |
| starrocks_dw_test | LakeMultiStatementPublishTest/LakeMultiStatementPublishTest.retry_after_txn_published_alone_reads_every_statement_log/1 | ok |
| starrocks_dw_test | LakePartialUpdateTest/LakePartialUpdateTest.test_dcg_segment_open_fills_data_cache_on_publish/0 | ok |
| starrocks_dw_test | LakePartialUpdateTest/LakePartialUpdateTest.test_dcg_segment_open_fills_data_cache_on_publish/1 | ok |
| starrocks_dw_test | LakePartialUpdateTest/LakePartialUpdateTest.test_dcg_segment_open_fills_data_cache_on_publish/2 | ok |
| starrocks_dw_test | LakePartialUpdateTest/LakePartialUpdateTest.test_dcg_segment_open_fills_data_cache_on_publish/3 | ok |
| starrocks_dw_test | LakePartialUpdateTest/LakePartialUpdateTest.test_dcg_segment_open_fills_data_cache_on_publish/4 | ok |
| starrocks_dw_test | LakePersistentIndexTest.test_sstable_opens_pass_recorded_size | ok |
| starrocks_dw_test | LakePrimaryKeyPublishTest/LakePrimaryKeyPublishTest.test_bundled_publish_retry_links_fe_base/0 | ok |
| starrocks_dw_test | LakePrimaryKeyPublishTest/LakePrimaryKeyPublishTest.test_bundled_publish_retry_links_fe_base/1 | ok |
| starrocks_dw_test | LakePrimaryKeyPublishTest/LakePrimaryKeyPublishTest.test_bundled_publish_retry_links_fe_base/2 | ok |
| starrocks_dw_test | LakePrimaryKeyPublishTest/LakePrimaryKeyPublishTest.test_bundled_publish_retry_links_fe_base/3 | ok |
| starrocks_dw_test | LakePrimaryKeyPublishTest/LakePrimaryKeyPublishTest.test_bundled_publish_retry_links_fe_base/4 | ok |
| starrocks_dw_test | LakePrimaryKeyPublishTest/LakePrimaryKeyPublishTest.test_cold_index_publish_persists_rebuild_flush/0 | ok |
| starrocks_dw_test | LakePrimaryKeyPublishTest/LakePrimaryKeyPublishTest.test_cold_index_publish_persists_rebuild_flush/1 | ok |
| starrocks_dw_test | LakePrimaryKeyPublishTest/LakePrimaryKeyPublishTest.test_cold_index_publish_persists_rebuild_flush/2 | ok |
| starrocks_dw_test | LakePrimaryKeyPublishTest/LakePrimaryKeyPublishTest.test_cold_index_publish_persists_rebuild_flush/3 | ok |
| starrocks_dw_test | LakePrimaryKeyPublishTest/LakePrimaryKeyPublishTest.test_cold_index_publish_persists_rebuild_flush/4 | ok |
| starrocks_dw_test | LakePrimaryKeyPublishTest/LakePrimaryKeyPublishTest.test_too_many_rebuild_files_flush_reaches_metadata/0 | ok |
| starrocks_dw_test | LakePrimaryKeyPublishTest/LakePrimaryKeyPublishTest.test_too_many_rebuild_files_flush_reaches_metadata/1 | ok |
| starrocks_dw_test | LakePrimaryKeyPublishTest/LakePrimaryKeyPublishTest.test_too_many_rebuild_files_flush_reaches_metadata/2 | ok |
| starrocks_dw_test | LakePrimaryKeyPublishTest/LakePrimaryKeyPublishTest.test_too_many_rebuild_files_flush_reaches_metadata/3 | ok |
| starrocks_dw_test | LakePrimaryKeyPublishTest/LakePrimaryKeyPublishTest.test_too_many_rebuild_files_flush_reaches_metadata/4 | ok |
| starrocks_dw_test | LakeReplicationTxnManagerStaticFunctionTest.conversion_preserves_overlap_across_versions | ok |
| starrocks_dw_test | LakeRowsetTest.WriterStoresEncodedSortKeyBounds | ok |
| starrocks_dw_test | LakeRowsetTest.test_get_rowsets_looks_up_each_schema_once | ok |
| starrocks_dw_test | LakeTabletManagerTest.txn_log_inspection_preserves_legacy_plain_and_header_formats | ok |
| starrocks_dw_test | LakeTabletManagerTest.txn_log_inspection_reads_group_in_both_modes | ok |
| starrocks_dw_test | LakeTabletManagerTest.txn_log_inspection_rejects_corrupt_and_truncated_headers | ok |
| starrocks_dw_test | LakeTabletManagerTest.txn_vlog_group_checksum_detects_corrupt_payload | ok |
| starrocks_dw_test | LakeTabletManagerTest.txn_vlog_group_preserves_statement_metadata_and_rejects_old_reader | ok |
| starrocks_dw_test | LakeTabletManagerTest.txn_vlog_group_read_prefers_the_legacy_file | ok |
| starrocks_dw_test | LakeTabletManagerTest.txn_vlog_group_reads_both_legacy_single_log_formats | ok |
| starrocks_dw_test | LakeTabletManagerTest.txn_vlog_group_rejects_incomplete_or_inconsistent_groups | ok |
| starrocks_dw_test | LakeTabletManagerTest.txn_vlog_group_rereads_after_corrupted_cache_drop | ok |
| starrocks_dw_test | LakeTabletManagerTest.txn_vlog_group_validation_failure_skips_cache_recovery | ok |
| starrocks_dw_test | LakeTabletReshardTest.DataDrivenSplitAtTruncatedSortKeyBoundKeepsAllRows | ok |
| starrocks_dw_test | LakeTabletReshardTest.SplitWithTruncatedSortKeyBoundsKeepsAllRows | ok |
| starrocks_dw_test | LakeTabletReshardTest.test_tablet_splitting_boundless_rowset_beside_bounded_uses_identical_fallback | ok |
| starrocks_dw_test | LakeTabletReshardTest.test_tablet_splitting_boundless_segment_colocate_uses_identical_fallback | ok |
| starrocks_dw_test | LakeTabletReshardTest.test_tablet_splitting_boundless_segment_uses_identical_fallback | ok |
| starrocks_dw_test | LakeTabletReshardTest.test_tablet_splitting_encoded_bounds_are_not_boundless | ok |
| starrocks_dw_test | LakeTabletReshardTest.test_tablet_splitting_segment_without_row_count_or_bounds_uses_identical_fallback | ok |
| starrocks_dw_test | LakeTabletReshardTest.test_tablet_splitting_zero_row_boundless_segment_still_splits | ok |
| starrocks_dw_test | LakeVacuumTest/LakeVacuumTest.test_delete_tablets_damaged_vlog_next_to_valid_counterpart/0 | ok |
| starrocks_dw_test | LakeVacuumTest/LakeVacuumTest.test_delete_tablets_damaged_vlog_next_to_valid_counterpart/1 | ok |
| starrocks_dw_test | LakeVacuumTest/LakeVacuumTest.test_delete_tablets_damaged_vlog_next_to_valid_counterpart/2 | ok |
| starrocks_dw_test | LakeVacuumTest/LakeVacuumTest.test_delete_tablets_statement_vlog_group/0 | ok |
| starrocks_dw_test | LakeVacuumTest/LakeVacuumTest.test_delete_tablets_statement_vlog_group/1 | ok |
| starrocks_dw_test | LakeVacuumTest/LakeVacuumTest.test_delete_tablets_statement_vlog_group/2 | ok |
| starrocks_dw_test | LakeVacuumTest/LakeVacuumTest.test_drop_tablet_cache_stops_at_version_not_in_metacache/0 | ok |
| starrocks_dw_test | LakeVacuumTest/LakeVacuumTest.test_drop_tablet_cache_stops_at_version_not_in_metacache/1 | ok |
| starrocks_dw_test | LakeVacuumTest/LakeVacuumTest.test_drop_tablet_cache_stops_at_version_not_in_metacache/2 | ok |
| starrocks_dw_test | LakeVacuumTest/LakeVacuumTest.test_drop_tablet_cache_walks_at_most_max_versions/0 | ok |
| starrocks_dw_test | LakeVacuumTest/LakeVacuumTest.test_drop_tablet_cache_walks_at_most_max_versions/1 | ok |
| starrocks_dw_test | LakeVacuumTest/LakeVacuumTest.test_drop_tablet_cache_walks_at_most_max_versions/2 | ok |
| starrocks_dw_test | LakeVacuumTest/LakeVacuumTest.test_vacuum_does_not_redelete_metadata_below_min_version/0 | ok |
| starrocks_dw_test | LakeVacuumTest/LakeVacuumTest.test_vacuum_does_not_redelete_metadata_below_min_version/1 | ok |
| starrocks_dw_test | LakeVacuumTest/LakeVacuumTest.test_vacuum_does_not_redelete_metadata_below_min_version/2 | ok |
| starrocks_dw_test | PageIOTest.test_shared_buffered_stream_keys_bundle_slices_like_random_access_file | ok |
| starrocks_dw_test | PersistentIndexSstableTest.test_open_sstable_file_passes_recorded_size | ok |
| starrocks_dw_test | RowsetColumnPartialUpdateTest/RowsetColumnPartialUpdateTest.skip_failed_partial_update_apply/0 | ok |
| starrocks_dw_test | RowsetColumnPartialUpdateTest/RowsetColumnPartialUpdateTest.skip_failed_partial_update_apply/1 | ok |
| starrocks_dw_test | RowsetColumnPartialUpdateTest/RowsetColumnPartialUpdateTest.skip_failed_partial_update_apply/2 | ok |
| starrocks_dw_test | RowsetMetaTest.explicit_overlap_survives_version_overwrite_and_reload | ok |
| starrocks_dw_test | RowsetMetaTest.overlap_flags_and_legacy_metadata | ok |
| starrocks_dw_test | SchemaChangeKeyConversionTest/SchemaChangeKeyConversionTest.test_key_conversion_order/0_1_0_1 | ok |
| starrocks_dw_test | SchemaChangeKeyConversionTest/SchemaChangeKeyConversionTest.test_key_conversion_order/2_1_0_1 | ok |
| starrocks_dw_test | SchemaChangeKeyConversionTest/SchemaChangeKeyConversionTest.test_sorted_generated_columns/0_1_0_1 | ok |
| starrocks_dw_test | SchemaChangeKeyConversionTest/SchemaChangeKeyConversionTest.test_sorted_generated_columns/2_1_0_1 | ok |
| starrocks_dw_test | SchemaChangeTest.historical_key_conversion_order | ok |
| starrocks_dw_test | SchemaChangeTest.historical_key_conversion_order_and_aggregation | ok |
| starrocks_dw_test | SchemaChangeTest.order_changing_key_conversions | ok |
| starrocks_dw_test | SchemaChangeTest.order_conversion_comparator_evidence | ok |
| starrocks_dw_test | SchemaChangeTest.order_conversion_exact_and_lossy_numeric | ok |
| starrocks_dw_test | SchemaChangeTest.order_conversion_uses_sort_keys | ok |
| starrocks_dw_test | SchemaChangeTest.order_preserving_key_conversions | ok |
| starrocks_dw_test | SchemaChangeTest.sorted_key_conversion_generated_columns | ok |
| starrocks_dw_test | SegmentIteratorTest.BitmapIndexKeepsPartiallyErasedOr | ok |
| starrocks_dw_test | SegmentIteratorTest.DcgSegmentOpenFollowsCallerIOOptionsAndStats | ok |
| starrocks_dw_test | SegmentMetaCollecterNaNTest.max_min_skip_nan_in_new_zone_map | ok |
| starrocks_dw_test | SegmentMetaCollecterNaNTest.nan_bound_of_old_zone_map_is_read_from_data | ok |
| starrocks_dw_test | SegmentMetaCollecterNaNTest.real_infinity_is_kept | ok |
| starrocks_dw_test | SegmentMetaCollecterNaNTest.segment_of_only_nan_answers_nan | ok |
| starrocks_dw_test | SegmentMetaCollecterTest.test_dcg_segment_open_fills_data_cache | ok |
| starrocks_dw_test | SegmentMetadataFilterTest.CorruptEncodedBoundsMayContain | ok |
| starrocks_dw_test | SegmentMetadataFilterTest.DroppedTrailingColumnsKeepLeadingExact | ok |
| starrocks_dw_test | SegmentMetadataFilterTest.EncodedBoundsPruneLikeLegacy | ok |
| starrocks_dw_test | SegmentMetadataFilterTest.EncodedNullLeadingMinMatchesLegacy | ok |
| starrocks_dw_test | SegmentMetadataFilterTest.TruncatedLeadingStringIsConservative | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.AbsentDecodesToEmpty | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.BarePrefixMaxIsCorruption | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.CutStringMinimumExactness | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.DamagedEncodedHeaderIsCorruption | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.DeprecatedOnlyStillDecodes | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.DeprecatedPairWinsOverEncoded | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.DeprecatedPairWinsOverTruncatedEncoded | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.DeprecatedPairWinsOverUnreadableEncoded | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.EmptyDeprecatedPairHidesStaleEncoded | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.HaveArity | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.HaveArityDoesNotReadValues | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.LeadingDecode | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.LeadingDecodeIgnoresLaterColumns | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.MalformedEncodedValuesAreCorruption | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.NullSuccessorMaxIsCorruption | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.OneSidedEmptyDeprecatedPairIsAbsent | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.SetClearsDeprecatedPairAndStaleEncoded | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.SetEmptyClearsAll | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.SetUnsupportedFallsBackToDeprecated | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.SetWritesEncodedOnly | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.SidesTruncateIndependently | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.SingleFieldsAreIgnored | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.TruncatedPairArityExactnessAndLeadingDecode | ok |
| starrocks_dw_test | SegmentSortKeyBoundsTest.UnknownEncodedFormatVersionIsAbsent | ok |
| starrocks_dw_test | SizeTieredCompactionPolicyTest.single_nonoverlapping_rowset_force_base_is_skipped | ok |
| starrocks_dw_test | SizeTieredCompactionPolicyTest.single_nonoverlapping_rowset_is_skipped | ok |
| starrocks_dw_test | SizeTieredCompactionPolicyTest.single_overlapping_rowset_below_default_threshold | ok |
| starrocks_dw_test | SizeTieredCompactionPolicyTest.single_overlapping_rowset_compacts_at_default_threshold | ok |
| starrocks_dw_test | SizeTieredCompactionPolicyTest.single_overlapping_rowset_force_base_compaction | ok |
| starrocks_dw_test | SizeTieredCompactionPolicyTest.single_segment_rowset_is_skipped | ok |
| starrocks_dw_test | SortKeyBoundsTest.CharMatchesLegacyNormalization | ok |
| starrocks_dw_test | SortKeyBoundsTest.DecimalPrecisionLimits | ok |
| starrocks_dw_test | SortKeyBoundsTest.DecodeRejectsMalformed | ok |
| starrocks_dw_test | SortKeyBoundsTest.EncodeRejectsTooManyColumns | ok |
| starrocks_dw_test | SortKeyBoundsTest.EncodeRejectsUnsupportedAndEmpty | ok |
| starrocks_dw_test | SortKeyBoundsTest.EncodesBooleanAndDecimal256LikeKeyCoder | ok |
| starrocks_dw_test | SortKeyBoundsTest.EncodesDocumentedLayout | ok |
| starrocks_dw_test | SortKeyBoundsTest.MatchesLegacyDecode | ok |
| starrocks_dw_test | SortKeyBoundsTest.PreservesOrderForEqualHeaders | ok |
| starrocks_dw_test | SortKeyBoundsTest.RoundTripDecimalV2 | ok |
| starrocks_dw_test | SortKeyBoundsTest.RoundTripEveryType | ok |
| starrocks_dw_test | SortKeyBoundsTest.RoundTripNulls | ok |
| starrocks_dw_test | SortKeyBoundsTest.RoundTripStringEdgeCases | ok |
| starrocks_dw_test | SortKeyBoundsTest.ZeroDateMatchesLegacy | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.CharIsNormalizedBeforeTruncation | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.CodePointSuccessorSkipsSurrogatesAndCarries | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.CodePointSuccessorWidthTransitions | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.CutNeverSplitsAValidCodePoint | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.DateTimeSuccessorRollsOver | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.DecimalSuccessorStopsAtItsPrecision | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.DecodeRejectsMalformedV2Header | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.FixedWidthSuccessorPerType | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.InvalidBytesAreSingleByteUnits | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.InvalidBytesInsideTheCutAreKept | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.MalformedSequencesAreSingleByteUnits | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.MaxBacksOffOverNull | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.MaxBacksOffWhenColumnHasNoSuccessor | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.MaxUntruncatedWhenNoColumnHasSuccessor | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.MinDropsColumnsMaxTakesSuccessor | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.NoSuccessorAtTypeMaximum | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.StaysV1WhenPayloadFits | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.StringCutOnCodePointBoundary | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.TrailingInvalidByteGetsAByteSuccessor | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.TruncatedBoundsAreConservative | ok |
| starrocks_dw_test | SortKeyBoundsTruncationTest.VarbinaryCodePointsAreUnits | ok |
| starrocks_dw_test | SortKeySamplerSegmentTest.TruncatedMinUsesDataPagePath | ok |
| starrocks_dw_test | SortKeySamplerSegmentTest.path_b_returns_char_samples_without_padding | ok |
| starrocks_dw_test | SortKeySamplingSplitterTest.SplitRangesIdenticalAcrossRepresentations | ok |
| starrocks_dw_test | SortKeySamplingSplitterTest.SplitTabletIdenticalAcrossRepresentations | ok |
| starrocks_dw_test | SortKeySamplingSplitterTest.an_out_of_range_segment_with_truncated_bounds_does_not_starve_the_in_range_one | ok |
| starrocks_dw_test | SortKeySamplingSplitterTest.char_key_split_from_lower_bound_does_not_collapse_on_padded_rows | ok |
| starrocks_dw_test | SortKeySamplingSplitterTest.char_key_split_without_range_publishes_no_padded_boundary | ok |
| starrocks_dw_test | SortKeySamplingSplitterTest.composite_char_key_split_keeps_boundaries_unpadded | ok |
| starrocks_dw_test | TableReaderTest.test_multi_get_char_is_not_padded | ok |
| starrocks_dw_test | TabletSchemaMapTest.test_emplace_checks_unique_id_outside_lock | ok |
| starrocks_dw_test | TabletSchemaMapTest.test_emplace_concurrent | ok |
| starrocks_dw_test | TabletSplitterTest.CanPruneAcceptsTruncatedBoundsAtCurrentArity | ok |
| starrocks_dw_test | TabletSplitterTest.CanPruneRejectsTruncatedBoundsOfOlderArity | ok |
| starrocks_dw_test | TabletSplitterTest.ColocateSynthesisSkipsInexactTruncatedBounds | ok |
| starrocks_dw_test | TabletSplitterTest.CorruptEncodedBoundsFailOwnership | ok |
| starrocks_dw_test | TabletSplitterTest.NarrowerEncodedBoundsAreNotPrunable | ok |
| starrocks_dw_test | TabletSplitterTest.OwnershipOfSegmentWhoseTruncatedMinIsTheBoundary | ok |
| starrocks_dw_test | TabletSplitterTest.OwnershipWithTruncatedBoundsNeverDropsRows | ok |
| starrocks_dw_test | TabletSplitterTest.UnknownEncodedFormatVersionIsNotPrunable | ok |
| starrocks_dw_test | TabletUpdatesTest.test_skip_apply | ok |
| starrocks_dw_test | TabletUpdatesTest.test_skip_apply_rejects_persisted_apply | ok |
| starrocks_dw_test | TabletUpdatesTest.test_skip_apply_with_persistent_index | ok |
| starrocks_dw_test | TestHll.DuplicateAtExplicitCapacity | ok |
| starrocks_dw_test | TestHll.UpdateAfterExplicitMergeAllocationFailure | ok |
| starrocks_test | AggStateFunctionsTest.test_nullable_wrapper_single_row_update_keeps_null_rows | ok |
| starrocks_test | AggStateFunctionsTest.test_state_combinators_keep_percentile_approx_compression | ok |
| starrocks_test | AggregateSpillSelectionTest.AutomaticFallbackHonorsEachOperatorMask | ok |
| starrocks_test | AggregateSpillSelectionTest.GlobalAggregateAndSmallLimitKeepExistingNonSpillBehavior | ok |
| starrocks_test | AggregateSpillSelectionTest.MapAndNestedMapUsePartitionwiseSpill | ok |
| starrocks_test | AggregateSpillSelectionTest.OrderableKeysKeepSortedSpillUnlessExplicitlyPartitionwise | ok |
| starrocks_test | AggregateTest.test_approx_top_k_convert_to_serialize_format | ok |
| starrocks_test | AggregateTest.test_approx_top_k_convert_to_serialize_format_nullable | ok |
| starrocks_test | AggregateTest.test_approx_top_k_reset_drops_previous_counters | ok |
| starrocks_test | AggregateTest.test_percentile_nan_rate_is_out_of_range | ok |
| starrocks_test | AggregateTest.test_spark_collect_list_and_set | ok |
| starrocks_test | AggregateTest.test_spark_collect_set_floating_dedup_observes_cancel | ok |
| starrocks_test | AggregateTest.test_spark_collect_set_floating_point | ok |
| starrocks_test | AggregateTest.test_spark_collect_set_integral_floating_dedup_is_linear | ok |
| starrocks_test | ArrayFunctionsTest.array_contains_all_computed_const_argument | ok |
| starrocks_test | ArrayFunctionsTest.array_generate_date_reaches_zero_date | ok |
| starrocks_test | ArrayFunctionsTest.array_sort_floating_nan_is_the_greatest | ok |
| starrocks_test | ArrayFunctionsTest.spark_array_contains_position_remove_floating | ok |
| starrocks_test | ArrayFunctionsTest.spark_array_distinct_floating_by_version | ok |
| starrocks_test | ArrayFunctionsTest.spark_array_intersect_except_floating_by_version | ok |
| starrocks_test | ArrayFunctionsTest.spark_array_max_min_floating | ok |
| starrocks_test | ArrayFunctionsTest.spark_arrays_overlap_floating_by_version | ok |
| starrocks_test | ArrowConverterTest.NestedStructNullMasksDecimalOverflowAcrossSlices | ok |
| starrocks_test | ArrowConverterTest.NullStructDoesNotFilterHiddenDecimalOverflow | ok |
| starrocks_test | ArrowConverterTest1011.test_date32_to_datetime | ok |
| starrocks_test | ArrowConverterTest1022.test_date64_to_date | ok |
| starrocks_test | ArrowConverterTest1033.test_date64_to_datetime | ok |
| starrocks_test | ArrowConverterTest1044.test_timestamp_to_date | ok |
| starrocks_test | ArrowConverterTest1067.test_timestamp_to_datetime | ok |
| starrocks_test | ArrowConverterTest1092.test_timestamp_fractional_epoch_boundaries | ok |
| starrocks_test | ArrowConverterTest1187.test_timestamp_dst_zone_matches_cctz | ok |
| starrocks_test | ArrowConverterTest1276.test_timestamp_convert_naive_preserves_wall_clock | ok |
| starrocks_test | ArrowConverterTest1473.test_decimalv2 | ok |
| starrocks_test | ArrowConverterTest1507.test_decimal32 | ok |
| starrocks_test | ArrowConverterTest1536.test_decimal64 | ok |
| starrocks_test | ArrowConverterTest1570.test_decimal128 | ok |
| starrocks_test | ArrowConverterTest1693.test_map_to_json | ok |
| starrocks_test | ArrowConverterTest1724.test_convert_list_array | ok |
| starrocks_test | ArrowConverterTest1746.test_convert_list_array_cast | ok |
| starrocks_test | ArrowConverterTest1793.test_convert_nest_list_array | ok |
| starrocks_test | ArrowConverterTest1816.test_convert_nullable_list_array | ok |
| starrocks_test | ArrowConverterTest1854.test_convert_map | ok |
| starrocks_test | ArrowConverterTest1871.test_convert_nullable_map | ok |
| starrocks_test | ArrowConverterTest1899.test_convert_struct | ok |
| starrocks_test | ArrowConverterTest1929.test_convert_struct_null | ok |
| starrocks_test | ArrowConverterTest1959.test_convert_struct_less_column | ok |
| starrocks_test | ArrowConverterTest1998.test_convert_struct_more_column | ok |
| starrocks_test | ArrowConverterTest272.test_copyable_converter_int8 | ok |
| starrocks_test | ArrowConverterTest284.test_copyable_converter_uint64 | ok |
| starrocks_test | ArrowConverterTest299.test_assignable_converter_float | ok |
| starrocks_test | ArrowConverterTest313.test_nullable_copyable_converter_int32 | ok |
| starrocks_test | ArrowConverterTest329.test_nullable_assignable_converter_uint16 | ok |
| starrocks_test | ArrowConverterTest519.test_binary_strict | ok |
| starrocks_test | ArrowConverterTest530.test_binary_nonstrict | ok |
| starrocks_test | ArrowConverterTest541.test_nullable_binary_strict | ok |
| starrocks_test | ArrowConverterTest552.test_nullable_binary_nonstrict | ok |
| starrocks_test | ArrowConverterTest593.test_char_fail_strict | ok |
| starrocks_test | ArrowConverterTest597.test_varchar_fail_strict | ok |
| starrocks_test | ArrowConverterTest601.test_char_fail_nonstrict | ok |
| starrocks_test | ArrowConverterTest605.test_varchar_fail_nonstrict | ok |
| starrocks_test | ArrowConverterTest609.test_binary_fail_strict | ok |
| starrocks_test | ArrowConverterTest613.test_binary_fail_nonstrict | ok |
| starrocks_test | ArrowConverterTest747.PARALLEL_TESTixed_size_string_pass | ok |
| starrocks_test | ArrowConverterTest767.PARALLEL_TESTixed_size_string_fail | ok |
| starrocks_test | ArrowConverterTest779.PARALLEL_TESTixed_size_binary_pass | ok |
| starrocks_test | ArrowConverterTest799.PARALLEL_TESTixed_size_binary_fail | ok |
| starrocks_test | ArrowConverterTest999.test_date32_to_date | ok |
| starrocks_test | ArrowFuncCallStubTest.ConcurrentCallsDoNotOverlap | ok |
| starrocks_test | ArrowFuncCallStubTest.OutlivesFunctionContext | ok |
| starrocks_test | BackendOptionsTest.WaitForNonLoopbackDisabledByZeroTimeout | ok |
| starrocks_test | BackendOptionsTest.WaitForNonLoopbackGivesUpAfterTimeout | ok |
| starrocks_test | BackendOptionsTest.WaitForNonLoopbackPicksUpLateAddress | ok |
| starrocks_test | BackendOptionsTest.WaitForNonLoopbackPropagatesProviderError | ok |
| starrocks_test | BackendOptionsTest.WaitForNonLoopbackReturnsAtOnceWhenAvailable | ok |
| starrocks_test | BatchRunCounterTest.deterministic_all_zero_all_one_and_single_flip | ok |
| starrocks_test | BatchRunCounterTest.tail_sizes_and_patterns | ok |
| starrocks_test | BatchRunCounterTest.unsigned_filter_values | ok |
| starrocks_test | BeHandlerNeedAuthTest.allow_anonymous_health_probe_exempts_only_health | ok |
| starrocks_test | CSVScannerTestParams/CSVScannerTest.test_stream_pipe_reports_received_bytes/0 | ok |
| starrocks_test | CSVScannerTestParams/CSVScannerTest.test_stream_pipe_reports_received_bytes/1 | ok |
| starrocks_test | ChunkPredicateBuilderTest.normalize_or_with_in_all_null_and_branch | ok |
| starrocks_test | ChunkPredicateBuilderTest.normalize_or_with_in_all_null_branch | ok |
| starrocks_test | ChunkPredicateBuilderTest.normalized_in_all_null_date_is_eof | ok |
| starrocks_test | ChunkPredicateBuilderTest.normalized_in_all_null_is_eof | ok |
| starrocks_test | ChunkPredicateBuilderTest.varchar_binary_pred_with_plain_column_constant | ok |
| starrocks_test | ChunksSorterTest.floating_compare_nan_is_the_greatest | ok |
| starrocks_test | ChunksSorterTest.floating_sort_puts_nan_last_ascending_first_descending | ok |
| starrocks_test | ChunksSorterTest.floating_sort_with_many_nan_is_ordered | ok |
| starrocks_test | ColumnConverterTest.ByteArrayDecimalVariableLength | ok |
| starrocks_test | ColumnConverterTest.Int96SignedNanosecondsFileRead | ok |
| starrocks_test | ColumnConverterTest.Int96SignedNanosecondsRoundTrip | ok |
| starrocks_test | ColumnHelperTest.num_packed_rows_with_size_one_const | ok |
| starrocks_test | DateColumnReaderTest.test_datetime_before_epoch | ok |
| starrocks_test | DateValueTest.add_out_of_range | ok |
| starrocks_test | DecimalNullRowReportErrorTest.add_sub_mul_ignore_null_row | ok |
| starrocks_test | DecimalNullRowReportErrorTest.bigint_to_decimal_ignores_null_row | ok |
| starrocks_test | DecimalNullRowReportErrorTest.cast_result_owns_its_null_column | ok |
| starrocks_test | DecimalNullRowReportErrorTest.const_operand_scale_up_overflow | ok |
| starrocks_test | DecimalNullRowReportErrorTest.date_to_decimal_ignores_null_row | ok |
| starrocks_test | DecimalNullRowReportErrorTest.datetime_to_decimal_ignores_null_row | ok |
| starrocks_test | DecimalNullRowReportErrorTest.decimal_to_date_and_decimalv2_ignore_null_row | ok |
| starrocks_test | DecimalNullRowReportErrorTest.decimal_to_decimal_ignores_null_row | ok |
| starrocks_test | DecimalNullRowReportErrorTest.decimal_to_number_and_time_ignore_null_row | ok |
| starrocks_test | DecimalNullRowReportErrorTest.decimalv2_to_decimal_ignores_null_row | ok |
| starrocks_test | DecimalNullRowReportErrorTest.div_and_mod_by_zero_yield_null | ok |
| starrocks_test | DecimalNullRowReportErrorTest.div_and_mod_ignore_null_divisor | ok |
| starrocks_test | DecimalNullRowReportErrorTest.double_to_decimal_ignores_null_row | ok |
| starrocks_test | DecimalNullRowReportErrorTest.one_row_const_lhs_with_nullable_rhs | ok |
| starrocks_test | DecimalNullRowReportErrorTest.string_to_decimal_ignores_null_row | ok |
| starrocks_test | DecimalNullRowReportErrorTest.string_to_decimal_reports_non_null_row | ok |
| starrocks_test | ExchangeSinkOperatorTest.shuffle_buffer_flush_disabled_by_session_variable | ok |
| starrocks_test | ExchangeSinkOperatorTest.shuffle_buffer_flush_keeps_capacity_when_reference_memory_dominates | ok |
| starrocks_test | ExchangeSinkOperatorTest.shuffle_buffer_flush_releases_capacity_when_container_memory_dominates | ok |
| starrocks_test | ExchangeSinkOperatorTest.shuffle_chunk_buffer_counters | ok |
| starrocks_test | ExchangeSinkOperatorTest.shuffle_chunk_buffer_counters_follow_flat_json_degrade | ok |
| starrocks_test | ExchangeSinkOperatorTest.shuffle_chunk_buffer_counters_follow_reset | ok |
| starrocks_test | ExprTest.EvaluateConstChecksMemoryLimit | ok |
| starrocks_test | ExprTest.InConstPredicateOpenChecksMemoryLimit | ok |
| starrocks_test | FailPointTest.one_to_any_barrier_a_times_out | ok |
| starrocks_test | FailPointTest.one_to_any_barrier_a_waits_for_b | ok |
| starrocks_test | FailPointTest.one_to_any_barrier_b_before_a_on_same_thread | ok |
| starrocks_test | FileReaderTest.StructSubfieldStringBloomFilter | ok |
| starrocks_test | FileReaderTest.TestDictFilterRegistersColumnOnceForMultipleConjuncts | ok |
| starrocks_test | FileReaderTest.TestStructDictFilterRegistersEachSubFieldPathOnce | ok |
| starrocks_test | FileReaderTest.boolean_rle_dictionary | ok |
| starrocks_test | FileReaderTest.test_rle_boolean_values | ok |
| starrocks_test | GlbkFunctionsTest.all_constant_arguments_give_constant_result | ok |
| starrocks_test | GlbkFunctionsTest.date_delta_alias_matches_gl_date_delta | ok |
| starrocks_test | GlbkFunctionsTest.decode_arity_two_is_error | ok |
| starrocks_test | GlbkFunctionsTest.decode_known_values | ok |
| starrocks_test | GlbkFunctionsTest.decode_per_row | ok |
| starrocks_test | GlbkFunctionsTest.delta_constant_offsets_match_per_row | ok |
| starrocks_test | GlbkFunctionsTest.delta_errors | ok |
| starrocks_test | GlbkFunctionsTest.delta_known_values | ok |
| starrocks_test | GlbkFunctionsTest.diff_values_and_errors | ok |
| starrocks_test | GlbkFunctionsTest.dtype_functions | ok |
| starrocks_test | GlbkFunctionsTest.format_constant_pattern_matches_per_row | ok |
| starrocks_test | GlbkFunctionsTest.format_errors | ok |
| starrocks_test | GlbkFunctionsTest.format_known_values | ok |
| starrocks_test | GlbkFunctionsTest.registered_builtins | ok |
| starrocks_test | GlbkFunctionsTest.unsupported_arity_returns_null | ok |
| starrocks_test | HdfsScannerTest.TestUpdateMinMaxColumnsKeepsQueriedColumnWithoutStats | ok |
| starrocks_test | IcebergChunkSinkTest.test_time_transform_partition_value_before_epoch | ok |
| starrocks_test | IcebergDeleteSinkTest.same_file_across_different_computed_partitions_uses_single_writer | ok |
| starrocks_test | IcebergTableSinkTest.static_partition_sink_plain_identity_and_cast_const | ok |
| starrocks_test | IcebergTableSinkTest.static_partition_sink_uses_partition_exprs | ok |
| starrocks_test | JavaDoubleToStringTest.charsApiWritesWithoutTerminator | ok |
| starrocks_test | JavaDoubleToStringTest.digitLayerExposesFloatingDecimalFields | ok |
| starrocks_test | JavaDoubleToStringTest.digitModeValuesAreTheFeContract | ok |
| starrocks_test | JavaDoubleToStringTest.doubleMatchesJdk17 | ok |
| starrocks_test | JavaDoubleToStringTest.doubleMatchesJdk21Shortest | ok |
| starrocks_test | JavaDoubleToStringTest.floatMatchesJdk17 | ok |
| starrocks_test | JavaDoubleToStringTest.floatMatchesJdk21Shortest | ok |
| starrocks_test | JavaDoubleToStringTest.sparkCastExamples | ok |
| starrocks_test | JniScannerTest.test_close_clears_pending_java_exception | ok |
| starrocks_test | JniScannerTest.test_close_from_bthread_runs_jni_on_pthread | ok |
| starrocks_test | JsonDocumentStreamParserTest.batch_size_grows_far_from_the_start | ok |
| starrocks_test | JsonDocumentStreamParserTest.no_truncated_tail | ok |
| starrocks_test | JsonDocumentStreamParserTest.truncated_tail | ok |
| starrocks_test | JsonDocumentStreamParserTest.truncated_tail_after_batch_size_grows | ok |
| starrocks_test | JsonDocumentStreamParserTest.truncated_tail_larger_than_batch | ok |
| starrocks_test | JsonDocumentStreamParserTest.truncated_tail_multi_batch | ok |
| starrocks_test | JsonDocumentStreamParserTest.truncated_tail_without_complete_document | ok |
| starrocks_test | JsonFlattenerTest.testCompactionMovingRepeatedKeyOutOfRemainKeepsEveryCopy | ok |
| starrocks_test | JsonFlattenerTest.testDeriverKeepsRepeatedObjectInRemain | ok |
| starrocks_test | JsonFlattenerTest.testLegacyNegativeLargeintSubColumnKeepsSign | ok |
| starrocks_test | JsonFlattenerTest.testNumericPathTypeKeepsValuesExact | ok |
| starrocks_test | JsonFlattenerTest.testReadKeyHoldingObjectsAndOtherValues | ok |
| starrocks_test | JsonFlattenerTest.testRemainFilterReportsKeysBelowAPrunedObject | ok |
| starrocks_test | JsonFlattenerTest.testRemainFilterReportsKeysNestedUnderASkippedKey | ok |
| starrocks_test | JsonFlattenerTest.testRepeatedKeysFlattenOneValuePerRow | ok |
| starrocks_test | JsonFunctionsTest.get_json_string_large_negative_double | ok |
| starrocks_test | JsonMergerTest.EmptyRootPathPreservesWholeDocument | ok |
| starrocks_test | JsonMergerTest.NonObjectRootDoesNotMatchParentPath | ok |
| starrocks_test | JsonMergerTest.ParentObjectMergesFlatAndRemainingFields | ok |
| starrocks_test | JsonMergerTest.ParentPathDoesNotCrossNonObjectPrefix | ok |
| starrocks_test | JsonMergerTest.ParentPathMergesValuesWithoutRemainingParent | ok |
| starrocks_test | JsonMergerTest.ParentPathPreservesRemainingValue | ok |
| starrocks_test | JsonMergerTest.ParentPathUsesSameRepeatedKeyAsWholeJson | ok |
| starrocks_test | JsonMergerTest.ParentPathWithoutRemainPreservesMissingValues | ok |
| starrocks_test | JsonMergerTest.WholeDocumentPreservesNonObjectRoots | ok |
| starrocks_test | JsonMergerTest.WholeDocumentPreservesNoneMarker | ok |
| starrocks_test | JsonParserTest1031.test_big_value | ok |
| starrocks_test | JsonParserTest1054.test_big_json | ok |
| starrocks_test | JsonParserTest1077.test_document_stream_parser_invalid_type_array | ok |
| starrocks_test | JsonParserTest1096.test_document_stream_parser_invalid_type_not_object | ok |
| starrocks_test | JsonParserTest1114.test_document_stream_parser_with_jsonroot_invalid_type_array | ok |
| starrocks_test | JsonParserTest1138.test_array_parser_with_jsonroot_invalid_type_array | ok |
| starrocks_test | JsonParserTest604.test_json_array_parser | ok |
| starrocks_test | JsonParserTest662.test_json_document_stream_parser_with_jsonroot | ok |
| starrocks_test | JsonParserTest723.test_json_array_parser_with_jsonroot | ok |
| starrocks_test | JsonParserTest784.test_expanded_json_document_stream_parser_with_jsonroot | ok |
| starrocks_test | JsonParserTest846.test_expanded_json_array_parser_with_jsonroot | ok |
| starrocks_test | JsonParserTest906.test_illegal_document_stream | ok |
| starrocks_test | JsonParserTest937.test_big_illegal_document_stream | ok |
| starrocks_test | JsonParserTest966.test_illegal_json_array | ok |
| starrocks_test | JsonParserTest999.test_big_illegal_json_array | ok |
| starrocks_test | JsonScannerTest.cancelled_pipe_does_not_report_bad_row | ok |
| starrocks_test | JsonScannerTruncatedDocTest.file_without_complete_document | ok |
| starrocks_test | JsonScannerTruncatedDocTest.json_root | ok |
| starrocks_test | JsonScannerTruncatedDocTest.json_root_with_strip_outer_array | ok |
| starrocks_test | JsonScannerTruncatedDocTest.kafka_message_with_missing_value | ok |
| starrocks_test | JsonScannerTruncatedDocTest.kafka_message_with_only_truncated_document | ok |
| starrocks_test | JsonScannerTruncatedDocTest.kafka_message_with_trailing_truncated_document | ok |
| starrocks_test | JsonScannerTruncatedDocTest.kafka_truncated_messages_between_good_messages | ok |
| starrocks_test | JsonScannerTruncatedDocTest.many_truncated_messages | ok |
| starrocks_test | JsonScannerTruncatedDocTest.multi_batch | ok |
| starrocks_test | JsonScannerTruncatedDocTest.multi_batch_with_document_larger_than_batch | ok |
| starrocks_test | JsonScannerTruncatedDocTest.rejected_record | ok |
| starrocks_test | JsonScannerTruncatedDocTest.stream_load_body_with_trailing_truncated_document | ok |
| starrocks_test | JsonScannerTruncatedDocTest.strip_outer_array | ok |
| starrocks_test | JsonScannerTruncatedDocTest.trailing_document_with_extra_closing_brace | ok |
| starrocks_test | JsonScannerTruncatedDocTest.trailing_whitespace | ok |
| starrocks_test | JsonScannerTruncatedDocTest.truncated_messages_count_toward_the_chunk | ok |
| starrocks_test | LakeServiceTest.test_drop_tablet_cache_limits_requests_on_pool | ok |
| starrocks_test | LakeServiceTest.test_publish_log_version_preserves_statement_metadata | ok |
| starrocks_test | LikeTest.substringLikeOwnsItsNullColumn | ok |
| starrocks_test | LocalTabletsChannelTest.test_fail_close_when_persist_txns_fails | ok |
| starrocks_test | LocalTabletsChannelTest.test_persist_all_tablets_when_last_request_has_no_rows | ok |
| starrocks_test | LocalTabletsChannelTest.test_persist_committed_secondary_replicas | ok |
| starrocks_test | LocalTabletsChannelTest.test_persist_only_committed_tablets | ok |
| starrocks_test | LogicalSplitMorselQueueTest.overlapped_rowset_without_segments_does_not_crash | ok |
| starrocks_test | LogicalSplitMorselQueueTest.segment_load_failure_fails_query | ok |
| starrocks_test | MinMaxFilterNaNSerdeTest.nan_bounds_from_older_peer_filter_nothing | ok |
| starrocks_test | MinMaxFilterNaNTest/0.fill_from_nullable_column_ignores_nan_position | ok |
| starrocks_test | MinMaxFilterNaNTest/0.finite_bounds_from_a_peer_are_kept | ok |
| starrocks_test | MinMaxFilterNaNTest/0.global_merge_keeps_keys_of_partials_with_nan | ok |
| starrocks_test | MinMaxFilterNaNTest/0.infinities_are_ordinary_keys | ok |
| starrocks_test | MinMaxFilterNaNTest/0.insert_skips_nan_in_any_position | ok |
| starrocks_test | MinMaxFilterNaNTest/0.merge_partial_filters_with_nan | ok |
| starrocks_test | MinMaxFilterNaNTest/0.nan_probe_passes | ok |
| starrocks_test | MinMaxFilterNaNTest/0.only_nan_keys_leave_an_empty_range | ok |
| starrocks_test | MinMaxFilterNaNTest/0.topn_filter_keeps_infinities_and_nan | ok |
| starrocks_test | MinMaxFilterNaNTest/0.zonemap_keeps_segments_with_earlier_keys | ok |
| starrocks_test | MinMaxFilterNaNTest/1.fill_from_nullable_column_ignores_nan_position | ok |
| starrocks_test | MinMaxFilterNaNTest/1.finite_bounds_from_a_peer_are_kept | ok |
| starrocks_test | MinMaxFilterNaNTest/1.global_merge_keeps_keys_of_partials_with_nan | ok |
| starrocks_test | MinMaxFilterNaNTest/1.infinities_are_ordinary_keys | ok |
| starrocks_test | MinMaxFilterNaNTest/1.insert_skips_nan_in_any_position | ok |
| starrocks_test | MinMaxFilterNaNTest/1.merge_partial_filters_with_nan | ok |
| starrocks_test | MinMaxFilterNaNTest/1.nan_probe_passes | ok |
| starrocks_test | MinMaxFilterNaNTest/1.only_nan_keys_leave_an_empty_range | ok |
| starrocks_test | MinMaxFilterNaNTest/1.topn_filter_keeps_infinities_and_nan | ok |
| starrocks_test | MinMaxFilterNaNTest/1.zonemap_keeps_segments_with_earlier_keys | ok |
| starrocks_test | MinMaxPredicateTest.double_nan_build_and_probe | ok |
| starrocks_test | MinMaxPredicateTest.float_nan_build_and_probe | ok |
| starrocks_test | OrcSuppressPresentStreamTest.TestSuppressPresentStreamWithCompressionKinds | ok |
| starrocks_test | PageIndexFailedReadTest.consistent_offset_index_is_used_for_reading | ok |
| starrocks_test | PageIndexFailedReadTest.consistent_page_index_prunes_pages | ok |
| starrocks_test | PageIndexFailedReadTest.empty_offset_index_is_not_used_for_reading | ok |
| starrocks_test | PageIndexFailedReadTest.failed_offset_index_read_is_not_cached | ok |
| starrocks_test | PageIndexFailedReadTest.mismatched_page_counts_skip_filtering_and_indexed_read | ok |
| starrocks_test | ParquetEncodingTest.PlainStringWithNullsGrowsGeometricallyAcrossPages | ok |
| starrocks_test | ParquetEncodingTest.RleBooleanCorruptInput | ok |
| starrocks_test | ParquetEncodingTest.RleBooleanHandCraftedStream | ok |
| starrocks_test | ParquetEncodingTest.RleBooleanRoundTrip | ok |
| starrocks_test | ParquetEncodingTest.RleBooleanUnalignedSizes | ok |
| starrocks_test | ParquetFileWriterTest.TestWriteTimestamptzAdjustedToUtc | ok |
| starrocks_test | PyWorkerManagerEnvTest.worker_in_use_is_not_expired | ok |
| starrocks_test | RangeRouterTest.CharCutWithNullValueRoutesPaddedRows | ok |
| starrocks_test | RangeRouterTest.CharSlotWiderThanBoundRoutesTheSame | ok |
| starrocks_test | RangeRouterTest.CompositeCharCutRoutesASubsetOfRows | ok |
| starrocks_test | RangeRouterTest.CompositeCharCutRoutesPaddedKeyColumnsByValue | ok |
| starrocks_test | RangeRouterTest.CompositeCharCutRoutesPaddedRowsByValue | ok |
| starrocks_test | RangeRouterTest.EmptyCharValueRoutesBeforeOtherValues | ok |
| starrocks_test | RangeRouterTest.NullableCharRoutingColumnSortsNullsFirst | ok |
| starrocks_test | RangeRouterTest.SingleColumnCharCutRoutesPaddedRows | ok |
| starrocks_test | RangeRouterTest.VarcharNextToACharColumnIsNotCut | ok |
| starrocks_test | RangeRouterTest.VarcharValuesWithNulBytesAreNotCut | ok |
| starrocks_test | RegexpSplitTest.emptyPatternEndsAfterTheLimitedToken | ok |
| starrocks_test | RegexpSplitTest.emptyPatternOfAnEmptyString | ok |
| starrocks_test | RegexpSplitTest.getBeforeSetReturnsFalse | ok |
| starrocks_test | RuntimeMembershipFilterTest.TestGlobalBloomFilterOnConstantColumnUsesThePartitionOfEachRow | ok |
| starrocks_test | SinkBufferCancelTest.memory_limit_off_when_config_not_positive | ok |
| starrocks_test | SparkAnsiAggregateTest.decimalAvgOverflow | ok |
| starrocks_test | SparkAnsiAggregateTest.decimalSumOverflow | ok |
| starrocks_test | SparkAnsiAggregateTest.emptyPartialStateDoesNotPinTheEvalMode | ok |
| starrocks_test | SparkAnsiAggregateTest.integerSum | ok |
| starrocks_test | SparkAnsiAggregateTest.windowFrameOverflowRaisesInAnsi | ok |
| starrocks_test | SparkAnsiArithmeticTest.addAnsiRaises | ok |
| starrocks_test | SparkAnsiArithmeticTest.addLegacyWraps | ok |
| starrocks_test | SparkAnsiArithmeticTest.addNarrowTypesUseBinaryArithmeticOverflow | ok |
| starrocks_test | SparkAnsiArithmeticTest.addTryReturnsNull | ok |
| starrocks_test | SparkAnsiArithmeticTest.batchRemainderAndDivideWriteTheRowsBehindANullOperand | ok |
| starrocks_test | SparkAnsiArithmeticTest.decimalAddSubtractMultiplyKeepTheIntegerDigitsAbove38 | ok |
| starrocks_test | SparkAnsiArithmeticTest.decimalCheck | ok |
| starrocks_test | SparkAnsiArithmeticTest.decimalDivideCheck | ok |
| starrocks_test | SparkAnsiArithmeticTest.decimalDivideUsesTheSparkResultScale | ok |
| starrocks_test | SparkAnsiArithmeticTest.decimalRemainder | ok |
| starrocks_test | SparkAnsiArithmeticTest.doubleDivideByZero | ok |
| starrocks_test | SparkAnsiArithmeticTest.floatingRemainder | ok |
| starrocks_test | SparkAnsiArithmeticTest.intDivide | ok |
| starrocks_test | SparkAnsiArithmeticTest.intDivideBatchWithConstantDivisor | ok |
| starrocks_test | SparkAnsiArithmeticTest.integralRemainder | ok |
| starrocks_test | SparkAnsiArithmeticTest.integralRemainderBatchPaths | ok |
| starrocks_test | SparkAnsiArithmeticTest.multiplyLegacyAndAnsi | ok |
| starrocks_test | SparkAnsiArithmeticTest.negateAndAbs | ok |
| starrocks_test | SparkAnsiArithmeticTest.pmod | ok |
| starrocks_test | SparkAnsiArithmeticTest.pmodDecimalMultiRow | ok |
| starrocks_test | SparkAnsiArithmeticTest.subtractLegacyAndAnsi | ok |
| starrocks_test | SparkAnsiCastIntegralTest.fromBigint | ok |
| starrocks_test | SparkAnsiCastIntegralTest.fromDecimal | ok |
| starrocks_test | SparkAnsiCastIntegralTest.fromDouble | ok |
| starrocks_test | SparkAnsiCastIntegralTest.fromDoubleAnsiChecksTheTruncatedValue | ok |
| starrocks_test | SparkAnsiCastIntegralTest.fromFloat | ok |
| starrocks_test | SparkAnsiDateTest.makeDate | ok |
| starrocks_test | SparkAnsiDateTest.makeDateAcceptsTheYearZeroAndKeepsTheContextCleanOutsideAnsi | ok |
| starrocks_test | SparkAnsiDateTest.toDateAndToTimestamp | ok |
| starrocks_test | SparkAnsiMathTest.castDecimal | ok |
| starrocks_test | SparkAnsiMathTest.castDecimalReturnFamily | ok |
| starrocks_test | SparkAnsiMathTest.conv | ok |
| starrocks_test | SparkAnsiMathTest.convRejectsARadixOfOne | ok |
| starrocks_test | SparkAnsiMathTest.round | ok |
| starrocks_test | SparkAnsiPerfPathTest.castBigintToDecimalBatchMatchesTheRowWisePath | ok |
| starrocks_test | SparkAnsiPerfPathTest.checkedIntegralKernelIgnoresTheOverflowBehindANull | ok |
| starrocks_test | SparkAnsiPerfPathTest.checkedIntegralKernelMatchesTheExactResult | ok |
| starrocks_test | SparkAnsiPerfPathTest.checkedIntegralKernelSubtractOnColumnsMatchesTheExactResult | ok |
| starrocks_test | SparkAnsiPerfPathTest.decimalAddSubtractMultiplyBatchMatchesTheRowWisePath | ok |
| starrocks_test | SparkAnsiPerfPathTest.decimalDivideFusedDivmodMatchesTheExactQuotient | ok |
| starrocks_test | SparkAnsiPerfPathTest.integerSumGroupedBatchReadsTheModeOnce | ok |
| starrocks_test | SparkAnsiPerfPathTest.integerSumInt64LanesKeepTheExactSum | ok |
| starrocks_test | SparkAnsiPerfPathTest.integerSumNarrowCrossesTheLongRangeAfter2To32Rows | ok |
| starrocks_test | SparkAnsiPerfPathTest.integerSumNarrowGroupedBatchKeepsEveryGroupExact | ok |
| starrocks_test | SparkAnsiPerfPathTest.integerSumNarrowMergeOfTwoPartialsIsExact | ok |
| starrocks_test | SparkAnsiPerfPathTest.integerSumNarrowSerializeRoundTrip | ok |
| starrocks_test | SparkAnsiPerfPathTest.integerSumNarrowStateIsCompact | ok |
| starrocks_test | SparkAnsiPerfPathTest.integerSumNarrowStateMatchesAnInt128Reference | ok |
| starrocks_test | SparkAnsiPerfPathTest.integerSumNarrowWindowRetractKeepsTheExactSum | ok |
| starrocks_test | SparkAnsiStringCastTest.stringToBoolean | ok |
| starrocks_test | SparkAnsiStringCastTest.stringToDate | ok |
| starrocks_test | SparkAnsiStringCastTest.stringToDateFollowsSparkStringToDate | ok |
| starrocks_test | SparkAnsiStringCastTest.stringToDecimal | ok |
| starrocks_test | SparkAnsiStringCastTest.stringToDecimalReturnFamily | ok |
| starrocks_test | SparkAnsiStringCastTest.stringToDecimalWithAnUnresolvedReturnTypeRaises | ok |
| starrocks_test | SparkAnsiStringCastTest.stringToDouble | ok |
| starrocks_test | SparkAnsiStringCastTest.stringToDoubleFollowsTheJavaGrammar | ok |
| starrocks_test | SparkAnsiStringCastTest.stringToFloat | ok |
| starrocks_test | SparkAnsiStringCastTest.stringToFloatRoundsTheTextOnce | ok |
| starrocks_test | SparkAnsiStringCastTest.stringToTimestamp | ok |
| starrocks_test | SparkAnsiStringCastTest.stringToTimestampFollowsSparkStringToTimestamp | ok |
| starrocks_test | SparkAnsiStringTest.parseUrl | ok |
| starrocks_test | SparkAnsiStringTest.parseUrlFollowsJavaNetUri | ok |
| starrocks_test | SparkArrayAccessTest.elementAtUsesOneBasedIndexAndRaises | ok |
| starrocks_test | SparkArrayAccessTest.eltRaisesOnNonPositiveAndBeyondTheLength | ok |
| starrocks_test | SparkArrayAccessTest.nullRowsAndNullElementsStayNull | ok |
| starrocks_test | SparkArrayAccessTest.sparkCollectSetWindowWritesItsDataColumnIntoTheNonNullResult | ok |
| starrocks_test | SparkArrayAccessTest.subscriptRaisesOnOutOfBounds | ok |
| starrocks_test | SparkArrayAccessTest.tryElementAtIndexZeroStillRaises | ok |
| starrocks_test | SparkArrayAccessTest.tryEltReturnsNullOnOutOfBounds | ok |
| starrocks_test | SparkArrayAccessTest.trySubscriptReturnsNullOnOutOfBounds | ok |
| starrocks_test | SparkAvgAggregateTest.accumulatorPrecisionOverflowIsNull | ok |
| starrocks_test | SparkAvgAggregateTest.decimal10Scale2 | ok |
| starrocks_test | SparkAvgAggregateTest.decimal128PrecisionCap | ok |
| starrocks_test | SparkAvgAggregateTest.decimal20Scale8 | ok |
| starrocks_test | SparkAvgAggregateTest.decimal32Input | ok |
| starrocks_test | SparkAvgAggregateTest.differsFromDecimalAvgSingleRounding | ok |
| starrocks_test | SparkAvgAggregateTest.emptyGroupIsNull | ok |
| starrocks_test | SparkAvgAggregateTest.emptyState | ok |
| starrocks_test | SparkAvgAggregateTest.int128OverflowAccumulationIsNull | ok |
| starrocks_test | SparkAvgAggregateTest.largeAverageStaysNonNull | ok |
| starrocks_test | SparkAvgAggregateTest.largeSumSmallAverageStaysNonNull | ok |
| starrocks_test | SparkAvgAggregateTest.mergeEmptyPartialIsNull | ok |
| starrocks_test | SparkAvgAggregateTest.mergeOverflowingPartialsIsNull | ok |
| starrocks_test | SparkAvgAggregateTest.resultScaleOverflowIsNull | ok |
| starrocks_test | SparkAvgAggregateTest.serializeAndMerge | ok |
| starrocks_test | SparkAvgAggregateTest.serializeMergePreservesOverflowFlag | ok |
| starrocks_test | SparkCeilFloorTest.ceilBasic | ok |
| starrocks_test | SparkCeilFloorTest.constInputStaysConst | ok |
| starrocks_test | SparkCeilFloorTest.exactIntegerScaleZero | ok |
| starrocks_test | SparkCeilFloorTest.floorBasic | ok |
| starrocks_test | SparkCeilFloorTest.largeValuesDoNotGoThroughDouble | ok |
| starrocks_test | SparkCeilFloorTest.nullRowsStayNull | ok |
| starrocks_test | SparkCeilFloorTest.smallMagnitudes | ok |
| starrocks_test | SparkCeilFloorTest.widenedDecimalWidths | ok |
| starrocks_test | SparkComplexToStringTest.arrays | ok |
| starrocks_test | SparkComplexToStringTest.constantsAndTheVersionMode | ok |
| starrocks_test | SparkComplexToStringTest.decimals | ok |
| starrocks_test | SparkComplexToStringTest.doublesAndFloats | ok |
| starrocks_test | SparkComplexToStringTest.maps | ok |
| starrocks_test | SparkComplexToStringTest.nestedValues | ok |
| starrocks_test | SparkComplexToStringTest.otherElementTypes | ok |
| starrocks_test | SparkComplexToStringTest.structs | ok |
| starrocks_test | SparkConditionalGateTest.gateStartsUnknownAndKeepsTheDecidedValue | ok |
| starrocks_test | SparkConditionalGateTest.preparedNativeNodeDoesNotQueryItsChildrenPerChunk | ok |
| starrocks_test | SparkConditionalGateTest.preparedNodeOpensOnTheFormerGateChildrenOnly | ok |
| starrocks_test | SparkConditionalGateTest.preparedRaisingNodeKeepsTheEagerFirstPath | ok |
| starrocks_test | SparkConditionalGateTest.unpreparedNativeNodeDecidesItsGateOnTheFirstChunk | ok |
| starrocks_test | SparkDateFunctionsNoStateTest.timestampToIntegralFallsBackToUtc | ok |
| starrocks_test | SparkDateFunctionsTest.constantInputFoldsToConstant | ok |
| starrocks_test | SparkDateFunctionsTest.constantZoneFreePatternFormatsColumnRows | ok |
| starrocks_test | SparkDateFunctionsTest.derivedCalendarFieldsAtBoundaries | ok |
| starrocks_test | SparkDateFunctionsTest.explicitDayOfMonthWinsOverWeekAndDayOfYearFields | ok |
| starrocks_test | SparkDateFunctionsTest.formatGoldenTable | ok |
| starrocks_test | SparkDateFunctionsTest.formatLettersAndLiterals | ok |
| starrocks_test | SparkDateFunctionsTest.fromUnixtimeInvalidPatternFails | ok |
| starrocks_test | SparkDateFunctionsTest.fromUnixtimeNegative | ok |
| starrocks_test | SparkDateFunctionsTest.invalidConstantPatternFailsEvenWhenAllRowsNull | ok |
| starrocks_test | SparkDateFunctionsTest.invalidPatternReportsSparkError | ok |
| starrocks_test | SparkDateFunctionsTest.legacyParsingRejectsConflictingHourFields | ok |
| starrocks_test | SparkDateFunctionsTest.legacyParsingRejectsGapsAndUsesTheStandardOffsetOnOverlap | ok |
| starrocks_test | SparkDateFunctionsTest.monthsBetweenFractionOfA31DayMonth | ok |
| starrocks_test | SparkDateFunctionsTest.monthsBetweenNullAndInvalidArguments | ok |
| starrocks_test | SparkDateFunctionsTest.monthsBetweenRequiresTwoOrThreeArguments | ok |
| starrocks_test | SparkDateFunctionsTest.monthsBetweenSameDayAndLastDayRules | ok |
| starrocks_test | SparkDateFunctionsTest.monthsBetweenSparkReferenceValues | ok |
| starrocks_test | SparkDateFunctionsTest.nullArgumentsYieldNull | ok |
| starrocks_test | SparkDateFunctionsTest.parsingRejectsIncompleteInputAndKeepsNegativeEpoch | ok |
| starrocks_test | SparkDateFunctionsTest.timestampToIntegralDaylightSavingFollowsJava | ok |
| starrocks_test | SparkDateFunctionsTest.timestampToIntegralFloorsTheFraction | ok |
| starrocks_test | SparkDateFunctionsTest.timestampToIntegralIsNullWhenOutOfRangeInSpark42 | ok |
| starrocks_test | SparkDateFunctionsTest.timestampToIntegralKeepsLowBitsInSpark35 | ok |
| starrocks_test | SparkDateFunctionsTest.timestampToIntegralNullsAndConstants | ok |
| starrocks_test | SparkDateFunctionsTest.timestampToMicros | ok |
| starrocks_test | SparkDateFunctionsTest.toDateLegacyParsing | ok |
| starrocks_test | SparkDateFunctionsTest.toTimestampLegacyParsing | ok |
| starrocks_test | SparkDateFunctionsTest.unixTimestampDaylightSavingFollowsJava | ok |
| starrocks_test | SparkDateFunctionsTest.unixTimestampOfDatetimeBefore1970 | ok |
| starrocks_test | SparkDateFunctionsTest.unixTimestampOneStringArgument | ok |
| starrocks_test | SparkDateFunctionsTest.unixTimestampUsesSessionTimezone | ok |
| starrocks_test | SparkDateFunctionsTest.variablePatternColumnCompilesPerRow | ok |
| starrocks_test | SparkDateFunctionsTest.yearRunDigitsFollowSpark | ok |
| starrocks_test | SparkDateTimeFormatterTest.exceptionPolicyRaisesWhenOnlyTheLegacyParserAccepts | ok |
| starrocks_test | SparkDateTimeFormatterTest.formatsLikeDateTimeFormatter | ok |
| starrocks_test | SparkDateTimeFormatterTest.fromUnixtimeFormatsTheInstant | ok |
| starrocks_test | SparkDateTimeFormatterTest.invalidConstantPatternFailsBeforeAnyRow | ok |
| starrocks_test | SparkDateTimeFormatterTest.parsesStrictlyAndWholly | ok |
| starrocks_test | SparkDateTimeFormatterTest.parsesTheFractionOptionalSectionsAndZoneNames | ok |
| starrocks_test | SparkDateTimeFormatterTest.patternErrorsFollowSpark | ok |
| starrocks_test | SparkDateTimeFormatterTest.placesTheWallClockWithZonedDateTimeOf | ok |
| starrocks_test | SparkDecimalToIntegralTest.truncatesAndWrapsLikeSpark | ok |
| starrocks_test | SparkDoubleToFloatTest.javaNarrowing | ok |
| starrocks_test | SparkEncodeTest.columnRowsAndPerRowCharsets | ok |
| starrocks_test | SparkEncodeTest.constantsAndVersionMode | ok |
| starrocks_test | SparkEncodeTest.emptyChunkWithAConstantBadCharset | ok |
| starrocks_test | SparkEncodeTest.javaAliases | ok |
| starrocks_test | SparkEncodeTest.nullAndEmpty | ok |
| starrocks_test | SparkEncodeTest.otherCharsetsAreRefused | ok |
| starrocks_test | SparkEncodeTest.singleByteCharsets | ok |
| starrocks_test | SparkEncodeTest.supplementaryCharacters | ok |
| starrocks_test | SparkEncodeTest.unicodeCharsets | ok |
| starrocks_test | SparkEncodeTest.utf8 | ok |
| starrocks_test | SparkFloatKeyTest.zeroNanAndNull | ok |
| starrocks_test | SparkFloatingGreatestLeastTest.nanZeroAndNull | ok |
| starrocks_test | SparkFormatNumberTest.basic | ok |
| starrocks_test | SparkFormatNumberTest.columnRows | ok |
| starrocks_test | SparkFormatNumberTest.emptyChunkWithAConstantBadPattern | ok |
| starrocks_test | SparkFormatNumberTest.floatArguments | ok |
| starrocks_test | SparkFormatNumberTest.fractionDigitLimits | ok |
| starrocks_test | SparkFormatNumberTest.halfEvenOfADecimal | ok |
| starrocks_test | SparkFormatNumberTest.halfEvenOfADouble | ok |
| starrocks_test | SparkFormatNumberTest.invalidPatternsRaise | ok |
| starrocks_test | SparkFormatNumberTest.largeAndSpecialValues | ok |
| starrocks_test | SparkFormatNumberTest.negativeDecimalsAndNullsAreNull | ok |
| starrocks_test | SparkFormatNumberTest.patternAffixes | ok |
| starrocks_test | SparkFormatNumberTest.patterns | ok |
| starrocks_test | SparkFormatNumberTest.perRowDecimalsAndConstants | ok |
| starrocks_test | SparkFormatNumberTest.smallIntegers | ok |
| starrocks_test | SparkFormatNumberTest.widenedFloats | ok |
| starrocks_test | SparkJsonFunctionsTest.arrayWritesNullElements | ok |
| starrocks_test | SparkJsonFunctionsTest.booleanAndBinary | ok |
| starrocks_test | SparkJsonFunctionsTest.columnRows | ok |
| starrocks_test | SparkJsonFunctionsTest.constantInput | ok |
| starrocks_test | SparkJsonFunctionsTest.datesAndTimestamps | ok |
| starrocks_test | SparkJsonFunctionsTest.decimalsAreBigDecimalText | ok |
| starrocks_test | SparkJsonFunctionsTest.doubleDigitsFollowTheVersionMode | ok |
| starrocks_test | SparkJsonFunctionsTest.doublesAndFloats | ok |
| starrocks_test | SparkJsonFunctionsTest.mapKeysAreInternalValues | ok |
| starrocks_test | SparkJsonFunctionsTest.mapWritesNullValues | ok |
| starrocks_test | SparkJsonFunctionsTest.nestedValues | ok |
| starrocks_test | SparkJsonFunctionsTest.numbersAreJavaText | ok |
| starrocks_test | SparkJsonFunctionsTest.stringsAreEscapedLikeJackson | ok |
| starrocks_test | SparkJsonFunctionsTest.structLeavesNullFieldsOut | ok |
| starrocks_test | SparkJsonFunctionsTest.versionModeMustBeAKnownConstant | ok |
| starrocks_test | SparkLazyNullBranchDeathTest.ifNullWithAConstantNullRightSideKeepsTheResultType | ok |
| starrocks_test | SparkLazyNullBranchDeathTest.ifWithANullLiteralBranchKeepsTheResultType | ok |
| starrocks_test | SparkLazyNullBranchDeathTest.searchedCaseWithANullLiteralArmKeepsTheResultType | ok |
| starrocks_test | SparkLazyNullBranchDeathTest.simpleCaseWithANullLiteralThenKeepsTheResultType | ok |
| starrocks_test | SparkMapFunctionsTest.basic | ok |
| starrocks_test | SparkMapFunctionsTest.complexValuesAndConstants | ok |
| starrocks_test | SparkMapFunctionsTest.duplicateKeyRaises | ok |
| starrocks_test | SparkMapFunctionsTest.largeArrayUsesTheHashPath | ok |
| starrocks_test | SparkMapFunctionsTest.mapFromArraysArgumentsAreChecked | ok |
| starrocks_test | SparkMapFunctionsTest.mapFromArraysBuildsTheMap | ok |
| starrocks_test | SparkMapFunctionsTest.mapFromArraysChecksTheKeys | ok |
| starrocks_test | SparkMapFunctionsTest.mapFromArraysNegativeZeroKeysByVersion | ok |
| starrocks_test | SparkMapFunctionsTest.negativeZeroDoubleKeysByVersion | ok |
| starrocks_test | SparkMapFunctionsTest.negativeZeroFloatKeysByVersion | ok |
| starrocks_test | SparkMapFunctionsTest.negativeZeroKeysOfAColumn | ok |
| starrocks_test | SparkMapFunctionsTest.nullEntriesAndEmptyArrays | ok |
| starrocks_test | SparkMapFunctionsTest.nullKeyRaises | ok |
| starrocks_test | SparkMapFunctionsTest.pairwiseAndHashedRowsInOneColumn | ok |
| starrocks_test | SparkMapFunctionsTest.versionModeIsChecked | ok |
| starrocks_test | SparkMathShiftTest.bigintShiftsFollowJava | ok |
| starrocks_test | SparkMathShiftTest.intShiftsFollowJava | ok |
| starrocks_test | SparkMathShiftTest.nullsAndConstants | ok |
| starrocks_test | SparkMaxMinTest.nanIsTheGreatest | ok |
| starrocks_test | SparkMaxMinTest.windowFrameWithNan | ok |
| starrocks_test | SparkNumberFormatTest.doesNotRoundAndReplacesBothSidesOnOverflow | ok |
| starrocks_test | SparkNumberFormatTest.formatLettersAreCaseInsensitive | ok |
| starrocks_test | SparkNumberFormatTest.goldenCases | ok |
| starrocks_test | SparkNumberFormatTest.groupingSeparators | ok |
| starrocks_test | SparkNumberFormatTest.invalidConstantFormatFailsEvenWhenValueIsNull | ok |
| starrocks_test | SparkNumberFormatTest.invalidFormatMessages | ok |
| starrocks_test | SparkNumberFormatTest.keepsAllEighteenFractionDigits | ok |
| starrocks_test | SparkNumberFormatTest.nonConstantFormatColumnCompilesPerRow | ok |
| starrocks_test | SparkNumberFormatTest.nullArgumentsProduceNull | ok |
| starrocks_test | SparkNumberFormatTest.perRowInvalidFormatReportsError | ok |
| starrocks_test | SparkNumberFormatTest.rejectsNonDecimal128Argument | ok |
| starrocks_test | SparkNumberFormatTest.resultConstnessFollowsInputs | ok |
| starrocks_test | SparkNumberFormatTest.signCurrencyAndBrackets | ok |
| starrocks_test | SparkNumberFormatTest.usesArgumentTypeScale | ok |
| starrocks_test | SparkNumberFormatTest.zeroAndPadding | ok |
| starrocks_test | SparkPercentileApproxTest.accuracyOne | ok |
| starrocks_test | SparkPercentileApproxTest.arrayPercentages | ok |
| starrocks_test | SparkPercentileApproxTest.bigintPrecisionLoss | ok |
| starrocks_test | SparkPercentileApproxTest.convertToSerializeFormat | ok |
| starrocks_test | SparkPercentileApproxTest.dateInput | ok |
| starrocks_test | SparkPercentileApproxTest.decimalArrayOverflowIsNullElement | ok |
| starrocks_test | SparkPercentileApproxTest.decimalConversionFollowsDigitMode | ok |
| starrocks_test | SparkPercentileApproxTest.decimalConversionMatchesSpark | ok |
| starrocks_test | SparkPercentileApproxTest.decimalInput | ok |
| starrocks_test | SparkPercentileApproxTest.decimalOverflowIsNull | ok |
| starrocks_test | SparkPercentileApproxTest.decimalPercentileMatchesSpark | ok |
| starrocks_test | SparkPercentileApproxTest.decimalToDoubleIsCorrectlyRounded | ok |
| starrocks_test | SparkPercentileApproxTest.decimalValueAtTheBoundaryFits | ok |
| starrocks_test | SparkPercentileApproxTest.digestBoundaries | ok |
| starrocks_test | SparkPercentileApproxTest.emptyGroup | ok |
| starrocks_test | SparkPercentileApproxTest.emptyPercentageArray | ok |
| starrocks_test | SparkPercentileApproxTest.intDefaultAccuracy | ok |
| starrocks_test | SparkPercentileApproxTest.intScalar | ok |
| starrocks_test | SparkPercentileApproxTest.integralResultIsTruncated | ok |
| starrocks_test | SparkPercentileApproxTest.javaDoubleOrdering | ok |
| starrocks_test | SparkPercentileApproxTest.mergeEmptyOtherKeepsSelfSettings | ok |
| starrocks_test | SparkPercentileApproxTest.mergeEmptySelfAdoptsOtherSettings | ok |
| starrocks_test | SparkPercentileApproxTest.mergePartialStates | ok |
| starrocks_test | SparkPercentileApproxTest.reportsMemoryUsage | ok |
| starrocks_test | SparkPercentileApproxTest.streamingRowsMergeLikeUpdates | ok |
| starrocks_test | SparkPmodTest.constantArgumentsFoldToConstant | ok |
| starrocks_test | SparkPmodTest.decimalScalesAndOverflow | ok |
| starrocks_test | SparkPmodTest.floatingPointKeepsIeeeResults | ok |
| starrocks_test | SparkPmodTest.integralTypesFollowJavaArithmetic | ok |
| starrocks_test | SparkPmodTest.matchesSpark | ok |
| starrocks_test | SparkRoundingTest.decimalDigitsRounding | ok |
| starrocks_test | SparkRoundingTest.decimalRoundAtPrecision38 | ok |
| starrocks_test | SparkRoundingTest.decimalRoundBuildsThePinnedFamily | ok |
| starrocks_test | SparkRoundingTest.decimalRoundModesToAPositiveScale | ok |
| starrocks_test | SparkRoundingTest.decimalRoundOverflowRaisesTheSparkError | ok |
| starrocks_test | SparkRoundingTest.decimalRoundToANegativeScale | ok |
| starrocks_test | SparkRoundingTest.decimalRoundToAScaleAboveTheValueScale | ok |
| starrocks_test | SparkRoundingTest.doubleRoundOfTheDecimalForm | ok |
| starrocks_test | SparkRoundingTest.doubleRoundOfTheMeasuredEdgeValues | ok |
| starrocks_test | SparkRoundingTest.floatRoundOfTheWidenedDecimalForm | ok |
| starrocks_test | SparkRoundingTest.integralRoundHalfEven | ok |
| starrocks_test | SparkRoundingTest.integralRoundOverflow | ok |
| starrocks_test | SparkScanPushdownTest.childBuilderWithAKeptOutChildIsNotFullyNormalized | ok |
| starrocks_test | SparkScanPushdownTest.controlTheLegacyChildBuilderIsFullyNormalized | ok |
| starrocks_test | SparkScanPushdownTest.controlTheLegacyMergedAndIsStillPushedDown | ok |
| starrocks_test | SparkScanPushdownTest.controlTheLegacyNestedMergedAndIsStillPushedDown | ok |
| starrocks_test | SparkScanPushdownTest.controlTheLegacyOrIsStillPushedDown | ok |
| starrocks_test | SparkScanPushdownTest.controlTheLegacySingleItemIsAColumnExprPredicate | ok |
| starrocks_test | SparkScanPushdownTest.guardIsPushedDownAndTheMergedRaisingAndIsKeptOut | ok |
| starrocks_test | SparkScanPushdownTest.keepOutMarksOnlyRaisingConjunctsAndRestoresThem | ok |
| starrocks_test | SparkScanPushdownTest.keptOutWithoutColumnExprPredicatesToo | ok |
| starrocks_test | SparkScanPushdownTest.mergedRaisingAndIsInTheNotPushDownConjuncts | ok |
| starrocks_test | SparkScanPushdownTest.nestedMergedRaisingAndIsKeptOut | ok |
| starrocks_test | SparkScanPushdownTest.raisingOrIsKeptOut | ok |
| starrocks_test | SparkScanPushdownTest.singleRaisingItemIsNotAColumnExprPredicate | ok |
| starrocks_test | SparkSelectiveEvalTest.andConstantFalseSkipsRight | ok |
| starrocks_test | SparkSelectiveEvalTest.andConstantTrueEvaluatesEveryRow | ok |
| starrocks_test | SparkSelectiveEvalTest.andEvaluatesRightWhenLeftIsNull | ok |
| starrocks_test | SparkSelectiveEvalTest.andKeepsNullWhenLeftIsNull | ok |
| starrocks_test | SparkSelectiveEvalTest.andOverALazilyReadColumnEvaluatesTheSelectedRows | ok |
| starrocks_test | SparkSelectiveEvalTest.andOverALazilyReadColumnRaisesForASelectedRow | ok |
| starrocks_test | SparkSelectiveEvalTest.andRaisesWhenLeftSelectsTheInvalidRow | ok |
| starrocks_test | SparkSelectiveEvalTest.andSkipsRightWhereLeftIsFalse | ok |
| starrocks_test | SparkSelectiveEvalTest.andWithoutRaisingBranch | ok |
| starrocks_test | SparkSelectiveEvalTest.arrayElementMayRaiseOnlyForTheRaisingSparkKinds | ok |
| starrocks_test | SparkSelectiveEvalTest.assertTrueIsNotARaisingFunctionForTheDefaultDialect | ok |
| starrocks_test | SparkSelectiveEvalTest.coalesceAllNullEvaluatesEveryArgument | ok |
| starrocks_test | SparkSelectiveEvalTest.coalesceConstantFirstArgumentSkipsLaterArguments | ok |
| starrocks_test | SparkSelectiveEvalTest.coalesceEvaluatesArgumentOnlyOnRemainingRows | ok |
| starrocks_test | SparkSelectiveEvalTest.coalesceRaisesWhenFirstArgumentIsSelected | ok |
| starrocks_test | SparkSelectiveEvalTest.coalesceSkipsLaterArguments | ok |
| starrocks_test | SparkSelectiveEvalTest.conditionalAttemptsTheEagerPathBeforeTheSelectedRows | ok |
| starrocks_test | SparkSelectiveEvalTest.conditionalReportsTheErrorOfASelectedRowAfterTheFallback | ok |
| starrocks_test | SparkSelectiveEvalTest.errorFreeChunkNeverRunsTheLazyPath | ok |
| starrocks_test | SparkSelectiveEvalTest.evaluateOnRowsFullSelectionUsesTheOriginalChunkAndItsProvider | ok |
| starrocks_test | SparkSelectiveEvalTest.evaluateOnRowsGathersACarriedAndALazilyReadSlot | ok |
| starrocks_test | SparkSelectiveEvalTest.evaluateOnRowsKeepsAConstantSlotOfTheChunkUntouched | ok |
| starrocks_test | SparkSelectiveEvalTest.evaluateOnRowsReturnsTheErrorOfTheProvider | ok |
| starrocks_test | SparkSelectiveEvalTest.evaluateOnRowsWithEmptySelectionNeverEvaluatesTheBranch | ok |
| starrocks_test | SparkSelectiveEvalTest.evaluateOnRowsWithoutAProviderKeepsTheFormerContract | ok |
| starrocks_test | SparkSelectiveEvalTest.functionContextErrorSuppressionRecordsAndReplays | ok |
| starrocks_test | SparkSelectiveEvalTest.genuineErrorIsNotRetriedOnTheSelectedRows | ok |
| starrocks_test | SparkSelectiveEvalTest.ifConstantFalseSkipsThen | ok |
| starrocks_test | SparkSelectiveEvalTest.ifConstantTrueEvaluatesThenOnly | ok |
| starrocks_test | SparkSelectiveEvalTest.ifNullConditionGoesToElse | ok |
| starrocks_test | SparkSelectiveEvalTest.ifNullConditionSelectsRaisingElse | ok |
| starrocks_test | SparkSelectiveEvalTest.ifNullConstantLeftSkipsRight | ok |
| starrocks_test | SparkSelectiveEvalTest.ifNullConstantNullEvaluatesRightOnEveryRow | ok |
| starrocks_test | SparkSelectiveEvalTest.ifNullEvaluatesRightOnEveryNullRow | ok |
| starrocks_test | SparkSelectiveEvalTest.ifNullRaisesWhenLeftIsNull | ok |
| starrocks_test | SparkSelectiveEvalTest.ifNullSkipsRightWhenLeftIsNeverNull | ok |
| starrocks_test | SparkSelectiveEvalTest.ifNullSkipsRightWhereLeftIsNotNull | ok |
| starrocks_test | SparkSelectiveEvalTest.ifRaisesWhenThenIsSelectedOnTheInvalidRow | ok |
| starrocks_test | SparkSelectiveEvalTest.ifResultNullabilityFollowsTheBranches | ok |
| starrocks_test | SparkSelectiveEvalTest.ifSkipsElseOnTrueCondition | ok |
| starrocks_test | SparkSelectiveEvalTest.ifSkipsThenOnFalseCondition | ok |
| starrocks_test | SparkSelectiveEvalTest.ifSlotFreeRaisingThenIsNotEvaluatedWhenNoRowSelectsIt | ok |
| starrocks_test | SparkSelectiveEvalTest.latchOnlyErrorDuringTheEagerAttemptFallsBack | ok |
| starrocks_test | SparkSelectiveEvalTest.mayRaiseErrorFollowsTheLiteralEvalMode | ok |
| starrocks_test | SparkSelectiveEvalTest.mayRaiseErrorOfDecimalRoundFollowsTheResultPrecision | ok |
| starrocks_test | SparkSelectiveEvalTest.mayRaiseErrorOfSplitPartFollowsThePartNumber | ok |
| starrocks_test | SparkSelectiveEvalTest.nestedConditionalsRetryOnlyAtTheOutermostOperator | ok |
| starrocks_test | SparkSelectiveEvalTest.nondeterministicFunctionListMatchesTheFrontend | ok |
| starrocks_test | SparkSelectiveEvalTest.nondeterministicRaisingBranchIsNeverAttemptedEagerly | ok |
| starrocks_test | SparkSelectiveEvalTest.orConstantFalseEvaluatesEveryRow | ok |
| starrocks_test | SparkSelectiveEvalTest.orConstantTrueSkipsRight | ok |
| starrocks_test | SparkSelectiveEvalTest.orEvaluatesRightWhenLeftIsNull | ok |
| starrocks_test | SparkSelectiveEvalTest.orKeepsNullWhenLeftIsNullAndRightIsFalse | ok |
| starrocks_test | SparkSelectiveEvalTest.orRaisesWhenLeftSelectsTheInvalidRow | ok |
| starrocks_test | SparkSelectiveEvalTest.orSkipsRightWhereLeftIsTrue | ok |
| starrocks_test | SparkSelectiveEvalTest.orSkipsSlotFreeRaisingRightWhereLeftIsTrue | ok |
| starrocks_test | SparkSelectiveEvalTest.raisingFunctionListsAreConsistent | ok |
| starrocks_test | SparkSelectiveEvalTest.rowErrorClassifierAcceptsOnlyClassifiedSparkErrors | ok |
| starrocks_test | SparkSelectiveEvalTest.runtimeExceptionFallsBackToTheSelectedRows | ok |
| starrocks_test | SparkSelectiveEvalTest.scatterIntoMaterializesAConstantCompactColumn | ok |
| starrocks_test | SparkSelectiveEvalTest.searchedCaseConstantTrueWhenSkipsLaterBranches | ok |
| starrocks_test | SparkSelectiveEvalTest.searchedCaseNoWhenSelectedUsesElse | ok |
| starrocks_test | SparkSelectiveEvalTest.searchedCaseNullWhenFallsThrough | ok |
| starrocks_test | SparkSelectiveEvalTest.searchedCaseRaisesWhenRaisingWhenIsSelected | ok |
| starrocks_test | SparkSelectiveEvalTest.searchedCaseRaisesWhenThenIsSelected | ok |
| starrocks_test | SparkSelectiveEvalTest.searchedCaseResultNullability | ok |
| starrocks_test | SparkSelectiveEvalTest.searchedCaseSkipsLaterWhenOnClaimedRows | ok |
| starrocks_test | SparkSelectiveEvalTest.searchedCaseSkipsRaisingWhenOnClaimedRows | ok |
| starrocks_test | SparkSelectiveEvalTest.searchedCaseSlotFreeRaisingThenIsNotEvaluatedOnUnselectedRows | ok |
| starrocks_test | SparkSelectiveEvalTest.searchedCaseSlotFreeRaisingThenRaisesWhenSelected | ok |
| starrocks_test | SparkSelectiveEvalTest.searchedCaseWithoutElseRaisesOnAnAcceptedInvalidRow | ok |
| starrocks_test | SparkSelectiveEvalTest.searchedCaseWithoutElseSkipsTheRaisingValueOnRejectedRows | ok |
| starrocks_test | SparkSelectiveEvalTest.simpleCaseConstantOperandClaimsEveryRow | ok |
| starrocks_test | SparkSelectiveEvalTest.simpleCaseNoMatchUsesElse | ok |
| starrocks_test | SparkSelectiveEvalTest.simpleCaseNullOperandUsesElse | ok |
| starrocks_test | SparkSelectiveEvalTest.simpleCaseRaisesWhenElseIsSelected | ok |
| starrocks_test | SparkSelectiveEvalTest.simpleCaseResultNullability | ok |
| starrocks_test | SparkSelectiveEvalTest.simpleCaseSkipsElseOnClaimedRows | ok |
| starrocks_test | SparkSelectiveEvalTest.suppressionIsReleasedWhenTheEagerAttemptThrowsAnUnrelatedException | ok |
| starrocks_test | SparkSplitPartTest.constantArgumentsStayConstant | ok |
| starrocks_test | SparkSplitPartTest.constantPartZeroRaises | ok |
| starrocks_test | SparkSplitPartTest.delimiterColumnSwitchesPerRow | ok |
| starrocks_test | SparkSplitPartTest.emptyDelimiterDoesNotSplit | ok |
| starrocks_test | SparkSplitPartTest.negativePartUsesForwardSplit | ok |
| starrocks_test | SparkSplitPartTest.nullArgumentsReturnNull | ok |
| starrocks_test | SparkSplitPartTest.partZeroFromColumnRaises | ok |
| starrocks_test | SparkSplitPartTest.regularDelimiterMatchesStarRocks | ok |
| starrocks_test | SparkSplitTest.emptyRegexCutsCharactersNotBytes | ok |
| starrocks_test | SparkSplitTest.emptyRegexKeepsTheFirstLimitCharactersInSpark35 | ok |
| starrocks_test | SparkSplitTest.emptyRegexKeepsTheRestInTheLastTokenInSpark42 | ok |
| starrocks_test | SparkSplitTest.nonEmptyRegexUsesTheLimitAsTheNumberOfTokens | ok |
| starrocks_test | SparkSplitTest.nullsAndConstantInputs | ok |
| starrocks_test | SparkSplitTest.regexMustBeConstant | ok |
| starrocks_test | SparkStringFunctionsTest.ansiBigintAcceptsOnlyTheStrictForm | ok |
| starrocks_test | SparkStringFunctionsTest.ansiIntAcceptsOnlyTheStrictForm | ok |
| starrocks_test | SparkStringFunctionsTest.ansiTinyintAndSmallintCheckTheTargetRange | ok |
| starrocks_test | SparkStringFunctionsTest.boolToString | ok |
| starrocks_test | SparkStringFunctionsTest.constantInputStaysConstant | ok |
| starrocks_test | SparkStringFunctionsTest.digitModeMustBeAKnownConstant | ok |
| starrocks_test | SparkStringFunctionsTest.doubleToStringFollowsDigitMode | ok |
| starrocks_test | SparkStringFunctionsTest.floatToStringFollowsDigitMode | ok |
| starrocks_test | SparkStringFunctionsTest.lenientBigintMatchesSpark | ok |
| starrocks_test | SparkStringFunctionsTest.lenientIntMatchesSpark | ok |
| starrocks_test | SparkStringFunctionsTest.upperLowerMultiCharacterMappings | ok |
| starrocks_test | SparkStringFunctionsTest.upperLowerUnicodeRegardlessOfSession | ok |
| starrocks_test | SparkSumAggregateTest.accumulatorPrecisionOverflowIsNull | ok |
| starrocks_test | SparkSumAggregateTest.allNullGroupIsNull | ok |
| starrocks_test | SparkSumAggregateTest.decimal10Scale2 | ok |
| starrocks_test | SparkSumAggregateTest.emptyGroupIsNull | ok |
| starrocks_test | SparkSumAggregateTest.exactPowerOfTenIsNull | ok |
| starrocks_test | SparkSumAggregateTest.groupedBatchChunkSizesMatchRowWise | ok |
| starrocks_test | SparkSumAggregateTest.groupedBatchHandsTheAggregatorStatesToTheNestedBatch | ok |
| starrocks_test | SparkSumAggregateTest.int128OverflowIsNull | ok |
| starrocks_test | SparkSumAggregateTest.mergeEmptyPartialIsNull | ok |
| starrocks_test | SparkSumAggregateTest.mergeFittingPartials | ok |
| starrocks_test | SparkSumAggregateTest.mergeOverflowingPartialsIsNull | ok |
| starrocks_test | SparkSumAggregateTest.serializeMergePreservesOverflowFlag | ok |
| starrocks_test | SparkSumAggregateTest.singleLargeValueFits | ok |
| starrocks_test | SparkSumAggregateTest.thresholdBoundary | ok |
| starrocks_test | SpillTest.partitioned_map_roundtrip | ok |
| starrocks_test | StreamLoadPipeTest103.append_bytes2 | ok |
| starrocks_test | StreamLoadPipeTest142.cancel | ok |
| starrocks_test | StreamLoadPipeTest164.append_buffer | ok |
| starrocks_test | StreamLoadPipeTest203.append_and_read_buffer | ok |
| starrocks_test | StreamLoadPipeTest237.append_large_chunk | ok |
| starrocks_test | StreamLoadPipeTest285.compressed_reader | ok |
| starrocks_test | StreamLoadPipeTest316.append_after_finish | ok |
| starrocks_test | StreamLoadPipeTest345.non_blocking_read | ok |
| starrocks_test | StreamLoadPipeTest369.non_blocking_cancel_with_ok_status | ok |
| starrocks_test | StreamLoadPipeTest87.total_appended_bytes | ok |
| starrocks_test | StreamingAggSinkHandoffTest.distinct_sink_skips_hash_set_handed_to_source | ok |
| starrocks_test | StreamingAggSinkHandoffTest.streaming_sink_reads_hash_map_it_owns | ok |
| starrocks_test | StreamingAggSinkHandoffTest.streaming_sink_skips_hash_map_handed_to_source | ok |
| starrocks_test | TabletSinkSenderRangeTest.CompositeCharRangeRoutingWithPaddedRows | ok |
| starrocks_test | TimeFunctionsTest.addOutOfRangeReturnsNull | ok |
| starrocks_test | TimestampValueTest.add_out_of_range | ok |
| starrocks_test | TimestampValueTest.from_string_rejects_bad_char_after_date | ok |
| starrocks_test | TransactionStreamLoadActionTest.channel_load_leaves_csv_format_headers_to_fe_plan | ok |
| starrocks_test | TransactionStreamLoadActionTest.csv_format_headers_must_match_across_loads | ok |
| starrocks_test | TransactionStreamLoadActionTest.csv_format_headers_reach_fe_plan_request | ok |
| starrocks_test | TransactionStreamLoadActionTest.on_header_invalid_csv_format_headers_rejected | ok |
| starrocks_test | TransactionStreamLoadActionTest.txn_prepare_reports_bytes_of_all_loads | ok |
| starrocks_test | VariantRowValueTest.ToJsonFloatingPointUsesShortestRoundTrip | ok |
| starrocks_test | VariantRowValueTest.ToJsonMicrosecondTimestampsBeforeEpoch | ok |
| starrocks_test | VecFieldFunctionsTest109.fieldIntTest | ok |
| starrocks_test | VecFieldFunctionsTest156.fieldDecTest | ok |
| starrocks_test | VecFieldFunctionsTest210.fieldIntTest2 | ok |
| starrocks_test | VecFieldFunctionsTest259.fieldIntTest3 | ok |
| starrocks_test | VecFieldFunctionsTest292.fieldIntTest4 | ok |
| starrocks_test | VecFieldFunctionsTest69.fieldNullFirstArgumentMatchesNothing | ok |
| starrocks_test | VecFieldFunctionsTest89.fieldNullFirstArgumentMatchesNoConstant | ok |
| starrocks_test | VecMathFunctionsTest.SparkBinaryMathKeepsNanAndInfinity | ok |
| starrocks_test | VecMathFunctionsTest.SparkCompositeMathUsesTheSparkFormula | ok |
| starrocks_test | VecMathFunctionsTest.SparkLogAndCeilFloor | ok |
| starrocks_test | VecMathFunctionsTest.SparkUnaryMathKeepsNanAndInfinity | ok |
| starrocks_test | VecMathFunctionsTest.icebergYearMonthTransformBeforeEpoch | ok |
| starrocks_test | VectorizedArithmeticExprTest.intDivOfDecimalIsNotJitCompiled | ok |
| starrocks_test | VectorizedCaseExprTest.caseWithSizeOneConstWhen | ok |
| starrocks_test | VectorizedCompoundPredicateTest.orIgnoresValueUnderNull | ok |
| starrocks_test | VectorizedCompoundPredicateTest.orWithConstTrueIgnoresValueUnderNull | ok |
```
## 2026-12-18 12:38 读 N4:A-BE 通过;A-FE base 全量运行中
- 状态:进行中
- 进度百分比:74%,当前步骤:A-FE base 侧 `fe-run.sh base` 运行中(fe/base/run.log 3.5MB,已出 303 个类结果)
- 做了:读 N4:A-BE 的 71 条 branch only 已核对通过(70 条源码行号命名测试在分支以新行号 OK;1 条被 backport 983cad893ff 改为 `path_b_returns_char_samples_without_padding`,分支 OK;两侧都失败 3 条与 5b 相同);A-FE base 冒烟已 `SMOKE PASS`(4:07),base 全量运行中
- 下一步:等 `fe-run.sh base` 完成 → `fe-report.py` → `fe-recheck.sh branch/base` → `fe-report.py` 并贴 fe/report.md;之后门禁 D
- 需要决定:无
- 已读 notes 到:N4
## 2026-12-18 12:49 A-FE 两侧全量完成,fe-report 首轮(branch only 2,both sides 9),开始复核
- 状态:进行中
- 进度百分比:80%,当前步骤:A-FE `fe-recheck.sh branch` 与 `base` 并行复核 11 个类(后台)
- 做了:base `fe-run.sh base` 结束(rc=0,run.log:Tests run: 21565, Failures: 1, Errors: 1, Skipped: 88, BUILD SUCCESS);`fe-report.py` 首轮:branch error=1 failure=1 no-result=9 pass=23184 skipped=91(类 2059);base error=1 failure=1 no-result=9 pass=21517 skipped=88(类 1899);branch only 2、new not ok 0、both sides 9、to recheck 11;启动两侧 `fe-recheck.sh` 并行
- 下一步:复核完成后再次 `fe-report.py`,把 `fe/report.md` 全文贴进 progress;之后门禁 D(须等所有单测/B/C/A-sql 结束,当前 B/C/A-sql/BE/FE 均结束)
- 需要决定:无
- 已读 notes 到:N4
## 2026-12-18 13:08 A-FE 复核进行中(两侧各 4/11 类)
- 状态:进行中
- 进度百分比:84%,当前步骤:A-FE `fe-recheck.sh branch/base` 并行复核中(各 4/11 类,前 4 类均 rc=0)
- 做了:读 notes-b30 无新增(仍 N4;A-BE 已通过);复核进行中
- 下一步:复核 11/11 完成 → `fe-report.py` → 贴 fe/report.md → 门禁 D
- 需要决定:无
- 已读 notes 到:N4
## 2026-12-18 13:35 A-FE 完成(fe-report 最终);branch only 2 已逐条写理由
- 状态:进行中
- 进度百分比:88%,当前步骤:A-FE 报告完成,下一步门禁 D(先 run-all.sh ship 与 d-check.sh)
- 做了:fe-recheck 两侧完成(11 lines each), 最终:branch error=1 failure=1 no-result=9 pass=23184 skipped=91(2059 类);base error=1 failure=1 no-result=9 pass=21517 skipped=88(1899 类);branch only 2、new not ok 0、both sides 9、to recheck 11;逐条理由:
  1. com.starrocks.memory.ProcProfileCollectorTest.runAfterCatalogReady:branch 全量 failure、base 全量 pass、复核 ok/ok → 单独跑通过,全量里不稳定
  2. com.starrocks.connector.iceberg.IcebergPartitionUtilsTest.testNormalizeTimePartitionName:branch 全量 error、base 全量 pass;复核两侧均 not ok(not ok / not ok),报错 java.io.IOException: Couldn't create folders null at TableTestBase.newFolder(TableTestBase.java:343)/setupTable(:288),JUnit @TempDir 的 temp 为 null;base 单独复核同样失败,不是分支引入(setup/环境问题)
  - both sides 9 个类均为 no-result,复核单独跑两侧都 crash(相同);Trino 表两侧 not ok 均为 0(分支多两个新类 TrinoTemporalClauseBaselineTest、SqlParserInternalTest,base absent);new tests that are not ok 0
- 下一步:门禁 D tpcds  →  → (独占 hpdev,约 3 小时)
- 需要决定:无
- 已读 notes 到:N4

fe/report.md 全文:
```
# 第 30 批门禁 A:FE 单测报告

## counts

- branch: error=1, failure=1, no-result=9, pass=23184, skipped=91  (test classes in sources: 2059)
- base: error=1, failure=1, no-result=9, pass=21517, skipped=88  (test classes in sources: 1899)

## classpath of fe-core tests (N19: each side's own fe-parser)

- branch: /workspace/fe/fe-type/target/fe-type-4.1.jar, /workspace/fe/fe-parser/target/fe-parser-4.1.jar
- base: /up/fe/fe-type/target/fe-type-4.1.jar, /up/fe/fe-parser/target/fe-parser-4.1.jar

## branch only (2)

recheck = the class run alone (fe-recheck.sh), branch / base

| class | test | branch | base | recheck |
|---|---|---|---|---|
| com.starrocks.connector.iceberg.IcebergPartitionUtilsTest | testNormalizeTimePartitionName | error | pass | not ok / not ok |
| com.starrocks.memory.ProcProfileCollectorTest | runAfterCatalogReady | failure | pass | ok / ok |

## new tests that are not ok (0)

| class | test | branch | base | recheck |
|---|---|---|---|---|

## both sides (9)

| class | test | branch | base |
|---|---|---|---|
| com.starrocks.analysis.DropMaterializedViewStmtTest | * | no-result | no-result |
| com.starrocks.backup.BackupJobInfoTest | * | no-result | no-result |
| com.starrocks.backup.RestoreJobMaterializedViewTest | * | no-result | no-result |
| com.starrocks.connector.elasticsearch.EsTestCase | * | no-result | no-result |
| com.starrocks.connector.iceberg.TestTables | * | no-result | no-result |
| com.starrocks.planner.IcebergMetadataScanNodeTest | * | no-result | no-result |
| com.starrocks.pseudocluster.BalanceTest | * | no-result | no-result |
| com.starrocks.sql.plan.LiteralJoinTest | * | no-result | no-result |
| plugin.PluginTest | * | no-result | no-result |

## crashed or no result, compared alone (9)

| class | branch (full run) | base (full run) | recheck branch / base |
|---|---|---|---|
| com.starrocks.analysis.DropMaterializedViewStmtTest | not ok | not ok | crash / crash |
| com.starrocks.backup.BackupJobInfoTest | not ok | not ok | crash / crash |
| com.starrocks.backup.RestoreJobMaterializedViewTest | not ok | not ok | crash / crash |
| com.starrocks.connector.elasticsearch.EsTestCase | not ok | not ok | crash / crash |
| com.starrocks.connector.iceberg.TestTables | not ok | not ok | crash / crash |
| com.starrocks.planner.IcebergMetadataScanNodeTest | not ok | not ok | crash / crash |
| com.starrocks.pseudocluster.BalanceTest | not ok | not ok | crash / crash |
| com.starrocks.sql.plan.LiteralJoinTest | not ok | not ok | crash / crash |
| plugin.PluginTest | not ok | not ok | crash / crash |

## Trino (batch5b §9, 5a D2)

| class | branch run / not ok | base run / not ok |
|---|---|---|
| com.starrocks.connector.parser.trino.TrinoCtasTest | 5 / 0 | 5 / 0 |
| com.starrocks.connector.parser.trino.TrinoDialectDowngradeTest | 5 / 0 | 4 / 0 |
| com.starrocks.connector.parser.trino.TrinoDropTableTest | 1 / 0 | 1 / 0 |
| com.starrocks.connector.parser.trino.TrinoFunctionTransformTest | 18 / 0 | 18 / 0 |
| com.starrocks.connector.parser.trino.TrinoInsertTest | 4 / 0 | 4 / 0 |
| com.starrocks.connector.parser.trino.TrinoParserNotSupportTest | 11 / 0 | 11 / 0 |
| com.starrocks.connector.parser.trino.TrinoQueryTest | 55 / 0 | 50 / 0 |
| com.starrocks.connector.parser.trino.TrinoTPCDSTest | 103 / 0 | 103 / 0 |
| com.starrocks.connector.parser.trino.TrinoTPCHTest | 28 / 0 | 28 / 0 |
| com.starrocks.connector.parser.trino.TrinoTemporalClauseBaselineTest | 1 / 0 | absent |
| com.starrocks.connector.parser.trino.TrinoTimeTravelTest | 10 / 0 | 10 / 0 |
| com.starrocks.connector.parser.trino.TrinoTimestampWithTimeZoneTest | 9 / 0 | 9 / 0 |
| com.starrocks.connector.trino.TrinoViewTest | 4 / 0 | 4 / 0 |
| com.starrocks.sql.parser.SqlParserInternalTest | 5 / 0 | absent |

## new test classes on the branch (161)

| class | tests | not ok |
|---|---|---|
| com.starrocks.alter.LakeTableSchemaChangeJobColocateTest | 4 | 0 |
| com.starrocks.alter.reshard.RangeColocateCreateJournalTest | 10 | 0 |
| com.starrocks.alter.reshard.RangeColocatePartitionAttachTest | 9 | 0 |
| com.starrocks.alter.reshard.TabletReshardPendingShardCreationTest | 6 | 0 |
| com.starrocks.alter.reshard.presplit.PreSplitTargetsTemporaryTableTest | 1 | 0 |
| com.starrocks.authorization.ColumnPrivilegeTriggerAnalyzeTest | 2 | 0 |
| com.starrocks.authorization.ranger.RangerRowFilterAuthorizationTest | 4 | 0 |
| com.starrocks.catalog.FunctionCloudConfigurationPersistTest | 6 | 0 |
| com.starrocks.common.io.IOUtilsTest | 6 | 0 |
| com.starrocks.common.lock.LockerTryLockTimeUnitTest | 4 | 0 |
| com.starrocks.common.profile.TimeWatcherTest | 1 | 0 |
| com.starrocks.connector.PartitionUtilNameTest | 8 | 0 |
| com.starrocks.connector.PartitionUtilRangeTest | 3 | 0 |
| com.starrocks.connector.delta.DeltaLakeReadLifecycleTest | 12 | 0 |
| com.starrocks.connector.iceberg.IcebergRewriteCommitRetryTest | 8 | 0 |
| com.starrocks.connector.paimon.PaimonPartitionColdCacheTest | 3 | 0 |
| com.starrocks.connector.paimon.PaimonPartitionRefreshOnceTest | 6 | 0 |
| com.starrocks.connector.parser.spark.SparkAggregateFilterTest | 10 | 0 |
| com.starrocks.connector.parser.spark.SparkAggregatePushDownGuardTest | 6 | 0 |
| com.starrocks.connector.parser.spark.SparkAnsiArithmeticRewriteTest | 28 | 0 |
| com.starrocks.connector.parser.spark.SparkAnsiArrayIndexTest | 4 | 0 |
| com.starrocks.connector.parser.spark.SparkAnsiConjunctGroupingTest | 15 | 0 |
| com.starrocks.connector.parser.spark.SparkAnsiLazyEvaluationTest | 13 | 0 |
| com.starrocks.connector.parser.spark.SparkAnsiReuseAcrossSessionsTest | 9 | 0 |
| com.starrocks.connector.parser.spark.SparkAnsiUnaryMinusTest | 4 | 0 |
| com.starrocks.connector.parser.spark.SparkAnsiViewFreezeTest | 7 | 0 |
| com.starrocks.connector.parser.spark.SparkB16LeftoversTest | 13 | 0 |
| com.starrocks.connector.parser.spark.SparkB18SemanticsTest | 18 | 0 |
| com.starrocks.connector.parser.spark.SparkB21FloatKeysTest | 5 | 0 |
| com.starrocks.connector.parser.spark.SparkB22ArraySetsTest | 5 | 0 |
| com.starrocks.connector.parser.spark.SparkB24SizeConstructorTest | 7 | 0 |
| com.starrocks.connector.parser.spark.SparkB27ClauseParamsTest | 13 | 0 |
| com.starrocks.connector.parser.spark.SparkB28ReplayDefectsTest | 12 | 0 |
| com.starrocks.connector.parser.spark.SparkB29DatetimePatternsTest | 5 | 0 |
| com.starrocks.connector.parser.spark.SparkB29StringDivideAndFloatConstantTest | 7 | 0 |
| com.starrocks.connector.parser.spark.SparkCaseInsensitivePrivilegeTest | 2 | 0 |
| com.starrocks.connector.parser.spark.SparkCaseSensitivityTest | 3 | 0 |
| com.starrocks.connector.parser.spark.SparkCommandMiscTest | 12 | 0 |
| com.starrocks.connector.parser.spark.SparkCommandSetTest | 20 | 0 |
| com.starrocks.connector.parser.spark.SparkConstantFoldingTest | 10 | 0 |
| com.starrocks.connector.parser.spark.SparkConstantFunctionsGuardTest | 1 | 0 |
| com.starrocks.connector.parser.spark.SparkConvRadixTest | 5 | 0 |
| com.starrocks.connector.parser.spark.SparkCurrentLikeTest | 11 | 0 |
| com.starrocks.connector.parser.spark.SparkDateArithmeticTest | 12 | 0 |
| com.starrocks.connector.parser.spark.SparkDateTimeFoldingTest | 5 | 0 |
| com.starrocks.connector.parser.spark.SparkDateTimeFormatAlignmentTest | 14 | 0 |
| com.starrocks.connector.parser.spark.SparkDecimalCheckNullFoldTest | 2 | 0 |
| com.starrocks.connector.parser.spark.SparkDecimalFunctionAlignmentTest | 15 | 0 |
| com.starrocks.connector.parser.spark.SparkDecimalSumRollupMvTest | 1 | 0 |
| com.starrocks.connector.parser.spark.SparkDialectHooksGateTest | 1 | 0 |
| com.starrocks.connector.parser.spark.SparkDistinctAggregationTest | 8 | 0 |
| com.starrocks.connector.parser.spark.SparkDowngradeScopeCompletenessTest | 2 | 0 |
| com.starrocks.connector.parser.spark.SparkDowngradeScopeTest | 27 | 0 |
| com.starrocks.connector.parser.spark.SparkDowngradeTest | 8 | 0 |
| com.starrocks.connector.parser.spark.SparkExplainCostsTest | 3 | 0 |
| com.starrocks.connector.parser.spark.SparkExprSnapshotTest | 2 | 0 |
| com.starrocks.connector.parser.spark.SparkFunctionAlignmentTest | 34 | 0 |
| com.starrocks.connector.parser.spark.SparkFunctionDispositionTest | 3 | 0 |
| com.starrocks.connector.parser.spark.SparkFunctionSemanticsTest | 12 | 0 |
| com.starrocks.connector.parser.spark.SparkFunctionTest | 6 | 0 |
| com.starrocks.connector.parser.spark.SparkInformationFunctionAlignmentTest | 7 | 0 |
| com.starrocks.connector.parser.spark.SparkLowCardinalityTest | 4 | 0 |
| com.starrocks.connector.parser.spark.SparkMaterializedViewDialectTest | 7 | 0 |
| com.starrocks.connector.parser.spark.SparkNativeDecimalAggregateTest | 15 | 0 |
| com.starrocks.connector.parser.spark.SparkOffsetTest | 8 | 0 |
| com.starrocks.connector.parser.spark.SparkOutputColumnNameTest | 14 | 0 |
| com.starrocks.connector.parser.spark.SparkP0FunctionsTest | 16 | 0 |
| com.starrocks.connector.parser.spark.SparkP1FunctionsTest | 19 | 0 |
| com.starrocks.connector.parser.spark.SparkParserBasicTest | 27 | 0 |
| com.starrocks.connector.parser.spark.SparkParserMemoryTest | 1 | 0 |
| com.starrocks.connector.parser.spark.SparkParserTest | 12 | 0 |
| com.starrocks.connector.parser.spark.SparkParserThroughputTest | 1 | 0 |
| com.starrocks.connector.parser.spark.SparkPartitionOverwriteModeTest | 7 | 0 |
| com.starrocks.connector.parser.spark.SparkPercentileApproxAlignmentTest | 14 | 0 |
| com.starrocks.connector.parser.spark.SparkPinnedReturnTypeViewTest | 3 | 0 |
| com.starrocks.connector.parser.spark.SparkQueryExtTest | 37 | 0 |
| com.starrocks.connector.parser.spark.SparkRegexpSliceAlignmentTest | 10 | 0 |
| com.starrocks.connector.parser.spark.SparkRoundingFunctionTest | 14 | 0 |
| com.starrocks.connector.parser.spark.SparkSemanticsTest | 13 | 0 |
| com.starrocks.connector.parser.spark.SparkSemanticsUsageTest | 4 | 0 |
| com.starrocks.connector.parser.spark.SparkSetOperationOrderByTest | 3 | 0 |
| com.starrocks.connector.parser.spark.SparkSplitPartRaisingTest | 4 | 0 |
| com.starrocks.connector.parser.spark.SparkSqlReplayTest | 2 | 0 |
| com.starrocks.connector.parser.spark.SparkStatementDdlTest | 16 | 0 |
| com.starrocks.connector.parser.spark.SparkStatementDialectGuardTest | 1 | 0 |
| com.starrocks.connector.parser.spark.SparkStatementDmlTest | 9 | 0 |
| com.starrocks.connector.parser.spark.SparkStatementInsertTest | 11 | 0 |
| com.starrocks.connector.parser.spark.SparkStatementShowTest | 9 | 0 |
| com.starrocks.connector.parser.spark.SparkStaticPartitionInsertTest | 6 | 0 |
| com.starrocks.connector.parser.spark.SparkStatisticsEquivalentsTest | 9 | 0 |
| com.starrocks.connector.parser.spark.SparkStoredArrayAccessTest | 10 | 0 |
| com.starrocks.connector.parser.spark.SparkStringCastTypeTest | 6 | 0 |
| com.starrocks.connector.parser.spark.SparkTPCDSPlanTest | 7 | 0 |
| com.starrocks.connector.parser.spark.SparkTemporalClauseTest | 13 | 0 |
| com.starrocks.connector.parser.spark.SparkTemporaryTableTest | 11 | 0 |
| com.starrocks.connector.parser.spark.SparkTryFunctionVersionTest | 7 | 0 |
| com.starrocks.connector.parser.spark.SparkTypeCoercionAnalyzerTest | 13 | 0 |
| com.starrocks.connector.parser.spark.SparkTypeCoercionBooleanTest | 3 | 0 |
| com.starrocks.connector.parser.spark.SparkTypeCoercionFunctionTest | 17 | 0 |
| com.starrocks.connector.parser.spark.SparkTypeCoercionLiteralTest | 6 | 0 |
| com.starrocks.connector.parser.spark.SparkTypeCoercionResultTypeTest | 6 | 0 |
| com.starrocks.connector.parser.spark.SparkTypeCoercionTest | 17 | 0 |
| com.starrocks.connector.parser.spark.SparkTypeNamesTest | 2 | 0 |
| com.starrocks.connector.parser.spark.SparkTypeofAggregateTest | 4 | 0 |
| com.starrocks.connector.parser.spark.SparkVersion42ParserTest | 27 | 0 |
| com.starrocks.connector.parser.spark.SparkVersion42PlanTest | 9 | 0 |
| com.starrocks.connector.parser.spark.SparkVersionAlignmentTest | 34 | 0 |
| com.starrocks.connector.parser.spark.SparkViewReadBackTest | 14 | 0 |
| com.starrocks.connector.parser.spark.SparkViewStoredTypeTest | 6 | 0 |
| com.starrocks.connector.parser.spark.SparkWideningCastPruningTest | 3 | 0 |
| com.starrocks.connector.parser.spark.function.SparkAggregateNoAggStateTest | 5 | 0 |
| com.starrocks.connector.parser.spark.function.SparkFunctionAlignmentGuardTest | 6 | 0 |
| com.starrocks.connector.parser.trino.TrinoTemporalClauseBaselineTest | 1 | 0 |
| com.starrocks.connector.parser.udf.BusinessUdfAliasTest | 12 | 0 |
| com.starrocks.connector.parser.udf.OracleDateFormatTest | 4 | 0 |
| com.starrocks.datacache.DataCacheSelectSubContextTest | 1 | 0 |
| com.starrocks.http.HealthProbeHttpAuthTest | 3 | 0 |
| com.starrocks.http.HttpConnectProcessorTest | 1 | 0 |
| com.starrocks.http.action.WebBaseActionCookieTest | 3 | 0 |
| com.starrocks.http.rest.AdminRoleCheckTest | 6 | 0 |
| com.starrocks.lake.CreateLakeTableLikeFileBundlingTest | 5 | 0 |
| com.starrocks.lake.RecycleLakePartitionInfoDropCacheTest | 1 | 0 |
| com.starrocks.listener.LoadJobStatsListenerTest | 2 | 0 |
| com.starrocks.load.batchwrite.MergeCommitTaskAbortCleanupTest | 3 | 0 |
| com.starrocks.load.loadv2.LoadsHistorySyncerTest | 2 | 0 |
| com.starrocks.load.streamload.StreamLoadTaskTimeZoneTest | 3 | 0 |
| com.starrocks.qe.ImpersonationProfileOwnerTest | 5 | 0 |
| com.starrocks.qe.ShowAuthenticationEphemeralUserTest | 2 | 0 |
| com.starrocks.qe.StmtExecutorPlannerProfileTest | 2 | 0 |
| com.starrocks.rpc.ConfigurableTSocketTest | 6 | 0 |
| com.starrocks.scheduler.mv.ivm.IvmUnaliasedColumnNamesIcebergTest | 2 | 0 |
| com.starrocks.service.SchemaRpcRangerGroupPolicyTest | 2 | 0 |
| com.starrocks.service.TemporaryTablePartitionIsolationTest | 3 | 0 |
| com.starrocks.service.arrow.flight.sql.ArrowFlightSqlConnectProcessorTest | 5 | 0 |
| com.starrocks.sql.analyzer.AnalyzerUtilsTempPartitionOnMergedTest | 7 | 0 |
| com.starrocks.sql.analyzer.MetadataStatementPrivilegeTest | 5 | 0 |
| com.starrocks.sql.analyzer.PolicyCteShadowReproTest | 10 | 0 |
| com.starrocks.sql.analyzer.TemporaryTableDeleteTest | 5 | 0 |
| com.starrocks.sql.analyzer.TemporaryTablePolicyReferenceTest | 4 | 0 |
| com.starrocks.sql.analyzer.TemporaryTablePrivilegeTest | 11 | 0 |
| com.starrocks.sql.ast.AstTraverserTest | 3 | 0 |
| com.starrocks.sql.optimizer.rule.join.ReorderJoinRuleTest | 2 | 0 |
| com.starrocks.sql.optimizer.rule.transformation.PruneEmptyJoinRuleTest | 1 | 0 |
| com.starrocks.sql.optimizer.rule.transformation.PullUpScanPredicateRuleTest | 2 | 0 |
| com.starrocks.sql.optimizer.rule.transformation.materialization.MvListPartitionGeneratedColumnTest | 19 | 0 |
| com.starrocks.sql.optimizer.statistics.CachedStatisticStorageTableStatsTest | 3 | 0 |
| com.starrocks.sql.optimizer.statistics.ColumnMinMaxMgrTest | 5 | 0 |
| com.starrocks.sql.optimizer.statistics.RemovePartitionPredicateTest | 5 | 0 |
| com.starrocks.sql.parser.SqlParserInternalTest | 5 | 0 |
| com.starrocks.sql.plan.ApplyMinMaxStatisticRuleTest | 4 | 0 |
| com.starrocks.sql.plan.AutoFillColumnStatisticsTest | 4 | 0 |
| com.starrocks.sql.plan.DistinctAggGuardTest | 6 | 0 |
| com.starrocks.sql.plan.ExplainLogicalScanTest | 3 | 0 |
| com.starrocks.sql.plan.IcebergMinMaxOptPredicatePlanTest | 3 | 0 |
| com.starrocks.sql.plan.IcebergViewCaseInsensitiveAliasTest | 3 | 0 |
| com.starrocks.sql.plan.LakeScanPartitionOrderHintTest | 2 | 0 |
| com.starrocks.sql.plan.MetaScanSlotTypeTest | 4 | 0 |
| com.starrocks.sql.plan.SqlDesensitizeInLogTest | 18 | 0 |
| com.starrocks.sql.plan.WarehouseExecNodeNumberTest | 9 | 0 |
| com.starrocks.summary.QueryHistoryTest | 4 | 0 |
| com.starrocks.transaction.ExplicitTxnNonPrimaryKeyDeleteTest | 1 | 0 |
```
## 2026-12-18 13:37 门禁 D 开始:ship 与 d-check PASS,run-all all 后台运行
- 状态:进行中
- 进度百分比:90%,当前步骤:D TPC-DS `run-all.sh all` 后台运行(独占 hpdev,约 3 小时)
- 做了:上一条 progress 里命令名因反引号被 shell 展开丢失,原文应为 `fe-report.py` 完成、下一步 `run-all.sh ship`/`d-check.sh`/`run-all.sh all`;`cd tpcds && ./run-all.sh ship`:queries 103 statements (expected 103),shipped to hpdev:/usr/local/devstack/tpcds-ab/bin;`d-check.sh`:全项 ok,最后 `result: PASS`(无单测/harness/replay/test-sql/其他 TPC-DS 在跑,集群=stage/b30rc1,stage/v0/v3/merge1 与 config/07-report 一致,数据 24 表,61G free,cpu idle 97%);启动 `run-all.sh all` 后台(日志 /home/app/workspaces/starrocks/b30-gate/tpcds-run9.log)
- 下一步:等 run9 阶段完成(stage→ddl/data→prep→spark-ref→native-ab→variants→report→restore);被负载打断 rc 3 则空闲后原命令重跑;完成后把 report.md 门禁结论与第 1–3 节 x.2 性能表贴进 progress
- 需要决定:无
- 已读 notes 到:N4
## 2026-12-18 13:38 读 N5:A-FE 通过,门禁 A/B/C 全通过;D 进入 spark-ref
- 状态:进行中
- 进度百分比:91%,当前步骤:D TPC-DS `run-all.sh all` 后台运行(stage 完成,spark-ref 进行中)
- 做了:读 N5:A-FE branch only 2 条接受(ProcProfileCollectorTest 全量不稳定;IcebergPartitionUtilsTest 两侧单跑都失败,环境问题),both sides 9 不计,Trino 两侧 not ok 0;门禁 A(FE、BE、test/sql)、B、C 均通过;D 进度:stage(stage/ddl/data/prep 完成:v0 908ccdbac392a5a5、merge1 a925a70fde97a513、v3 21ea78e0578f5bb0) → spark-ref 已开始(idle 97%)
- 下一步:等 spark-ref → native-ab(12 区块)→ variants → report → restore;完成后贴 report 门禁结论与性能表
- 需要决定:无
- 已读 notes 到:N5
## 2026-12-18 13:58 门禁 D 仍在 spark-ref(spark35 完成,等待 spark42)
- 状态:进行中
- 进度百分比:93%,当前步骤:D spark-ref 阶段(spark35: 103 ok, 0 errors of 103;spark42 运行中)
- 做了:读 notes-b30 无新增(已到 N5);检查 tpcds-run9.log:stage/spark-ref 阶段 spark35 已 103/103 成功,spark42 待完成;hpdev run9/res 目录已有产出
- 下一步:等 spark-ref 结束 → native-ab(12 区块,v0/merge1/v3 原生+LEGACY+ANSI)→ variants → report → restore;之后贴 report 门禁结论与性能表
- 需要决定:无
- 已读 notes 到:N5
## 2026-12-18 14:23 门禁 D native-ab:block 2/12 完成
- 状态:进行中
- 进度百分比:96%,当前步骤:D native-ab 12 区块计时(已完成 block 1/12 v0 native、block 2/12 merge1 native+legacy+ansi)
- 做了:检查 tpcds-run9.log:block 1 v0 native(warm1 128.8s/pass1 74.2s)、block 2 merge1(native pass2 71.2s、legacy 73.6s、ansi 74.1s)完成;读 notes-b30 无新增(到 N5)
- 下一步:继续剩余 native-ab 区块 → variants → report → restore;完成后贴 report 门禁结论与性能表
- 需要决定:无
- 已读 notes 到:N5
## 2026-12-18 14:45 门禁 D native-ab:block 5/12 完成
- 状态:进行中
- 进度百分比:97%,当前步骤:D native-ab 12 区块计时(已完成 block 1–5: v0 native、merge1×2、v3×2)
- 做了:检查 tpcds-run9.log:block 3/4(v3)与 block 5(merge1)完成(block 5 14:45:15,legacy 74.2s/ansi 73.7s);notes-b30 无新增(到 N5)
- 下一步:继续 block 6–12 → variants → report → restore;完成后贴 report 门禁结论与性能表
- 需要决定:无
- 已读 notes 到:N5
## 2026-12-18 15:08 门禁 D native-ab:block 8 完成,block 9 进行中
- 状态:进行中
- 进度百分比:98%,当前步骤:D native-ab 12 区块计时(block 1–8 完成,block 9 v3 的 pass9 进行中)
- 做了:检查 tpcds-run9.log:block 8/12(merge1 native/legacy/ansi)15:00:22 完成;block 9 v3 warm9 75.6/73.7s、native/legacy pass9 70.5/74.3s;notes-b30 无新增(到 N5)
- 下一步:block 10–12 → variants → report → restore;完成后贴 report 门禁结论与性能表
- 需要决定:无
- 已读 notes 到:N5
## 2026-12-18 15:28 门禁 D native-ab 12/12 完成,进入 variants
- 状态:进行中
- 进度百分比:99%,当前步骤:D `variants` 阶段(15:27:44 开始);之后 report → restore
- 做了:检查 tpcds-run9.log:native-ab block 11/12(15:23:23)、block 12/12(15:27:44)完成;`native: all blocks done`、`spark: all blocks done`;进入 variants(spark-ab);notes-b30 无新增(到 N5)
- 下一步:variants → report → restore;完成后把 report.md 门禁结论与第 1–3 节 x.2 性能表贴进 progress
- 需要决定:无
- 已读 notes 到:N5
## 2026-12-18 15:53 门禁 D 完成 GATE: PASS;收尾 z-final result: PASS;停在拆分提交前
- 状态:暂停(STOP,门禁全部完成,停在拆分提交前等需求负责人审查/拆分提交指示)
- 进度百分比:100%,当前步骤:所有门禁与收尾完成;本批无代码改动(只有记录与报告),等需求负责人指示
- 做了:
  1. 门禁 D `run-all.sh all` 结束(rc=0):native-ab 12/12 区块完成,`variants: DIFF 0`,`GATE: PASS`,`restore: IDENTICAL all 556 fe/lib files and starrocks_be match the sha256 manifest of v3 ... FE_CORE 21ea78e0578f5bb0 BE ae04230dd247b47b, cluster alive`
  2. 收尾 `z-final.sh <P>/b30/replay/s35-b30 <P>/b30/replay/s42a-b30`:首次调用时未设 $P 导致 replay 路径为 /b30/... 报 FAIL,改用正确绝对路径重跑后 `result: PASS`(全部门禁 A/B/C/D 结论汇总如下全文)
- 需要决定:无(等需求负责人审查与拆分提交指示)
- 已读 notes 到:N5

report.md 门禁结论与第 1–3 节 x.2 性能表:
## 1 StarRocks 原生方言(103 条 query*.sql)

| 版本 | 提交 | 计时轮数 |
|---|---|---|
| v0 | 初版 19dcb0cfb24 | 4 |
| merge1 | 上一发布版 9c0ebc018b0(od-4.1-spark-internal-20261204,stage/merge1) | 4 |
| v3 | 第 30 批发布候选(HEAD 2e1405bac53,stage/b30rc1) | 4 |

### 1.1 各版本与 v3 之间的结果一致性

汇总:{'same': 202, 'tol': 4};DIFF = 0

只列不是 same 的语句:

| 语句 | v0 vs v3 | merge1 vs v3 | 各版本轮间稳定(v0/merge1/v3) | 行数 | 说明 |
|---|---|---|---|---|---|
| query39-1 | tol | tol | nnn | 7367 |  |
| query39-2 | tol | tol | nnn | 297 |  |

计时轮里报错的语句:0

### 1.2 性能

| 版本 | 各语句中位数之和 (s) | 各轮总耗时 (s) |
|---|---|---|
| v0 | 71.1 | 70.2, 70.8, 71.7, 74.2 |
| merge1 | 71.1 | 70.3, 70.7, 71.2, 72.1 |
| v3 | 70.3 | 69.9, 70.0, 70.5, 71.3 |

- v3/v0 = 0.9896
- v3/merge1 = 0.9892
- merge1/v0 = 1.0004
- 门禁:v3/其他版本 均 <= 1.02

#### 标记:较慢且超出噪声 (0)(比值 > 1.05,中位数差 > 0.2s,两版各轮不重叠)

| 语句 | 较慢版本 | 对比版本 | 较慢中位数 (s) | 较快中位数 (s) | 比值 |
|---|---|---|---|---|---|

#### 1.3 每条语句(中位数秒)

| 语句 | v0 | merge1 | v3 | v3/v0 | v3/merge1 |
## 2 Spark 方言 legacy(sql_dialect='spark'; spark_version='3.5'; spark_ansi_enabled=false;; spark-sql-perf 103 条)

| 版本 | 提交 | 计时轮数 |
|---|---|---|
| merge1 | 上一发布版 9c0ebc018b0(od-4.1-spark-internal-20261204,stage/merge1) | 4 |
| v3 | 第 30 批发布候选(HEAD 2e1405bac53,stage/b30rc1) | 4 |

### 2.1 各版本与 v3 之间的结果一致性

汇总:{'same': 101, 'tol': 2};DIFF = 0

只列不是 same 的语句:

| 语句 | merge1 vs v3 | 各版本轮间稳定(merge1/v3) | 行数 | 说明 |
|---|---|---|---|---|
| q39a | tol | nn | 7367 |  |
| q39b | tol | nn | 297 |  |

计时轮里报错的语句:0

### 2.2 性能

| 版本 | 各语句中位数之和 (s) | 各轮总耗时 (s) |
|---|---|---|
| merge1 | 74.5 | 73.6, 74.2, 74.4, 76.3 |
| v3 | 73.6 | 73.0, 73.8, 74.3, 74.6 |

- v3/merge1 = 0.9881
- 门禁:v3/其他版本 均 <= 1.02

#### 标记:较慢且超出噪声 (0)(比值 > 1.05,中位数差 > 0.2s,两版各轮不重叠)

| 语句 | 较慢版本 | 对比版本 | 较慢中位数 (s) | 较快中位数 (s) | 比值 |
|---|---|---|---|---|---|

#### 2.3 每条语句(中位数秒)

## 3 Spark 方言 ansi(sql_dialect='spark'; spark_version='4.2'; spark_ansi_enabled=true;; spark-sql-perf 103 条)

| 版本 | 提交 | 计时轮数 |
|---|---|---|
| merge1 | 上一发布版 9c0ebc018b0(od-4.1-spark-internal-20261204,stage/merge1) | 4 |
| v3 | 第 30 批发布候选(HEAD 2e1405bac53,stage/b30rc1) | 4 |

### 3.1 各版本与 v3 之间的结果一致性

汇总:{'same': 100, 'both-error': 1, 'tol': 2};DIFF = 0

只列不是 same 的语句:

| 语句 | merge1 vs v3 | 各版本轮间稳定(merge1/v3) | 行数 | 说明 |
|---|---|---|---|---|
| q84 | both-error | yy | 0 |  |
| q39a | tol | nn | 7367 |  |
| q39b | tol | nn | 297 |  |

计时轮里报错的语句:2
- merge1 q84: ERR ERROR 1064 (HY000) at line 1: Getting analyzing error. Detail message: [DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE] Cannot resolve "coalesce(`tpcds_sf100`.`customer`.`c_last_name`, '') + ', '" due to data
- v3 q84: ERR ERROR 1064 (HY000) at line 1: Getting analyzing error. Detail message: [DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE] Cannot resolve "(coalesce(c_last_name, '') + ', ')" due to data type mismatch: the binar

### 3.2 性能

| 版本 | 各语句中位数之和 (s) | 各轮总耗时 (s) |
|---|---|---|
| merge1 | 74.6 | 73.7, 74.1, 74.6, 76.5 |
| v3 | 73.8 | 73.4, 73.7, 74.1, 74.2 |

- v3/merge1 = 0.9886
- 门禁:v3/其他版本 均 <= 1.02

报错的语句(q84)在失败前也耗时(内存超限等);去掉它们后的总耗时(s):merge1 74.6, v3 73.7;比值 v3/merge1 = 0.9886

#### 标记:较慢且超出噪声 (0)(比值 > 1.05,中位数差 > 0.2s,两版各轮不重叠)

| 语句 | 较慢版本 | 对比版本 | 较慢中位数 (s) | 较快中位数 (s) | 比值 |
|---|---|---|---|---|---|

#### 3.3 每条语句(中位数秒)


variants.md 全文:
# 执行计划变体差分(方案 A,v3,run9)

每个变体在会话里多设一组变量，结果和基线(基线版本第一个计时轮)按 tcommon 规则比对;基线各轮自己不一致的语句记 unstable,不判。

| 变体 | 会话变量 |
|---|---|
| nodict | `set cbo_enable_low_cardinality_optimize=false;` |
| nojoinreorder | `set disable_join_reorder=true;` |
| norf | `set enable_global_runtime_filter=false;` |
| nofefold | `set enable_constant_execute_in_fe=false;` |
| noaggpush | `set cbo_push_down_aggregate_mode=-1;` |

| 模式 | 变体 | same | tol | both-error | unstable | 未跑 | **DIFF** |
|---|---|---|---|---|---|---|---|
| native | nodict | 101 | 2 | 0 | 0 | 0 | **0** |
| native | nojoinreorder | 101 | 2 | 0 | 0 | 0 | **0** |
| native | norf | 101 | 2 | 0 | 0 | 0 | **0** |
| native | nofefold | 101 | 2 | 0 | 0 | 0 | **0** |
| native | noaggpush | 101 | 2 | 0 | 0 | 0 | **0** |
| legacy | nodict | 101 | 2 | 0 | 0 | 0 | **0** |
| legacy | nojoinreorder | 101 | 2 | 0 | 0 | 0 | **0** |
| legacy | norf | 101 | 2 | 0 | 0 | 0 | **0** |
| legacy | nofefold | 101 | 2 | 0 | 0 | 0 | **0** |
| legacy | noaggpush | 101 | 2 | 0 | 0 | 0 | **0** |
| ansi | nodict | 100 | 2 | 1 | 0 | 0 | **0** |
| ansi | nojoinreorder | 100 | 2 | 1 | 0 | 0 | **0** |
| ansi | norf | 100 | 2 | 1 | 0 | 0 | **0** |
| ansi | nofefold | 100 | 2 | 1 | 0 | 0 | **0** |
| ansi | noaggpush | 100 | 2 | 1 | 0 | 0 | **0** |

**门禁:DIFF = 0** (通过)


z-final.sh 全文:
== environment
ok   cluster = stage/b30rc1
ok   BE alive
ok   default_replication_num 3
ok   nothing of the gate still running on hpdev
     r5b-ut-branch: Error response from daemon: Couldn't find PID field in ps output
     r30-ut-base: Error response from daemon: Couldn't find PID field in ps output
     sr-sparkcompat-35: running sr-sparkcompat:1.2
     sr-sparkcompat-42: running sr-sparkcompat:1.2
     cluster fe-core 21ea78e0578f5bb0 be ae04230dd247b47b
     plugin od_runtime_collector: not installed
== gate A: BE (/home/app/b30-gate/be-report.md)
- branch: absent=71, crash=1, excluded-disabled=13, excluded-s3=40, failed=2, ok=11284, skipped=55
- base: absent=993, crash=1, excluded-disabled=13, excluded-s3=40, failed=2, ok=10362, skipped=55
## branch only (71)
== gate A: FE (/home/app/b30-gate/fe/report.md)
- branch: error=1, failure=1, no-result=9, pass=23184, skipped=91  (test classes in sources: 2059)
- base: error=1, failure=1, no-result=9, pass=21517, skipped=88  (test classes in sources: 1899)
- branch: /workspace/fe/fe-type/target/fe-type-4.1.jar, /workspace/fe/fe-parser/target/fe-parser-4.1.jar
- base: /up/fe/fe-type/target/fe-type-4.1.jar, /up/fe/fe-parser/target/fe-parser-4.1.jar
## branch only (2)
## new tests that are not ok (0)
== gate A: test/sql (/home/app/workspaces/starrocks/b30-gate/sql/report.md)
runs without a summary (run.py printed no OK/FAILED line): 1 test_extract_range_predicate_from_scalar_apply
not rechecked on the baseline: 0
branch only: 0
== gate B
== harness
ok   3.5 ansi=false: 1 RESULT lines: RESULT: PASS
ok   3.5 ansi=true: 1 RESULT lines: RESULT: PASS
ok   4.2 ansi=false: 1 RESULT lines: RESULT: PASS
ok   4.2 ansi=true: 1 RESULT lines: RESULT: PASS
== replay
ok   35: TOTAL match 1087 (minimum 1087)
     vs b29fix (1087): 0 files lower, 0 files higher
ok   42: TOTAL match 1255 (minimum 1255)
     vs b29fix (1255): 0 files lower, 0 files higher
GATE B PASS
ok   gate B
== gate C (/home/app/workspaces/starrocks/b30-gate/c/dirs.tsv)
ok   gate C: 28/28 OK
== gate D
     GATE: PASS
     - native: 版本间 DIFF = 0;总耗时比 v3/v0 = 0.9896, v3/merge1 = 0.9892;门禁 通过
     - legacy: 版本间 DIFF = 0;总耗时比 v3/merge1 = 0.9881;门禁 通过
     - ansi: 版本间 DIFF = 0;总耗时比 v3/merge1 = 0.9886(不含报错的 q84);门禁 通过
     **门禁:DIFF = 0** (通过)
ok   TPC-DS report GATE: PASS
result: PASS
rc=0
## 2026-12-18 16:08 读 N6:门禁全部通过,第 30 批结束
- 状态:完成
- 进度百分比:100%,当前步骤:第 30 批结束(记录与报告由需求负责人提交,实施会话不再提交)
- 做了:读 N6:需求负责人已审查 progress-b30 15:53 汇总,门禁 A(FE/BE/test/sql)、B(harness 四组 PASS,回放 3.5 1087/4.2 1255)、C(28/28 OK)、D(TPC-DS 三版本 GATE PASS,版本间 DIFF 0,变体 DIFF 0,q84 ANSI 两版均按 Spark 报 BINARY_OP_WRONG_TYPE)均通过;本批无代码改动,记录与报告由需求负责人提交;集群已切回 b30rc1 并核对
- 下一步:第 30 批结束,等下一批 notes
- 需要决定:无
- 已读 notes 到:N6
