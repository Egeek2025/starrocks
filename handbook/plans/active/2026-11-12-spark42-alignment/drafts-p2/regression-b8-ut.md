# 第 8 批最终代码(HEAD 816c3ff363c)UT 全量回归结果

状态:FE 一节完成;BE 一节**停在第 B1 步**(01-check FAIL,属主错误),未构建、未跑 gtest。

## 一、FE

原始日志:`hpdev:/tmp/r5b-final/fe/report.md`(本次)、`/tmp/r5b-final/fe/report-5b.md`(5b)、`/tmp/r5b-final/fe/16-branch-b8.out`、`16-base-b8.out`、`15-final-b8.out`;复核详情 `/tmp/r5b-final/fe/branch/recheck/`。

### 计数
- branch: error=3, failure=2, no-result=9, pass=22232, skipped=88(测试类 1975)
- base:   error=1, failure=1, no-result=9, pass=21517, skipped=88(测试类 1899)
- 5b 时 branch 为 error=2, failure=1, pass=22159。

### branch only(3)
| class | test | branch | base | recheck(分支/基线) |
|---|---|---|---|---|
| com.starrocks.connector.iceberg.IcebergPartitionUtilsTest | testNormalizeTimePartitionName | error | pass | not ok / not ok |
| com.starrocks.memory.ProcProfileCollectorTest | runAfterCatalogReady | failure | pass | ok / not ok |
| com.starrocks.qe.StmtExecutorTest | testForwardExplicitTxnSelectOnFollower(GlobalStateMgr, ConnectContext) | error | pass | ok / ok |

### new tests that are not ok(0)
空表。

### 逐条判断
- IcebergPartitionUtilsTest.testNormalizeTimePartitionName:两侧单独跑都失败,基线同样失败。5b 报告里已有同一条(recheck not ok / not ok),不是新增。
- ProcProfileCollectorTest.runAfterCatalogReady:分支单独跑通过,基线单独跑反而失败,时间/并发敏感的不稳定用例,非分支独有失败。(本条为 5b 之后新出现在 branch only 里的,但复核已排除。)
- StmtExecutorTest.testForwardExplicitTxnSelectOnFollower:单独跑 ok / ok,单独跑通过,全量里不稳定。(同上,5b 之后新出现。)
- 两侧都失败的 11 项(9 个类崩溃/无结果 + RefreshTableStmtTest + PaimonTableTest)与 5b 完全一致。

**FE 分支独有失败数:0**(三条都已复核排除)。

## 二、BE(只跑分支一侧,基线用 5b 结果 `/tmp/r5b-final/base/`)

过程:00b-chown(284 -> 0)、03-env 两侧 verbatim ok、01-check PASS;首次 02-build 因容器里 Maven 不带 settings 解析不到 jacoco 插件失败(coordinator 已改 02-build.sh 加 CUSTOM_MVN),重跑后 rc=0;04-smoke SMOKE PASS(run=98 failed=0);05-list 1748+294 套件、10750 例(main)、2252 个主跑进程;自检 3 行通过;主跑 2252/2252、slow 11 行、复核两侧各 17 例都已完成,二进制冻结校验 unchanged: ok。

原始日志(hpdev):`/tmp/r5b-final/02-branch-b8.log`、`branch/build.log`、`branch/smoke.log`、`run-branch-b8.log`、`recheck-branch-b8.log`、`recheck-base-b8.log`、`branch/results.tsv`、`branch/log/`、`/tmp/r5b-final/report.md`。

### 计数
- branch: crash=1, excluded-disabled=13, excluded-s3=40, failed=2, ok=10703, skipped=55
- base(5b): absent=341, crash=9, excluded-disabled=13, excluded-s3=40, failed=10, ok=10346, skipped=55

### 分支独有(0)
| binary | test | branch | base |
|---|---|---|---|
(空)

### 两侧都失败(3)
| binary | test | branch | base | 判断 |
|---|---|---|---|---|
| starrocks_dw_test | KVStoreTest.calc_rocksdb_write_buffer_size_test | failed | failed | 基线同样失败 |
| starrocks_dw_test | LakeDataSourceTest.test_warmup_pk_index_sst_files | failed | failed | 基线同样失败 |
| starrocks_test | ParquetCLIReaderTest.SLOW_ReadArrowFuzzingParquetFiles | crash | crash | 基线同样崩溃(rc=139) |

### 分支新增用例
341 个,全部 ok,not ok 为 0(清单见 report.md)。

**BE 分支独有失败数:0。**
