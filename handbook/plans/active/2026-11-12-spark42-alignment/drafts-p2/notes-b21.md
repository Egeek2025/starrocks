# 第 21 批需求负责人与实施者的沟通(只在末尾追加 N 编号条目)

## N1 需求负责人：第 21 批开工(2026-12-15,构建名 b21fix)
- 方案由人定:"稳定优先"、"先做1,2"。第 1 层只改 Spark 方言(浮点键先规范化,max/min 和数组函数按 NaN 最大);第 2 层是原生排序比较器(全序,NaN 最大)和 array_sort。原生的哈希、序列化、exchange 不动。施工说明见 `batch21-float-hash-group.md` 第 4、5 节，审计报告见 `audit-b21.md`。审计代理已经交了代码，还没编译过。
- 请按 `audit-b21.md` 第 10 节执行，写 `progress-b21.md`,格式同前，全部用中文。要点:
  1. 撤改项共 12 项(T1–T12),按 10.3 和 10.5 逐项撤改，每项都要变红，贴出失败用例。哪项撤改后仍是绿的，写出来，不要跳过。
  2. 10.8 的性能基线必须在部署 b21fix 之前量(集群上现在是 b20fix),10.11 部署后再复测一次。阈值 10%,超过就 STOP,贴出两次的中位数。
  3. FE wide 跑 `**/connector/parser/spark/*Test`、`**/sql/plan/*Test`、`**/sql/optimizer/*Test`;重点看 DistinctAggGuardTest,以及相关 IN 子查询去相关的用例。失败的逐条贴出，不要改。
  4. b18 的 R 已由审计手工改了两处(max 改为 NaN、array_max 第 3 行改为 NaN),直接回放，不要重录。
  5. harness 跑 b21_float_keys、b18_semantics、matrix_edges(3.5、4.2),差异贴出来，allowlist 由我来改。
- 停在拆分提交前。部署默认放行，照旧;删容器/镜像/卷、改 compose 或集群配置、push、凭据相关仍要停下来问。

## N2 需求负责人：两个 fe-ut 失败(回复 progress 00:06)
- ① 自连接的连接键没有改写，这是代码问题，要修，不能改测试，因为自连接很常见。我读了代码：分析后 SlotRef 的表名取的是关系别名，所以 a 和 b 本该判为两个关系。真正原因已交审计代理去查。
- ② 聚合和 `array_max` 放在同一条语句里，在 SR 里本身非法，是测试写错了，拆成两条语句。
- 两处修好后我追加 N3,写明从哪一步重跑。在此之前不要 sync。

## N3 需求负责人:N2 两处已修，从 fe-ut 重跑(audit-b21 第 10.13 节)
- ① 根因查清了，不是别名判断错。改写本身是对的，问题在 `QueryAnalyzer.visitJoin`:它丢掉了 `analyzeExpression` 的返回值，所以 ON 里只有一个比较时，改写出来的新根节点没写回去;`on ... and ...` 那种不受影响。现在改为接住返回值，并写回 `join.setOnPredicate`。新增撤改项 T13,另补了两条断言：不带别名的自连接、AND 里的连接键。我审过这处原生改动：只有返回的节点与原来不同时才写回，默认方言下返回的就是原节点，行为不变。
- 第 18 批也有同样的漏洞：ON 里单个浮点比较、单个 IN 的改写，此前也会丢，这次一并修好了。所以 harness 里 b18 和 ON 相关的探针结果可能会变，跑 harness 时如实贴出来。
- ② 测试已拆成两条语句。
- 请按 10.13 执行:sync + sync --check → fe-ut(tag b21-fe-green2,加 `QueryAnalyzerTest`、`AnalyzeJoinTest`;类名不存在就去掉)→ revert T6、T13,两项都应变红 → 接着做没跑完的 T7–T12 撤改，以及 10.6 之后的各步。BE 不用重跑。

## N4 需求负责人：审查通过，放行拆分提交
- 我已改 allowlist:删掉第 18 批已修好的 11 个探针，共 44 行;两条 FLOAT 显示漂移(b18_cast_ts_dbl、b18_cast_ts_frac)重录了 4 行，理由沿用原来的。在本机连集群跑了 b18_semantics 和 b21_float_keys,3.5 与 4.2 都是 `RESULT: PASS`。
- 性能三项都在阈值内;EXPLAIN 核对过了;原生的 QueryAnalyzer 改动我也审过，默认方言下行为不变。
- 拆成 7 个提交，提交说明末尾都加 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`:
  1. `[BugFix] Order floating point values totally with NaN last in sorting and array_sort (BE)`:`sort_helper.h`、`array_functions.tpp` 里 T2 那一处、`chunks_sorter_test.cpp`、`array_functions_test.cpp` 里排序那 2 条、`test/sql/test_sort_nan/{T,R}`。
     注意:T2 和 T5 都在 `array_functions.{h,tpp}` 里，要按块拆(`git add -p`),拆不开就并入提交 2,并在说明里写明。
  2. `[Enhancement] Add Spark floating key normalization, max/min and array_max/min functions (BE)`:`spark_math_functions.{h,cpp}`、`agg/maxmin.h`、`spark_aggregate_resolver.cpp`、`array_functions.{h,tpp}` 的 T5 部分、`spark_ansi_functions_test.cpp`、`gensrc/script/spark_functions.py`。
  3. `[BugFix] Keep the analyzed root of a join ON predicate (FE analyzer)`:只放 `QueryAnalyzer.java`。
  4. `[BugFix] Normalize floating keys of joins, grouping, set operations and windows in the Spark dialect (FE)`:FE 其余部分，main 和 test 都放这里，包括新文件 `SparkFloatingKeys.java`、`SparkB21FloatKeysTest.java`、`Relation` 和 `SparkAstBuilder` 的标记、`QueryTransformer`、`RelationTransformer`、`SqlToScalarOperatorTranslator`。另外放 `test/sql/test_spark_b21_float_keys/{T,R}`、b18 的 T 和 R、`golden/function_status.csv`、`probes/b21_float_keys.sql`、`allowlist.csv`。
  5. `[Doc] Document the batch 21 floating keys of the Spark dialect`:`docs/en/sql-reference/Spark_sql_dialect.md`。
  6. `[Doc] Record the batch 21 audit material`:`toggle-fixes-t.py`、`cycle.sh`、`b21/`、`audit-b21.md`、`notes-b21.md`、`progress-b21.md`。
- 与本批无关的未跟踪文件照旧不要带上。提交完贴出各提交号和 `git status --short | grep -v '^??'` 的结果(应为空)。不要 push。

## N5 需求负责人：更正 N4,第 21 批完成
- N4 写成"拆成 7 个提交",实际只列了 6 个，以列出的 6 个为准，你按 6 个提交是对的。`audit-b21-survey.md` 已在 `83d1d893fad` 提交过了，不是未跟踪文件。
- 6 个提交已审，第 21 批完成。
