# 第 5b 批审查 r1(2026-11-18 07:30,需求负责人)

结论:**通过**。二期(T0–T5,含 5a/5b)完成，等人验收。不 push。

## 1 提交核对
`git show --stat` 逐个核对，范围干净:没有 docs/zh、docs/ja、`BE/`、`partitioned_db/` 或 handbook 文件。
- `1dcb6ad6f92` R6:`SparkDialectHooks`、`SparkRaisingFunctions`、`ScalarOperatorsReuse`(原生文件改了 9 行),加 `SparkAnsiReuseAcrossSessionsTest`;
- `28bd20ac4f9` WP3:`SparkExprBuilder.castOf`、`SparkStatementBuilder`,加 `SparkStringCastTypeTest`;
- `7dbcb3949c0` N59:原生 `FunctionSet` 只加 2 行;名单放在 `SparkFunctionNames`;加 `SparkAggregateNoAggStateTest`;
- `2493a91284a` [UT]:视图冻结单测;`test_spark_ansi_view_freeze`(异步 MV 版，用 tester 录制的 R);scan_pushdown 的 T 文件去掉了结果块;`AlterTableOperationStmtTest` 的测试桩(N58);
- `0d00fd86370` [Doc]:只改了 docs/en。
- 提交后的构建和部署版 `a8162f03` 逐类对比，二进制一致(8 个改动类)。

## 2 亲自抽测
- 已部署 SR(本机 FE `a8162f03…`)上,§6 第 1、2、4、6、7 行全部符合期望;第 5 行(MV)在实施者 05:55 的复测和 test/sql 里已覆盖:
  - 第 1 行(LEGACY 读 ANSI 视图)、第 2 行(原生方言读):`(1,NULL,0)(2,3,3)(3,6,6)(4,NULL,0)`;
  - 第 4 行(ANSI 读 LEGACY 视图):d=`NULL,2,5,NULL`,c=1,e=NULL,`typeof(c)`=string,`typeof(e)`=int;
  - 第 6、7 行:ANSI 下为 `bigint/bigint/bigint`;LEGACY 下为 `string/string/double`,`typeof(cast('abc' as int))`=int。
- Spark 3.5.2(JDK 17)和 4.2.0(JDK 21)上同样的 typeof 查询，以及 `case when a<>0 then 10 div a + 1 else 0 end`,结果都和 SR 一致(`0,3,6,0`)。
- N59:Spark 方言下 `collect_list`、`collect_set`、`sum(decimal)`、`avg(decimal)`、`percentile_approx` 结果正常;原生方言下 `spark_collect_list_state(1)` 报 `No matching function`,不再抛 IllegalStateException。

## 3 门禁
| 门禁 | 结论 |
|---|---|
| 先红后绿 | R6、WP3、N58、N59 都有红绿原文;N59 撤掉那 2 行后，新增的 5 条测试里有 4 条转红 |
| 性能 | 14 格对 cfdbe59aff5 在 2% 以内;对上游 19dcb0cfb24 没有真实退化(ABBA)。瑕疵：测量窗口里有 2 个僵尸进程，已如实记录 |
| WP7 BE | 分支独有 0;新增 339 条全部通过 |
| WP7 FE | 分支独有 1(`IcebergPartitionUtilsTest`,两侧单独跑都失败);Trino 9 个类两侧都是 0 失败;类路径证明各用自己的反应堆 |
| WP7 test/sql | 分支独有 0;`extract_range` 补跑通过;view_freeze 改为异步 MV 后，结果符合 §6 第 5 行 |

## 4 本轮发现并已在本批修掉的
- N59:内部 spark_ 聚合暴露了 agg_state 组合子(一期 5ca7f793718 起就有);
- view_freeze 的 MV 段原来是不支持的同步 MV 写法,R 是手写的，从来没有真正跑通过;改为异步 MV 并用 tester 录制;
- `AlterTableOperationStmtTest` 的测试桩签名过时(N58)。

## 5 遗留(写进验收说明)
- 已知边界 8 条(完成汇报第 3 节)和 phase2-later 清单(第 4 节);
- `wp7-fe/20-sql-check.sh` 写死的 `BRANCH_FE_CORE` 已经过时，以后再用时要改成 `a8162f03…`;
- 本地 BE 存储丢失事故里的旧表(sparkdb.t、benchdb.bench 等)要重建还是删除，仍等人决定。
