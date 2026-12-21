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

## 7. 未跑项与原因

- BE 单测：N71 说明 BE 代码本批未改，不跑。
- TPC-DS 集群结果对照：属全量回归第二段（N72），等待需求负责人在 notes 中另发。
- `fe-core` jar 中 `SparkJoinConditionSubqueries.class` 核对：N71 说明由需求负责人核对，实施会话未处理。
- 6 个 test/sql 失败目录与 Iceberg 重跑红：按 N71 要求未改代码、未回退，等待需求负责人归因。

## 8. 结论与待归因

- 绿：FE sql 段 7441 用例、replay-check-all 四模式、harness 四组、ProcProfileCollectorTest 重跑。
- 红/待归因：
  - `IcebergPartitionUtilsTest.testNormalizeTimePartitionName`：connector 段 1 Error，单跑仍红（完整栈见第 6 节）。
  - `ProcProfileCollectorTest.runAfterCatalogReady`：rest 段 1 Failure，单跑绿（偶发）。
  - test/sql 6 目录 8 用例（见第 3.2 节）。
- 全部失败已原样记录，未判断是否既有、未修改代码、未 push。
