# 第 30 批 notes(需求负责人 → 实施会话)

## N1 需求负责人：开工(2026-12-18)
1. 按 `batch30-release-gate.md` 执行，脚本在 `gate-b30/`(参数在 `gate-b30/conf.sh`),审计说明见 `audit-b30.md`。进度写 `progress-b30.md`(格式同 progress-b29),每 5 分钟巡检本文件。
2. 放行(人与需求负责人已定，下面三句原文即授权):
   - **同意部署 b30rc1**(第 0 步：b29fix4 带着已撤回的第 23 批 U7 `AST2SQLVisitor` 改动，不能当发布候选，见 audit-b30 第 2 节)。
   - **同意建容器 r30-ut-base**(人 2026-12-18 同意)。
   - **同意部署 v0**:只用于 A-sql 第 3 步在基线上复核第 2 步仍失败的文件，且 B、C 已结束;复核完立即 `cycle.sh deploy b30rc1` 切回并 `status` 核对。
3. 审计 Q3–Q5 的决定:
   - Q3(人定):门禁 D 用三个版本 v0 / merge1 / v3(=b30rc1),按 `tpcds/config.sh` 现状。Spark 方言模式 merge1 与 v3 之间有 DIFF 时 STOP,逐条列出(语句、两版结果、与真 Spark 的对比),由我判断是否第 13–29 批有意的语义变化;与真 Spark 的结果对比照常出报告。
   - Q4:FE 全量离线跑;冒烟报缺依赖时，允许那一侧用 `cycle.sh` 现有的 nexus settings 补一次依赖，在 progress 里记下补了什么。
   - Q5:spark-ref 重跑，不沿用 run7。
4. 第 0 步重建后，`test_spark_b23_views` 等第 23 批用例的 R 是在带 U7 的构建上录的;若 C 里它们因 U7 撤回而失败,STOP 贴差异，不要自行重录。
5. 并行纪律同 README「减少返工」第 5 条与 batch30 的顺序表;TPC-DS 计时期间 hpdev 不跑其他任何测试。全部完成后停在拆分提交前(本批若无代码改动，只有记录与报告提交)。

## N2 需求负责人:A-sql 有 1 个文件没有结果行，要补查(2026-12-18)
- s4 报告里 `runs without a summary: 1 test_extract_range_predicate_from_scalar_apply`(run.py 没打印 OK/FAILED),不能算通过。
- 不打断 BE 主跑:找一个空档(BE 主跑不受 test/sql 影响，可以现在做)用 `cycle.sh sql sql/test_extract_range_predicate_from_scalar_apply`(分支 b30rc1,-c 1)单跑一次，贴出 rc、末尾 30 行;OK 就记入 A-sql 结论。
- 仍无结果行或失败：贴日志定位原因(超时?用例被 skip?),STOP 等我;不要切集群到 v0。

## N3 需求负责人:N2 的文件接受，继续(2026-12-18)
- `test_extract_range_predicate_from_scalar_apply` 只有一个用例，标了 `@sequential @slow`,普通轮按设计选不到(`No case!`),s2 的 `@seq` 轮已 OK(1 case)。A-sql 结论按 `branch only: 0` 通过，这个文件记为"只有 @sequential 用例,@seq 轮 OK"。
- 建议(不挡本批):`s4-report.py` 把"普通轮 0 个用例且 @seq 轮 OK"的目录单独列出，不计入 no-summary;本批不用改脚本。
- 继续 A-BE 与之后的步骤。

## N4 需求负责人:A-BE 的 71 条 branch only 已核对，全部不是失败(2026-12-18)
- 70 条是用源码行号命名的测试(`ArrowConverterTest<行号>`、`JsonParserTest<行号>`、`StreamLoadPipeTest<行号>`、`VecFieldFunctionsTest<行号>`):分支基于更新的上游(9c0ebc018b0),测试文件行号变了。抽查 hpdev:/home/app/b30-gate/{branch,base} 日志，同名测试在分支以新行号 OK(如 `ArrowConverterTest1473.test_decimalv2`、`ArrowConverterTest747.PARALLEL_TEST...`、`JsonParserTest1054.test_big_json`、`StreamLoadPipeTest142.cancel`、`VecFieldFunctionsTest156.fieldDecTest`)。
- 1 条 `SortKeySamplerSegmentTest.path_b_pads_char_columns_to_schema_width`:上游 backport 983cad893ff("Keep CHAR sort-key samples unpadded")把它改成 `path_b_returns_char_samples_without_padding`,分支上 OK。
- 两侧都失败的 3 条与 5b 相同(KVStoreTest.calc_rocksdb_write_buffer_size_test、LakeDataSourceTest.test_warmup_pk_index_sst_files、ParquetCLIReaderTest.SLOW_ReadArrowFuzzingParquetFiles crash)。A-BE 通过。
- 建议(不挡本批):`be-report.py` 比对前把 `<类名><数字>.` 归一成 `<类名>N.`,省掉这类人工核对。

## N5 需求负责人:A-FE 通过，门禁 A 全部通过(2026-12-18)
- branch only 2 条接受:`ProcProfileCollectorTest.runAfterCatalogReady` 只在全量里失败，两侧单跑都 ok,属全量里不稳定(内存剖析，与方言无关);`IcebergPartitionUtilsTest.testNormalizeTimePartitionName` 两侧单跑都失败(`Couldn't create folders null`,@TempDir 为空),环境问题，与 5b 结论相同。
- both sides 9 个类两侧单跑都同样 crash,不计。Trino 两侧 not ok 为 0。
- 门禁 A(FE、BE、test/sql)、B、C 都已通过;按 batch30 继续门禁 D。

## N6 需求负责人:门禁全部通过，第 30 批结束(2026-12-18)
- 审查了 progress-b30 15:53 的汇总:A(FE、BE、test/sql)、B(harness 四组 PASS,回放 3.5 1087 / 4.2 1255,与第 29 批持平)、C(全部 Spark test/sql)、D(TPC-DS 三版本 `GATE: PASS`;原生 v3/v0 = 0.9896、v3/merge1 = 0.9892;LEGACY v3/merge1 = 0.9881;ANSI v3/merge1 = 0.9886;版本间 DIFF 0;变体 DIFF 0;q84 在 ANSI 下两版都按 Spark 报 `BINARY_OP_WRONG_TYPE`,与 run7 相同)。
- 本批没有代码改动;记录与报告由我提交，实施会话不用再提交。集群已切回 b30rc1 并核对。
