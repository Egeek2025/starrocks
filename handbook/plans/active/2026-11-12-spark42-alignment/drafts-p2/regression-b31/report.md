# 第 31 批 全量回归第一段报告（N71）

日期：2026-12-22
起点 HEAD：`17cf8ca6d4d`（N69/N70 已提交，P31-97 落地后）
范围：干净构建 + FE 全量单测三段 + 全部 test_spark_* 与相关上游 test/sql + 四模式回放 + harness 四组。
约束：未 push；未改代码；未回退；BE 代码本批未改，未跑 BE 单测；TPC-DS 集群结果对照属第二段（N72），未跑。

## 1. 构建与部署（N71 第 1 步）

- `cycle.sh sync --check`：`files 214, total 6MB`，`SYNC OK: 214 个文件两边 sha256 一致`
- `cycle.sh status`：stage 中无 `b31reg`
- `cycle.sh build b31reg`（2026-12-22 00:28:50 开始，rc=0）：
  - `cffc5cf65de4217e fe-lib/fe-core-4.1.jar`
  - `a925dad45348f2d9 fe-lib/fe-grammar-spark-4.1.jar`
  - `c970b3e30e4726ec starrocks_be`
- `cycle.sh deploy b31reg`（rc=0，已获 N71 部署授权）：
  - 共享集群：`FE_CORE cffc5cf65de4217e BE c970b3e30e4726ec BE_ALIVE true`
  - 共享 FE Java 进程启动：`Tue Dec 22 00:32:14 2026`；BE 启动：`Tue Dec 22 00:32:03 2026`
  - `sr-sparkcompat-35`：`fe-core cffc5cf65de4217e be c970b3e30e4726ec alive true tz Etc/UTC`
  - `sr-sparkcompat-42`：`fe-core cffc5cf65de4217e be c970b3e30e4726ec alive true tz Etc/UTC`
- 备注：N71 说明需求负责人另行核对 fe-core jar 中无 `SparkJoinConditionSubqueries.class`，实施会话未处理。

## 2. FE 全量单测三段（N71 第 2 步）

| 段 | 命令 | tag | 结果 |
|---|---|---|---|
| sql | `cycle.sh fe-ut "com/starrocks/sql/**/*Test" b31reg-sql` | b31reg-sql | BUILD SUCCESS；`Tests run: 7441, Failures: 0, Errors: 0, Skipped: 4`（fe-core 18:51 min） |
| connector | `cycle.sh fe-ut "com/starrocks/connector/**/*Test" b31reg-connector` | b31reg-connector | BUILD FAILURE；`Tests run: 2929, Failures: 0, Errors: 1, Skipped: 3` |
| rest | `cycle.sh fe-ut "com/starrocks/**/*Test,!com/starrocks/sql/**/*Test,!com/starrocks/connector/**/*Test" b31reg-rest` | b31reg-rest | BUILD FAILURE；`Tests run: 12722, Failures: 1, Errors: 0, Skipped: 71` |

失败清单（原样首行，未自行归因）：
- `com.starrocks.connector.iceberg.IcebergPartitionUtilsTest.testNormalizeTimePartitionName`（connector 段，Errors=1）：
  `java.io.IOException: Couldn't create folders null`，`TableTestBase.newFolder(TableTestBase.java:343)` ← `TableTestBase.setupTable(TableTestBase.java:288)`。
  N71 补（2026-12-22 01:30）：暂定环境/偶发，不阻塞；要求 hpdev 空闲后单独重跑。
- `com.starrocks.memory.ProcProfileCollectorTest.runAfterCatalogReady:61`（rest 段，Failures=1）：
  `prev: 4, after: 2 ==> expected: <true> but was: <false>`。
  N71 补 2（2026-12-22 02:30）：暂定既有/偶发，不阻塞；要求 hpdev 空闲后单独重跑。

单独重跑（N71 补/补 2，hpdev 空闲后）：
- `cycle.sh fe-ut "IcebergPartitionUtilsTest" b31reg-iceberg-rerun`：**仍红**，rc=1、`BUILD FAILURE`、`Tests run: 1, Failures: 0, Errors: 1, Skipped: 0`，同一异常与栈；完整栈见第 6 节。需求负责人将按 N71 补在不含本批改动的基线上对照归因。
- `cycle.sh fe-ut "ProcProfileCollectorTest" b31reg-profile-rerun`：**绿**，rc=0、`BUILD SUCCESS`、`Tests run: 1, Failures: 0, Errors: 0, Skipped: 0`（偶发）。

## 3. test/sql（N71 第 3 步）

逐个运行 45 个 `test_spark_*` 目录与 12 个上游相关目录（`cycle.sh sql <目录>`），共 57 个目录：**51 OK，6 FAILED**。

### 3.1 逐目录结果

- `sql/test_spark_ansi_scan_pushdown`：1	OK
- `sql/test_spark_ansi_view_freeze`：1	OK
- `sql/test_spark_b11_temp_table`：1	OK
- `sql/test_spark_b13_p0_functions`：1	OK
- `sql/test_spark_b14_p1_functions`：1	OK
- `sql/test_spark_b15_leftovers`：1	OK
- `sql/test_spark_b16_leftovers`：1	OK
- `sql/test_spark_b18_semantics`：1	OK
- `sql/test_spark_b21_float_keys`：1	OK
- `sql/test_spark_b22_array_sets`：1	OK
- `sql/test_spark_b23_views`：1	OK
- `sql/test_spark_b24_size_constructor`：1	OK
- `sql/test_spark_b26_no_downgrade`：1	OK
- `sql/test_spark_b26_paging`：1	OK
- `sql/test_spark_b28_replay_defects`：1	OK
- `sql/test_spark_b29_datetime_patterns`：1	OK
- `sql/test_spark_b29_string_divide_float`：1	OK
- `sql/test_spark_b31_blocked`：1	OK
- `sql/test_spark_b31_fix10`：1	OK
- `sql/test_spark_b31_fix11`：1	OK
- `sql/test_spark_b31_fix3`：1	OK
- `sql/test_spark_b31_fix4`：1	OK
- `sql/test_spark_b31_fix5`：1	OK
- `sql/test_spark_b31_fix6`：1	OK
- `sql/test_spark_b31_fix7`：1	OK
- `sql/test_spark_b31_fix8`：1	OK
- `sql/test_spark_b31_fix9`：1	OK
- `sql/test_spark_b31_native_exists_union`：1	OK
- `sql/test_spark_b31_native_order_by_duplicate_output`：1	OK
- `sql/test_spark_b31_native_order_by_duplicate_output_spark`：1	FAILED (failures=1) sql/test_spark_b31_native_order_by_duplicate_output_spark/R/test_spark_b31_native_order_by_duplicate_output_spark:test_spark_b31_native_order_by_duplicate_output_spark
- `sql/test_spark_b31_native_order_by_fallback_spark`：1	OK
- `sql/test_spark_b31_native_outer_join_on_subquery`：1	OK
- `sql/test_spark_b31_native_scalar_count_having`：1	OK
- `sql/test_spark_b31_native_scalar_having_analytic`：1	OK
- `sql/test_spark_b31_native_semi_anti_on_subquery`：1	OK
- `sql/test_spark_b31_native_semi_anti_on_subquery_spark`：1	OK
- `sql/test_spark_b31_native_using_qualifier`：1	OK
- `sql/test_spark_b31_range_natural`：1	OK
- `sql/test_spark_b7_fixes`：1	OK
- `sql/test_spark_b8_closure`：1	OK
- `sql/test_spark_b9_agg_pushdown`：1	OK
- `sql/test_spark_b9_rounding`：1	OK
- `sql/test_spark_collect`：1	OK
- `sql/test_spark_decimal_sum_avg`：1	OK
- `sql/test_spark_split_part`：1	OK
- `sql/test_subquery`：3	FAILED (failures=1) sql/test_subquery/R/test_not_in:test_subquery
- `sql/test_join`：30	FAILED (failures=2) sql/test_join/R/test_join_using_comprehensive.sql:test_join_using_comprehensive sql/test_join/R/test_lazy_materialize:test_lazy_materialize
- `sql/test_sort`：13	OK
- `sql/test_sort_nan`：1	OK
- `sql/test_sort_key`：11	OK
- `sql/test_set_operation`：4	OK
- `sql/test_union`：3	FAILED (failures=1) sql/test_union/R/test_union_all_with_topn:test_union_all_with_topn
- `sql/test_cte`：2	FAILED (failures=1) sql/test_cte/R/test_recursive_cte:test_recursive_cte
- `sql/test_window_function`：25	FAILED (failures=2) sql/test_window_function/R/test_window_functions_with_hll_bitmap:test_window_functions_with_hll_bitmap sql/test_window_function/R/test_window_function_with_join:test_window_function_with_join
- `sql/test_asof_join`：10	OK
- `sql/test_nest_loop_join`：4	OK
- `sql/test_skew_join`：2	OK

### 3.2 失败清单与首个差异片段（原样，未自行归因）

1. `sql/test_cte` — `test_recursive_cte`（2 FAILED, failures=1）：
   `E(E: (1064, 'Getting analyzing error. Detail message: Table replication num should be less than of equal to the number of available BE nodes. You can change this default by setting the replication_num table properties. Current alive backend is [11001]..'))`
2. `sql/test_join` — `test_join_using_comprehensive`（30 FAILED, failures=2 之一）：
   `Element counts were not equal: First has 1, Second has 0:  'E: (1064, "Getting analyzing error. Detail message: Column \'`agg`.`id`\' cannot be resolved.")' / First has 0, Second has 1:  '1\t1\tt1_1\tt2_1\t1\tt5_1\tNone\tMEDIUM'`
3. `sql/test_join` — `test_lazy_materialize`（30 FAILED, failures=2 之二）：
   `E(E: (1064, 'Table replication num should be less than or equal to the number of available backends. You can change this default by setting the replication_num table properties. Current available backends: [11001], table=t1, replication_num=3, default_replication_num=3'))`
4. `sql/test_spark_b31_native_order_by_duplicate_output_spark`（1 FAILED, failures=1）：
   `Element counts were not equal: First has 1, Second has 0:  'E: (1064, "Getting analyzing error. Detail message: Column \'k\' is ambiguous.")' / First has 0, Second has 1:  '30\t200' / '20\t100' / '10\t300'`；SQL：`select a as k, b as k from values (1, 30, 200), (2, 20, 100), (3, 10, 300) t(k, a, b) order by k;`
5. `sql/test_subquery` — `test_not_in`（3 FAILED, failures=1）：
   `AssertionError: '' != '2\t2\tNone\tNone\tNone\n1\t1\tNone\tNone\tNone'`（expected empty but got 2 rows）
6. `sql/test_union` — `test_union_all_with_topn`（3 FAILED, failures=1）：
   `E(E: (1064, 'Table replication num should be less than or equal to the number of available backends. You can change this default by setting the replication_num table properties. Current available backends: [11001], table=duplicate_table_with_null, replication_num=3, default_replication_num=3'))`
7. `sql/test_window_function` — `test_window_function_with_join`（25 FAILED, failures=2 之一）：
   `E(E: (1064, 'Getting analyzing error. Detail message: Table replication num should be less than of equal to the number of available BE nodes. You can change this default by setting the replication_num table properties. Current alive backend is [11001]..'))`
8. `sql/test_window_function` — `test_window_functions_with_hll_bitmap`（25 FAILED, failures=2 之二）：
   `E(E: (1064, 'Table replication num should be less than or equal to the number of available backends. You can change this default by setting the replication_num table properties. Current available backends: [11001], table=test_ignore_nulls_page_uv, replication_num=3, default_replication_num=3'))`

以上 8 例均按 N71“失败不要自己判断是否既有，贴给我归因”处理，等需求负责人归因；其中 5 例首行为 `replication_num=3 / default_replication_num=3` 建表报错，3 例为结果差异。

## 4. 四模式回放（N71 第 4 步）

`cycle.sh replay-check-all`（不加 `--update-expected`）→ `REPLAY-CHECK ALL: PASS`：
- s35：`CHECK passed=10343 oos=837 failed=0 stale=0 drift=0` `RESULT: PASS`
- s35a：`CHECK passed=1280 oos=0 failed=0 stale=0 drift=0` `RESULT: PASS`
- s42：`CHECK passed=1523 oos=0 failed=0 stale=0 drift=0` `RESULT: PASS`
- s42a：`CHECK passed=13914 oos=3847 failed=0 stale=0 drift=0` `RESULT: PASS`

## 5. harness 四组（N71 第 4 步）

均 `--tag b31reg`，并行按版本执行：
- `cycle.sh harness 3.5 false --tag b31reg`：rc=0，`RESULT: PASS`，`schema checks: 21 pass, 0 allowlisted, 0 fail`
- `cycle.sh harness 4.2 false --tag b31reg`：rc=0，`RESULT: PASS`，`schema checks: 21 pass, 0 allowlisted, 0 fail`
- `cycle.sh harness 3.5 true --tag b31reg`：rc=0，`RESULT: PASS`
- `cycle.sh harness 4.2 true --tag b31reg`：rc=0，`RESULT: PASS`

## 6. Iceberg 重跑失败完整栈（N71 补要求）

日志：hpdev:`/usr/local/devstack/tpcds-ab/cycle/fe-ut-b31reg-iceberg-rerun.log`（第 1585 行起）

```
java.io.IOException: Couldn't create folders null
	at com.starrocks.connector.iceberg.TableTestBase.newFolder(TableTestBase.java:343)
	at com.starrocks.connector.iceberg.TableTestBase.setupTable(TableTestBase.java:288)
	at java.base/jdk.internal.reflect.NativeMethodAccessorImpl.invoke0(Native Method)
	at java.base/jdk.internal.reflect.NativeMethodAccessorImpl.invoke(NativeMethodAccessorImpl.java:77)
	at java.base/jdk.internal.reflect.DelegatingMethodAccessorImpl.invoke(DelegatingMethodAccessorImpl.java:43)
	at java.base/java.lang.reflect.Method.invoke(Method.java:569)
	at org.junit.platform.commons.util.ReflectionUtils.invokeMethod(ReflectionUtils.java:725)
	at org.junit.jupiter.engine.execution.MethodInvocation.proceed(MethodInvocation.java:60)
	at org.junit.jupiter.engine.execution.InvocationInterceptorChain$ValidatingInvocation.proceed(InvocationInterceptorChain.java:131)
	at org.junit.jupiter.engine.extension.TimeoutInvocation.proceed(TimeoutInvocation.java:46)
	at org.junit.jupiter.engine.extension.TimeoutExtension.intercept(TimeoutExtension.java:149)
	at org.junit.jupiter.engine.extension.TimeoutExtension.interceptLifecycleMethod(TimeoutExtension.java:126)
	at org.junit.jupiter.engine.extension.TimeoutExtension.interceptBeforeEachMethod(TimeoutExtension.java:76)
	at org.junit.jupiter.engine.execution.ExecutableInvoker$ReflectiveInterceptorCall.lambda$ofVoidMethod$0(ExecutableInvoker.java:115)
	at org.junit.jupiter.engine.execution.ExecutableInvoker.lambda$invoke$0(ExecutableInvoker.java:105)
	at org.junit.jupiter.engine.execution.InvocationInterceptorChain$InterceptedInvocation.proceed(InvocationInterceptorChain.java:106)
	at org.junit.jupiter.engine.execution.InvocationInterceptorChain.proceed(InvocationInterceptorChain.java:64)
	at org.junit.jupiter.engine.execution.InvocationInterceptorChain.chainAndInvoke(InvocationInterceptorChain.java:45)
	at org.junit.jupiter.engine.execution.InvocationInterceptorChain.invoke(InvocationInterceptorChain.java:37)
	at org.junit.jupiter.engine.execution.ExecutableInvoker.invoke(ExecutableInvoker.java:104)
	at org.junit.jupiter.engine.execution.ExecutableInvoker.invoke(ExecutableInvoker.java:98)
	at org.junit.jupiter.engine.descriptor.ClassBasedTestDescriptor.invokeMethodInExtensionContext(ClassBasedTestDescriptor.java:506)
	at org.junit.jupiter.engine.descriptor.ClassBasedTestDescriptor.lambda$synthesizeBeforeEachMethodAdapter$21(ClassBasedTestDescriptor.java:491)
	at org.junit.jupiter.engine.descriptor.TestMethodTestDescriptor.lambda$invokeBeforeEachMethods$3(TestMethodTestDescriptor.java:171)
	at org.junit.jupiter.engine.descriptor.TestMethodTestDescriptor.lambda$invokeBeforeMethodsOrCallbacksUntilExceptionOccurs$6(TestMethodTestDescriptor.java:199)
	at org.junit.platform.engine.support.hierarchical.ThrowableCollector.execute(ThrowableCollector.java:73)
	at org.junit.jupiter.engine.descriptor.TestMethodTestDescriptor.invokeBeforeMethodsOrCallbacksUntilExceptionOccurs(TestMethodTestDescriptor.java:199)
	at org.junit.jupiter.engine.descriptor.TestMethodTestDescriptor.invokeBeforeEachMethods(TestMethodTestDescriptor.java:168)
	at org.junit.jupiter.engine.descriptor.TestMethodTestDescriptor.execute(TestMethodTestDescriptor.java:131)
	at org.junit.jupiter.engine.descriptor.TestMethodTestDescriptor.execute(TestMethodTestDescriptor.java:66)
	at org.junit.platform.engine.support.hierarchical.NodeTestTask.lambda$executeRecursively$6(NodeTestTask.java:151)
	at org.junit.platform.engine.support.hierarchical.ThrowableCollector.execute(ThrowableCollector.java:73)
	at org.junit.platform.engine.support.hierarchical.NodeTestTask.lambda$executeRecursively$8(NodeTestTask.java:141)
	at org.junit.platform.engine.support.hierarchical.Node.around(Node.java:137)
	at org.junit.platform.engine.support.hierarchical.NodeTestTask.lambda$executeRecursively$9(NodeTestTask.java:139)
	at org.junit.platform.engine.support.hierarchical.ThrowableCollector.execute(ThrowableCollector.java:73)
	at org.junit.platform.engine.support.hierarchical.NodeTestTask.executeRecursively(NodeTestTask.java:138)
	at org.junit.platform.engine.support.hierarchical.NodeTestTask.execute(NodeTestTask.java:95)
	at java.base/java.util.ArrayList.forEach(ArrayList.java:1511)
	at org.junit.platform.engine.support.hierarchical.SameThreadHierarchicalTestExecutorService.invokeAll(SameThreadHierarchicalTestExecutorService.java:41)
	at org.junit.platform.engine.support.hierarchical.NodeTestTask.lambda$executeRecursively$6(NodeTestTask.java:155)
	at org.junit.platform.engine.support.hierarchical.ThrowableCollector.execute(ThrowableCollector.java:73)
	at org.junit.platform.engine.support.hierarchical.NodeTestTask.lambda$executeRecursively$8(NodeTestTask.java:141)
	at org.junit.platform.engine.support.hierarchical.Node.around(Node.java:137)
	at org.junit.platform.engine.support.hierarchical.NodeTestTask.lambda$executeRecursively$9(NodeTestTask.java:139)
	at org.junit.platform.engine.support.hierarchical.ThrowableCollector.execute(ThrowableCollector.java:73)
	at org.junit.platform.engine.support.hierarchical.NodeTestTask.executeRecursively(NodeTestTask.java:138)
	at org.junit.platform.engine.support.hierarchical.NodeTestTask.execute(NodeTestTask.java:95)
	at java.base/java.util.ArrayList.forEach(ArrayList.java:1511)
	at org.junit.platform.engine.support.hierarchical.SameThreadHierarchicalTestExecutorService.invokeAll(SameThreadHierarchicalTestExecutorService.java:41)
	at org.junit.platform.engine.support.hierarchical.NodeTestTask.lambda$executeRecursively$6(NodeTestTask.java:155)
	at org.junit.platform.engine.support.hierarchical.ThrowableCollector.execute(ThrowableCollector.java:73)
	at org.junit.platform.engine.support.hierarchical.NodeTestTask.lambda$executeRecursively$8(NodeTestTask.java:141)
	at org.junit.platform.engine.support.hierarchical.Node.around(Node.java:137)
	at org.junit.platform.engine.support.hierarchical.NodeTestTask.lambda$executeRecursively$9(NodeTestTask.java:139)
	at org.junit.platform.engine.support.hierarchical.ThrowableCollector.execute(ThrowableCollector.java:73)
	at org.junit.platform.engine.support.hierarchical.NodeTestTask.executeRecursively(NodeTestTask.java:138)
	at org.junit.platform.engine.support.hierarchical.NodeTestTask.execute(NodeTestTask.java:95)
	at org.junit.platform.engine.support.hierarchical.SameThreadHierarchicalTestExecutorService.submit(SameThreadHierarchicalTestExecutorService.java:35)
	at org.junit.platform.engine.support.hierarchical.HierarchicalTestExecutor.execute(HierarchicalTestExecutor.java:57)
	at org.junit.platform.engine.support.hierarchical.HierarchicalTestEngine.execute(HierarchicalTestEngine.java:54)
	at org.junit.platform.launcher.core.EngineExecutionOrchestrator.execute(EngineExecutionOrchestrator.java:107)
	at org.junit.platform.launcher.core.EngineExecutionOrchestrator.execute(EngineExecutionOrchestrator.java:88)
	at org.junit.platform.launcher.core.EngineExecutionOrchestrator.lambda$execute$0(EngineExecutionOrchestrator.java:54)
	at org.junit.platform.launcher.core.EngineExecutionOrchestrator.withInterceptedStreams(EngineExecutionOrchestrator.java:67)
	at org.junit.platform.launcher.core.EngineExecutionOrchestrator.execute(EngineExecutionOrchestrator.java:52)
	at org.junit.platform.launcher.core.DefaultLauncher.execute(DefaultLauncher.java:114)
	at org.junit.platform.launcher.core.DefaultLauncher.execute(DefaultLauncher.java:86)
	at org.junit.platform.launcher.core.DefaultLauncherSession$DelegatingLauncher.execute(DefaultLauncherSession.java:86)
	at org.apache.maven.surefire.junitplatform.LazyLauncher.execute(LazyLauncher.java:56)
	at org.apache.maven.surefire.junitplatform.JUnitPlatformProvider.execute(JUnitPlatformProvider.java:184)
	at org.apache.maven.surefire.junitplatform.JUnitPlatformProvider.invokeAllTests(JUnitPlatformProvider.java:148)
	at org.apache.maven.surefire.junitplatform.JUnitPlatformProvider.invoke(JUnitPlatformProvider.java:120)
	at org.apache.maven.surefire.booter.ForkedBooter.runSuitesInProcess(ForkedBooter.java:385)
	at org.apache.maven.surefire.booter.ForkedBooter.execute(ForkedBooter.java:162)
	at org.apache.maven.surefire.booter.ForkedBooter.run(ForkedBooter.java:507)
	at org.apache.maven.surefire.booter.ForkedBooter.main(ForkedBooter.java:495)
```


## 7. TPC-DS run11（全量回归第二段，N76/N77）

- 配置：`RUN_NAME=run11`，版本组合 v0 / merge1 / v3；`COMMIT[v3]=17cf8ca6d4d`，`NAME/ART[v3]` 指向 `stage/b31reg`（`tpcds/config.sh` 已在需求负责人提交 `a547338555f` 中）。
- 准备：`run-all.sh ship` → `queries: 103 statements (expected 103)`；`gate-b31/d-check.sh` 两项 FAIL（`cluster is not stage/b31rc1`、`BASELINE v3 is not stage/b31rc1 (config.sh ART)`）为 b31rc1 写死预期，已由需求负责人 N77 判定可接受；其余实质检查均 ok（无单测/harness/回放/test/sql/其它 TPC-DS 在跑；stage/v0、stage/merge1 commit 与 MANIFEST 一致；数据完整、190G 可用、CPU 空闲 97%）。
- 运行：`run-all.sh all` 完成（exit 0），日志 `/home/app/workspaces/starrocks/b31-gate/tpcds-run11.log`。
- 制品（report.md 第 0 节）：v0 `19dcb0cfb24`（fe-core `908ccdbac392a5a5`，BE `4e0f59b9e6944d7d`）；merge1 `9c0ebc018b0`（fe-core `a925a70fde97a513`，BE `86d5e54f5a897416`）；v3 `17cf8ca6d4d` / stage/b31reg（fe-core `cffc5cf65de4217e`，BE `c970b3e30e4726ec`）。
- 结果（report.md 门禁结论）：**`GATE: PASS`**
  - native：版本间 DIFF = 0；总耗时比 v3/v0 = 0.9893、v3/merge1 = 1.0016；门禁通过；较慢且超出噪声 0 条
  - legacy：版本间 DIFF = 0；v3/merge1 = 0.9938；门禁通过；较慢且超出噪声 0 条
  - ansi：版本间 DIFF = 0（q84 两侧都报错）；v3/merge1 = 0.9962（不含报错 q84）；门禁通过；较慢且超出噪声 0 条
- 与真 Spark 结果对比（report.md 第 4 节）：legacy merge1/v3 均一致 93、容差 10、DIFF 0、报错 0；ansi merge1/v3 均一致 92、容差 10、DIFF 0、两侧都报错 1（q84）。
- `variants.md`：5 个计划变体 × native/legacy/ansi 共 15 行 DIFF 全 0，`门禁: DIFF = 0 (通过)`。
- restore：`IDENTICAL: all 556 fe/lib files and starrocks_be match the sha256 manifest of v3 (第 31 批发布候选之后(原生修复 P31-89..97,HEAD 17cf8ca6d4d,stage/b31reg)) taken before the run; FE_CORE cffc5cf65de4217e BE c970b3e30e4726ec`，`cluster alive`。
- 未运行 `gate-b31/z-final.sh`（按 N76 要求：它按 b31rc1 检查集群，会误报）。

report.md 全文（`/usr/local/devstack/tpcds-ab/run11/report.md`）：

```
# TPC-DS SF100 对比报告 (hpdev,单 BE)

## 0 制品与数据

### 制品(sha256 前 16 位)

| 版本 | 提交 | fe-core | fe-parser | BE | fe/lib 文件数 |
|---|---|---|---|---|---|
| v0 | 初版 19dcb0cfb24 | 908ccdbac392a5a5 | 28e606179e3c8080 | 4e0f59b9e6944d7d | 555 |
| merge1 | 上一发布版 9c0ebc018b0(od-4.1-spark-internal-20261204,stage/merge1) | a925a70fde97a513 | 2efda6bc24e53ba7 | 86d5e54f5a897416 | 556 |
| v3 | 第 31 批发布候选之后(原生修复 P31-89..97,HEAD 17cf8ca6d4d,stage/b31reg) | cffc5cf65de4217e | e2246939a49232bc | c970b3e30e4726ec | 556 |

### 数据行数(规范值 = StarRocks = Parquet;03-data.sh 逐表核对后才删原始文本)

| 表 | 规范行数 | Parquet 行数 |
|---|---|---|
| call_center | 30 | 30 |
| catalog_page | 20400 | 20400 |
| catalog_returns | 14404374 | 14404374 |
| catalog_sales | 143997065 | 143997065 |
| customer | 2000000 | 2000000 |
| customer_address | 1000000 | 1000000 |
| customer_demographics | 1920800 | 1920800 |
| date_dim | 73049 | 73049 |
| household_demographics | 7200 | 7200 |
| income_band | 20 | 20 |
| inventory | 399330000 | 399330000 |
| item | 204000 | 204000 |
| promotion | 1000 | 1000 |
| reason | 55 | 55 |
| ship_mode | 20 | 20 |
| store | 402 | 402 |
| store_returns | 28795080 | 28795080 |
| store_sales | 287997024 | 287997024 |
| time_dim | 86400 | 86400 |
| warehouse | 15 | 15 |
| web_page | 2040 | 2040 |
| web_returns | 7197670 | 7197670 |
| web_sales | 72001237 | 72001237 |
| web_site | 24 | 24 |

### 比较规则

```
Result-set comparison shared by 07-report.py. A result file holds the rows as the mysql client (-N --batch) or
spark-ref.scala wrote them: tab separated, NULL spelled NULL, \\t \\n \\\\ escaped.

Normalisation (written into the report):
  - a field equal to NULL or \\N is the NULL value (the spelling of NULL does not matter);
  - trailing spaces of a field are removed (CHAR(n) padding);
  - the rows are compared as a multiset (sorted): the order of rows is not compared;
  - a field that reads as a number (integer, decimal, scientific) is compared as a number with a relative tolerance of
    NUM_TOL (config.sh, 1e-9: |a-b| <= NUM_TOL * max(1,|a|,|b|)), so 5 = 5.00 = 5.0E0 and double sums that differ in the last bits are equal;
    every other field is compared as text.
Categories: same (identical after NULL/space normalisation), tol (equal only through the numeric rule), DIFF.
```

## 1 StarRocks 原生方言(103 条 query*.sql)

| 版本 | 提交 | 计时轮数 |
|---|---|---|
| v0 | 初版 19dcb0cfb24 | 4 |
| merge1 | 上一发布版 9c0ebc018b0(od-4.1-spark-internal-20261204,stage/merge1) | 4 |
| v3 | 第 31 批发布候选之后(原生修复 P31-89..97,HEAD 17cf8ca6d4d,stage/b31reg) | 4 |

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
| v0 | 70.3 | 70.1, 70.4, 70.7, 70.7 |
| merge1 | 69.5 | 68.9, 70.0, 70.2, 70.5 |
| v3 | 69.6 | 69.4, 69.5, 69.9, 69.9 |

- v3/v0 = 0.9893
- v3/merge1 = 1.0016
- merge1/v0 = 0.9877
- 门禁:v3/其他版本 均 <= 1.02

#### 标记:较慢且超出噪声 (0)(比值 > 1.05,中位数差 > 0.2s,两版各轮不重叠)

| 语句 | 较慢版本 | 对比版本 | 较慢中位数 (s) | 较快中位数 (s) | 比值 |
|---|---|---|---|---|---|

#### 1.3 每条语句(中位数秒)

| 语句 | v0 | merge1 | v3 | v3/v0 | v3/merge1 |
|---|---|---|---|---|---|
| query01 | 0.40 | 0.39 | 0.40 | 1.008 | 1.023 |
| query02 | 0.34 | 0.36 | 0.35 | 1.037 | 0.993 |
| query03 | 0.14 | 0.14 | 0.13 | 0.978 | 0.974 |
| query04 | 2.44 | 2.35 | 2.39 | 0.977 | 1.016 |
| query05 | 0.41 | 0.40 | 0.44 | 1.068 | 1.101 |
| query06 | 0.27 | 0.27 | 0.28 | 1.058 | 1.050 |
| query07 | 0.31 | 0.35 | 0.37 | 1.177 | 1.045 |
| query08 | 0.24 | 0.23 | 0.23 | 0.989 | 0.994 |
| query09 | 0.71 | 0.67 | 0.69 | 0.970 | 1.033 |
| query10 | 0.34 | 0.33 | 0.35 | 1.015 | 1.046 |
| query11 | 1.46 | 1.44 | 1.50 | 1.024 | 1.037 |
| query12 | 0.17 | 0.17 | 0.17 | 1.009 | 1.045 |
| query13 | 0.33 | 0.33 | 0.35 | 1.045 | 1.064 |
| query15 | 0.23 | 0.23 | 0.24 | 1.039 | 1.032 |
| query16 | 0.42 | 0.42 | 0.44 | 1.050 | 1.061 |
| query17 | 0.56 | 0.57 | 0.56 | 1.001 | 0.990 |
| query18 | 0.39 | 0.38 | 0.38 | 0.984 | 0.988 |
| query19 | 0.26 | 0.26 | 0.26 | 0.983 | 1.016 |
| query20 | 0.19 | 0.20 | 0.20 | 1.040 | 1.000 |
| query21 | 0.15 | 0.15 | 0.15 | 0.974 | 0.983 |
| query22 | 5.03 | 5.17 | 5.12 | 1.018 | 0.991 |
| query25 | 0.52 | 0.49 | 0.50 | 0.968 | 1.019 |
| query26 | 0.29 | 0.25 | 0.25 | 0.873 | 0.988 |
| query27 | 0.29 | 0.28 | 0.30 | 1.028 | 1.066 |
| query28 | 0.69 | 0.68 | 0.68 | 0.984 | 1.004 |
| query29 | 0.57 | 0.55 | 0.54 | 0.948 | 0.995 |
| query30 | 0.29 | 0.27 | 0.28 | 0.961 | 1.033 |
| query31 | 0.60 | 0.60 | 0.60 | 0.992 | 0.995 |
| query32 | 0.22 | 0.22 | 0.21 | 0.979 | 0.975 |
| query33 | 0.34 | 0.35 | 0.35 | 1.012 | 1.006 |
| query34 | 0.36 | 0.36 | 0.35 | 0.967 | 0.975 |
| query35 | 0.43 | 0.44 | 0.42 | 0.987 | 0.965 |
| query36 | 0.28 | 0.28 | 0.28 | 0.979 | 0.989 |
| query37 | 0.29 | 0.28 | 0.28 | 0.981 | 1.002 |
| query38 | 0.67 | 0.65 | 0.64 | 0.959 | 0.993 |
| query40 | 0.24 | 0.23 | 0.23 | 0.932 | 1.002 |
| query41 | 0.10 | 0.10 | 0.10 | 0.985 | 0.971 |
| query42 | 0.18 | 0.18 | 0.18 | 0.994 | 1.003 |
| query43 | 0.40 | 0.41 | 0.40 | 0.986 | 0.976 |
| query44 | 0.28 | 0.27 | 0.26 | 0.928 | 0.964 |
| query45 | 0.23 | 0.22 | 0.21 | 0.910 | 0.960 |
| query46 | 0.33 | 0.32 | 0.32 | 0.979 | 1.017 |
| query47 | 0.91 | 0.90 | 0.89 | 0.987 | 0.998 |
| query48 | 0.34 | 0.34 | 0.34 | 1.001 | 1.001 |
| query49 | 0.46 | 0.43 | 0.44 | 0.952 | 1.016 |
| query50 | 0.32 | 0.31 | 0.31 | 0.978 | 1.006 |
| query51 | 1.41 | 1.39 | 1.40 | 0.988 | 1.005 |
| query52 | 0.19 | 0.20 | 0.19 | 1.008 | 0.974 |
| query53 | 0.19 | 0.19 | 0.19 | 0.964 | 0.977 |
| query54 | 0.33 | 0.33 | 0.32 | 0.988 | 0.988 |
| query55 | 0.19 | 0.18 | 0.18 | 0.981 | 0.986 |
| query56 | 0.32 | 0.31 | 0.32 | 0.988 | 1.010 |
| query57 | 0.65 | 0.64 | 0.63 | 0.971 | 0.988 |
| query58 | 0.31 | 0.31 | 0.30 | 0.968 | 0.977 |
| query59 | 1.62 | 1.61 | 1.62 | 1.001 | 1.007 |
| query60 | 0.35 | 0.34 | 0.34 | 0.970 | 0.999 |
| query61 | 0.41 | 0.37 | 0.39 | 0.957 | 1.053 |
| query62 | 0.23 | 0.22 | 0.22 | 0.967 | 0.987 |
| query63 | 0.20 | 0.18 | 0.18 | 0.938 | 1.008 |
| query64 | 0.60 | 0.57 | 0.56 | 0.933 | 0.977 |
| query65 | 1.00 | 0.99 | 1.00 | 0.999 | 1.014 |
| query66 | 0.40 | 0.36 | 0.38 | 0.948 | 1.058 |
| query67 | 5.87 | 5.82 | 5.83 | 0.993 | 1.002 |
| query68 | 0.42 | 0.38 | 0.38 | 0.904 | 0.980 |
| query69 | 0.33 | 0.31 | 0.32 | 0.974 | 1.008 |
| query70 | 0.74 | 0.74 | 0.72 | 0.970 | 0.978 |
| query71 | 1.34 | 1.33 | 1.35 | 1.012 | 1.018 |
| query72 | 1.21 | 1.18 | 1.19 | 0.990 | 1.012 |
| query73 | 0.24 | 0.24 | 0.23 | 0.975 | 0.977 |
| query74 | 1.32 | 1.32 | 1.31 | 0.992 | 0.998 |
| query75 | 1.26 | 1.28 | 1.21 | 0.966 | 0.946 |
| query76 | 0.27 | 0.28 | 0.27 | 0.994 | 0.976 |
| query77 | 0.46 | 0.48 | 0.46 | 1.002 | 0.957 |
| query78 | 2.04 | 2.06 | 2.06 | 1.009 | 1.001 |
| query79 | 0.49 | 0.48 | 0.47 | 0.977 | 0.980 |
| query80 | 0.60 | 0.64 | 0.60 | 0.988 | 0.938 |
| query81 | 0.32 | 0.31 | 0.30 | 0.962 | 0.993 |
| query82 | 0.24 | 0.23 | 0.24 | 1.013 | 1.036 |
| query83 | 0.21 | 0.20 | 0.20 | 0.986 | 0.995 |
| query84 | 0.19 | 0.18 | 0.18 | 0.949 | 0.981 |
| query85 | 0.41 | 0.40 | 0.39 | 0.959 | 0.968 |
| query86 | 0.20 | 0.20 | 0.19 | 0.965 | 0.957 |
| query87 | 0.68 | 0.68 | 0.69 | 1.021 | 1.014 |
| query88 | 0.85 | 0.85 | 0.85 | 0.999 | 0.998 |
| query89 | 0.27 | 0.28 | 0.28 | 1.007 | 0.995 |
| query90 | 0.18 | 0.17 | 0.18 | 1.000 | 1.035 |
| query91 | 0.16 | 0.16 | 0.16 | 0.988 | 0.991 |
| query92 | 0.18 | 0.18 | 0.18 | 0.997 | 0.997 |
| query93 | 0.25 | 0.25 | 0.25 | 1.010 | 0.990 |
| query94 | 0.29 | 0.28 | 0.28 | 0.968 | 0.979 |
| query95 | 0.87 | 0.81 | 0.91 | 1.042 | 1.117 |
| query96 | 0.21 | 0.21 | 0.21 | 0.998 | 0.977 |
| query97 | 0.93 | 0.93 | 0.94 | 1.017 | 1.016 |
| query98 | 0.91 | 0.92 | 0.92 | 1.003 | 0.998 |
| query99 | 0.31 | 0.30 | 0.31 | 1.002 | 1.025 |
| query14-1 | 1.31 | 1.32 | 1.33 | 1.014 | 1.013 |
| query14-2 | 1.19 | 1.20 | 1.19 | 0.999 | 0.992 |
| query23-1 | 4.54 | 4.37 | 4.39 | 0.968 | 1.005 |
| query23-2 | 4.54 | 4.47 | 4.35 | 0.957 | 0.974 |
| query24-1 | 0.38 | 0.35 | 0.37 | 0.967 | 1.038 |
| query24-2 | 0.34 | 0.33 | 0.33 | 0.991 | 1.003 |
| query39-1 | 0.61 | 0.60 | 0.59 | 0.975 | 0.997 |
| query39-2 | 0.35 | 0.34 | 0.34 | 0.976 | 0.999 |

## 2 Spark 方言 legacy(sql_dialect='spark'; spark_version='3.5'; spark_ansi_enabled=false;; spark-sql-perf 103 条)

| 版本 | 提交 | 计时轮数 |
|---|---|---|
| merge1 | 上一发布版 9c0ebc018b0(od-4.1-spark-internal-20261204,stage/merge1) | 4 |
| v3 | 第 31 批发布候选之后(原生修复 P31-89..97,HEAD 17cf8ca6d4d,stage/b31reg) | 4 |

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
| merge1 | 73.6 | 73.4, 73.5, 73.9, 74.9 |
| v3 | 73.1 | 72.9, 73.1, 73.6, 73.8 |

- v3/merge1 = 0.9938
- 门禁:v3/其他版本 均 <= 1.02

#### 标记:较慢且超出噪声 (0)(比值 > 1.05,中位数差 > 0.2s,两版各轮不重叠)

| 语句 | 较慢版本 | 对比版本 | 较慢中位数 (s) | 较快中位数 (s) | 比值 |
|---|---|---|---|---|---|

#### 2.3 每条语句(中位数秒)

| 语句 | merge1 | v3 | v3/merge1 |
|---|---|---|---|
| q1 | 0.41 | 0.41 | 1.005 |
| q2 | 0.36 | 0.36 | 1.011 |
| q3 | 0.14 | 0.14 | 0.989 |
| q4 | 2.76 | 2.73 | 0.990 |
| q5 | 0.42 | 0.42 | 0.992 |
| q6 | 0.27 | 0.27 | 0.983 |
| q7 | 0.28 | 0.28 | 1.015 |
| q8 | 0.24 | 0.25 | 1.031 |
| q9 | 0.71 | 0.71 | 1.008 |
| q10 | 0.33 | 0.35 | 1.055 |
| q11 | 1.57 | 1.57 | 1.004 |
| q12 | 0.16 | 0.16 | 1.000 |
| q13 | 0.35 | 0.35 | 1.007 |
| q15 | 0.24 | 0.24 | 0.998 |
| q16 | 0.38 | 0.38 | 0.979 |
| q17 | 0.50 | 0.50 | 0.999 |
| q18 | 0.39 | 0.40 | 1.015 |
| q19 | 0.26 | 0.26 | 0.998 |
| q20 | 0.19 | 0.19 | 1.005 |
| q21 | 0.15 | 0.15 | 1.003 |
| q22 | 5.20 | 5.13 | 0.986 |
| q25 | 0.50 | 0.50 | 0.984 |
| q26 | 0.24 | 0.25 | 1.006 |
| q27 | 0.31 | 0.31 | 1.007 |
| q28 | 0.66 | 0.66 | 0.995 |
| q29 | 0.53 | 0.54 | 1.020 |
| q30 | 0.28 | 0.28 | 1.007 |
| q31 | 0.59 | 0.60 | 1.012 |
| q32 | 0.21 | 0.21 | 0.993 |
| q33 | 0.35 | 0.34 | 0.994 |
| q34 | 0.28 | 0.29 | 1.035 |
| q35 | 0.43 | 0.44 | 1.010 |
| q36 | 0.29 | 0.28 | 0.983 |
| q37 | 0.28 | 0.28 | 0.987 |
| q38 | 0.65 | 0.65 | 0.998 |
| q40 | 0.28 | 0.27 | 0.993 |
| q41 | 0.10 | 0.11 | 1.052 |
| q42 | 0.19 | 0.19 | 1.030 |
| q43 | 0.42 | 0.41 | 0.988 |
| q44 | 0.28 | 0.26 | 0.925 |
| q45 | 0.23 | 0.23 | 1.022 |
| q46 | 0.35 | 0.33 | 0.954 |
| q47 | 0.94 | 0.93 | 0.998 |
| q48 | 0.35 | 0.35 | 1.003 |
| q49 | 0.51 | 0.50 | 0.973 |
| q50 | 0.33 | 0.32 | 0.977 |
| q51 | 1.44 | 1.44 | 1.002 |
| q52 | 0.20 | 0.20 | 1.000 |
| q53 | 0.20 | 0.20 | 1.015 |
| q54 | 0.36 | 0.34 | 0.959 |
| q55 | 0.18 | 0.19 | 1.016 |
| q56 | 0.33 | 0.32 | 0.979 |
| q57 | 0.66 | 0.66 | 0.998 |
| q58 | 0.31 | 0.31 | 1.008 |
| q59 | 1.64 | 1.62 | 0.983 |
| q60 | 0.35 | 0.33 | 0.961 |
| q61 | 0.40 | 0.36 | 0.903 |
| q62 | 0.22 | 0.22 | 1.021 |
| q63 | 0.19 | 0.19 | 0.987 |
| q64 | 0.60 | 0.59 | 0.979 |
| q65 | 1.02 | 1.04 | 1.011 |
| q66 | 0.41 | 0.38 | 0.937 |
| q67 | 5.85 | 5.84 | 0.997 |
| q68 | 0.37 | 0.37 | 0.995 |
| q69 | 0.32 | 0.33 | 1.019 |
| q70 | 0.71 | 0.73 | 1.027 |
| q71 | 1.32 | 1.34 | 1.016 |
| q72 | 1.23 | 1.20 | 0.978 |
| q73 | 0.23 | 0.23 | 0.998 |
| q74 | 1.30 | 1.33 | 1.018 |
| q75 | 1.25 | 1.31 | 1.054 |
| q76 | 0.27 | 0.26 | 0.963 |
| q77 | 0.46 | 0.47 | 1.005 |
| q78 | 2.15 | 2.13 | 0.987 |
| q79 | 0.47 | 0.47 | 0.997 |
| q80 | 0.58 | 0.57 | 0.985 |
| q81 | 0.31 | 0.31 | 1.008 |
| q82 | 0.23 | 0.23 | 0.996 |
| q83 | 0.20 | 0.20 | 0.998 |
| q84 | 0.17 | 0.17 | 0.994 |
| q85 | 0.40 | 0.39 | 0.954 |
| q86 | 0.19 | 0.20 | 1.023 |
| q87 | 0.69 | 0.68 | 0.990 |
| q88 | 0.85 | 0.83 | 0.986 |
| q89 | 0.27 | 0.28 | 1.027 |
| q90 | 0.17 | 0.18 | 1.029 |
| q91 | 0.17 | 0.16 | 0.982 |
| q92 | 0.18 | 0.18 | 1.006 |
| q93 | 0.24 | 0.25 | 1.022 |
| q94 | 0.28 | 0.29 | 1.011 |
| q95 | 0.91 | 0.81 | 0.891 |
| q96 | 0.21 | 0.21 | 1.000 |
| q97 | 0.99 | 1.01 | 1.016 |
| q98 | 0.87 | 0.86 | 0.991 |
| q99 | 0.30 | 0.30 | 1.003 |
| q14a | 1.43 | 1.43 | 0.996 |
| q14b | 1.34 | 1.34 | 0.996 |
| q23a | 4.70 | 4.61 | 0.980 |
| q23b | 4.71 | 4.60 | 0.976 |
| q24a | 1.53 | 1.53 | 0.997 |
| q24b | 1.36 | 1.42 | 1.039 |
| q39a | 0.60 | 0.59 | 0.978 |
| q39b | 0.34 | 0.33 | 0.993 |

## 3 Spark 方言 ansi(sql_dialect='spark'; spark_version='4.2'; spark_ansi_enabled=true;; spark-sql-perf 103 条)

| 版本 | 提交 | 计时轮数 |
|---|---|---|
| merge1 | 上一发布版 9c0ebc018b0(od-4.1-spark-internal-20261204,stage/merge1) | 4 |
| v3 | 第 31 批发布候选之后(原生修复 P31-89..97,HEAD 17cf8ca6d4d,stage/b31reg) | 4 |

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
| merge1 | 73.7 | 72.2, 74.0, 74.8, 75.0 |
| v3 | 73.4 | 72.5, 73.3, 73.9, 74.6 |

- v3/merge1 = 0.9962
- 门禁:v3/其他版本 均 <= 1.02

报错的语句(q84)在失败前也耗时(内存超限等);去掉它们后的总耗时(s):merge1 73.6, v3 73.3;比值 v3/merge1 = 0.9962

#### 标记:较慢且超出噪声 (0)(比值 > 1.05,中位数差 > 0.2s,两版各轮不重叠)

| 语句 | 较慢版本 | 对比版本 | 较慢中位数 (s) | 较快中位数 (s) | 比值 |
|---|---|---|---|---|---|

#### 3.3 每条语句(中位数秒)

| 语句 | merge1 | v3 | v3/merge1 |
|---|---|---|---|
| q1 | 0.41 | 0.41 | 0.994 |
| q2 | 0.36 | 0.36 | 0.994 |
| q3 | 0.14 | 0.14 | 0.979 |
| q4 | 2.81 | 2.78 | 0.989 |
| q5 | 0.39 | 0.39 | 1.009 |
| q6 | 0.27 | 0.26 | 0.976 |
| q7 | 0.29 | 0.31 | 1.070 |
| q8 | 0.24 | 0.24 | 0.996 |
| q9 | 0.74 | 0.73 | 0.985 |
| q10 | 0.34 | 0.34 | 0.996 |
| q11 | 1.52 | 1.52 | 0.997 |
| q12 | 0.16 | 0.16 | 1.009 |
| q13 | 0.34 | 0.34 | 0.993 |
| q15 | 0.23 | 0.23 | 0.989 |
| q16 | 0.40 | 0.41 | 1.018 |
| q17 | 0.50 | 0.50 | 0.989 |
| q18 | 0.39 | 0.38 | 0.975 |
| q19 | 0.26 | 0.25 | 0.973 |
| q20 | 0.19 | 0.19 | 0.987 |
| q21 | 0.16 | 0.16 | 0.978 |
| q22 | 5.35 | 5.32 | 0.994 |
| q25 | 0.49 | 0.50 | 1.015 |
| q26 | 0.25 | 0.25 | 1.002 |
| q27 | 0.31 | 0.31 | 0.995 |
| q28 | 0.67 | 0.67 | 0.993 |
| q29 | 0.55 | 0.53 | 0.957 |
| q30 | 0.28 | 0.28 | 0.993 |
| q31 | 0.59 | 0.59 | 0.985 |
| q32 | 0.21 | 0.21 | 1.019 |
| q33 | 0.34 | 0.34 | 1.010 |
| q34 | 0.29 | 0.29 | 0.993 |
| q35 | 0.44 | 0.43 | 0.975 |
| q36 | 0.28 | 0.27 | 0.991 |
| q37 | 0.27 | 0.28 | 1.024 |
| q38 | 0.65 | 0.64 | 0.995 |
| q40 | 0.27 | 0.27 | 0.973 |
| q41 | 0.12 | 0.11 | 0.952 |
| q42 | 0.19 | 0.19 | 0.989 |
| q43 | 0.41 | 0.41 | 1.011 |
| q44 | 0.26 | 0.27 | 1.008 |
| q45 | 0.22 | 0.23 | 1.050 |
| q46 | 0.34 | 0.33 | 0.964 |
| q47 | 0.91 | 0.93 | 1.020 |
| q48 | 0.35 | 0.36 | 1.004 |
| q49 | 0.50 | 0.48 | 0.967 |
| q50 | 0.33 | 0.32 | 0.986 |
| q51 | 1.43 | 1.43 | 1.002 |
| q52 | 0.19 | 0.19 | 1.005 |
| q53 | 0.20 | 0.20 | 0.992 |
| q54 | 0.34 | 0.34 | 0.990 |
| q55 | 0.19 | 0.18 | 0.973 |
| q56 | 0.33 | 0.33 | 1.005 |
| q57 | 0.65 | 0.65 | 0.993 |
| q58 | 0.32 | 0.31 | 0.965 |
| q59 | 1.63 | 1.64 | 1.004 |
| q60 | 0.33 | 0.34 | 1.011 |
| q61 | 0.37 | 0.38 | 1.020 |
| q62 | 0.22 | 0.22 | 1.014 |
| q63 | 0.19 | 0.19 | 1.008 |
| q64 | 0.57 | 0.57 | 1.011 |
| q65 | 1.03 | 1.02 | 0.987 |
| q66 | 0.43 | 0.40 | 0.942 |
| q67 | 5.90 | 5.86 | 0.993 |
| q68 | 0.37 | 0.38 | 1.024 |
| q69 | 0.32 | 0.33 | 1.012 |
| q70 | 0.74 | 0.73 | 0.991 |
| q71 | 1.35 | 1.32 | 0.983 |
| q72 | 1.21 | 1.23 | 1.016 |
| q73 | 0.23 | 0.23 | 1.000 |
| q74 | 1.31 | 1.30 | 0.989 |
| q75 | 1.29 | 1.30 | 1.009 |
| q76 | 0.27 | 0.27 | 0.996 |
| q77 | 0.46 | 0.47 | 1.000 |
| q78 | 2.47 | 2.51 | 1.016 |
| q79 | 0.48 | 0.49 | 1.021 |
| q80 | 0.58 | 0.58 | 1.004 |
| q81 | 0.31 | 0.31 | 0.992 |
| q82 | 0.23 | 0.24 | 1.024 |
| q83 | 0.21 | 0.21 | 1.000 |
| q84 | 0.06 | 0.06 | 1.016 |
| q85 | 0.40 | 0.39 | 0.963 |
| q86 | 0.19 | 0.20 | 1.018 |
| q87 | 0.68 | 0.67 | 0.987 |
| q88 | 0.86 | 0.86 | 1.005 |
| q89 | 0.28 | 0.28 | 0.998 |
| q90 | 0.18 | 0.18 | 0.984 |
| q91 | 0.17 | 0.17 | 0.968 |
| q92 | 0.18 | 0.18 | 1.011 |
| q93 | 0.25 | 0.26 | 1.024 |
| q94 | 0.28 | 0.29 | 1.048 |
| q95 | 0.86 | 0.95 | 1.103 |
| q96 | 0.21 | 0.21 | 1.019 |
| q97 | 0.60 | 0.59 | 0.985 |
| q98 | 0.87 | 0.88 | 1.014 |
| q99 | 0.32 | 0.32 | 0.998 |
| q14a | 1.42 | 1.42 | 1.001 |
| q14b | 1.31 | 1.30 | 0.995 |
| q23a | 4.70 | 4.63 | 0.986 |
| q23b | 4.65 | 4.56 | 0.981 |
| q24a | 1.58 | 1.69 | 1.071 |
| q24b | 1.49 | 1.35 | 0.903 |
| q39a | 0.60 | 0.59 | 0.983 |
| q39b | 0.34 | 0.34 | 0.980 |

## 4 与真 Spark 的结果对比(只比结果)

数据:同一份文本转成的 Parquet;Spark local 模式,空 SPARK_CONF_DIR。类别:一致 = same,相等 = tol(只在数值容差规则下相等),不一致 = DIFF,报错 = 任一侧报错。

| StarRocks 模式 | 对照 | 版本 | 一致 | 相等(容差内) | 不一致 | 报错(Spark 侧) | 报错(StarRocks 侧) | 两侧都报错 |
|---|---|---|---|---|---|---|---|---|
| legacy | Spark 3.5.2 (spark.sql.ansi.enabled=false) | merge1 | 93 | 10 | 0 | 0 | 0 | 0 |
| legacy | Spark 3.5.2 (spark.sql.ansi.enabled=false) | v3 | 93 | 10 | 0 | 0 | 0 | 0 |
| ansi | Spark 4.2.0 (spark.sql.ansi.enabled=true) | merge1 | 92 | 10 | 0 | 0 | 0 | 1 |
| ansi | Spark 4.2.0 (spark.sql.ansi.enabled=true) | v3 | 92 | 10 | 0 | 0 | 0 | 1 |

### legacy / merge1:不一致与报错明细 (0)

| 语句 | 类别 | 说明 |
|---|---|---|

### legacy / v3:不一致与报错明细 (0)

| 语句 | 类别 | 说明 |
|---|---|---|

### ansi / merge1:不一致与报错明细 (1)

| 语句 | 类别 | 说明 |
|---|---|---|
| q84 | 两侧都报错 | Spark: ERR ExtendedAnalysisException: [DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE] Cannot resolve "(coalesce(c_ / SR: ERR ERROR 1064 (HY000) at line 1: Getting analyzing error. Detail message: [DATATYPE_MISMATCH.BINARY |

### ansi / v3:不一致与报错明细 (1)

| 语句 | 类别 | 说明 |
|---|---|---|
| q84 | 两侧都报错 | Spark: ERR ExtendedAnalysisException: [DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE] Cannot resolve "(coalesce(c_ / SR: ERR ERROR 1064 (HY000) at line 1: Getting analyzing error. Detail message: [DATATYPE_MISMATCH.BINARY |

## 门禁结论

- native: 版本间 DIFF = 0;总耗时比 v3/v0 = 0.9893, v3/merge1 = 1.0016;门禁 通过
- legacy: 版本间 DIFF = 0;总耗时比 v3/merge1 = 0.9938;门禁 通过
- ansi: 版本间 DIFF = 0;总耗时比 v3/merge1 = 0.9962(不含报错的 q84);门禁 通过


GATE: PASS
```

## 8. 未跑项与原因

- BE 单测：N71 说明 BE 代码本批未改，不跑。
- TPC-DS 集群结果对照：已在全量回归第二段（N76/N77，run11）完成，见第 7 节。
- `fe-core` jar 中 `SparkJoinConditionSubqueries.class` 核对：N71 说明由需求负责人核对，实施会话未处理。
- 6 个 test/sql 失败目录与 Iceberg 重跑红：按 N71 要求未改代码、未回退，等待需求负责人归因。

## 9. 结论与待归因

- 绿：FE sql 段 7441 用例、replay-check-all 四模式、harness 四组、ProcProfileCollectorTest 重跑。
- 红/待归因：
  - `IcebergPartitionUtilsTest.testNormalizeTimePartitionName`：connector 段 1 Error，单跑仍红（完整栈见第 6 节）。
  - `ProcProfileCollectorTest.runAfterCatalogReady`：rest 段 1 Failure，单跑绿（偶发）。
  - test/sql 6 目录 8 用例（见第 3.2 节）。
- 全部失败已原样记录，未判断是否既有、未修改代码、未 push。

## 10. 需求负责人归因结论（2026-12-22，覆盖第 8、9 节的"待归因"）

结论:全量回归未发现本批引入的回归。

| 项 | 归因 | 依据 |
|---|---|---|
| `IcebergPartitionUtilsTest.testNormalizeTimePartitionName` | 环境问题（临时目录创建失败 `Couldn't create folders null`） | N71 |
| `ProcProfileCollectorTest.runAfterCatalogReady` | 偶发 | 单独重跑绿 |
| `test_join_using_comprehensive` | P31-93 修复后上游 R 记录的报错变为正确结果，已重录 | N72、N73 |
| `test_subquery/test_not_in` | 上游 R 本身有误，基线 `b31fix11b` 结果相同，已重录 | N72、N73 |
| `test_spark_b31_native_order_by_duplicate_output_spark` | P31-97 后 R 过期，已改 T 并重录 | N72 |
| 其余 5 例（`test_recursive_cte`、`test_lazy_materialize`、`test_union_all_with_topn`、`test_window_function` 两例） | 环境限制（`default_replication_num=3`，共享集群只有 1 个 BE） | `test_lazy_materialize` 基线同样失败；其余 4 例只有同类佐证，**未单独验证** |

补充核对:

- 部署的 `fe-core-4.1.jar`（sha256 前 16 位 `cffc5cf65de4217e`）中没有 `SparkJoinConditionSubqueries` 的类。
- `17cf8ca6d4d` 之后 `fe/`、`be/`、`gensrc/` 只改了一个测试文件（`JoinUsingQualifiedNameTest`，+5 行，撤改后红已验证），回归结果对当前 HEAD 有效。
- 未验证:上述 4 例的 `replication_num` 环境限制（要验证需临时改共享 FE 配置，未获同意）；BE 单测未跑（本批 BE 未改）。
