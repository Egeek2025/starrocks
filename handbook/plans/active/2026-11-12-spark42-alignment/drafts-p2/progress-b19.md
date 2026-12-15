# 第 19 批实施进度

## 2026-12-15 16:57 进行中
- 进度:2%,当前步骤:10.1 sync
- 做了:读完 notes-b19 N1/N2、audit-b19(310 行)、batch19-rf-nan.md;工作树 HEAD efd9c0f0038,审计代码未提交:be/src 2(runtime_filter.h、min_max_predicate.h)、be/test 2、b19/repro.sql、test/sql/test_runtime_filter_nan/T、toggle-fixes-r.py;第 18 批七个提交已在历史里
- 下一步:cycle.sh sync、sync --check
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-15 16:57 进行中
- 进度:8%,当前步骤:10.1/10.2 完成,10.3 be-ut 在跑
- 做了:`sync` + `--check`:85 文件两边一致;`query native b19/repro.sql spark_diff` 在 b18fix3 上六行与审计一致:global on `5-5,8-8`、global off 7 行、排除 id3 7 行、exchange node `5-5`、broadcast NaN 最后 `NULL`、FLOAT global on `7-7`
- 下一步:be-ut b19-be-green
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-15 17:19 绿
- 进度:20%,当前步骤:10.3 be-ut 绿,转 10.4 revert-be R1
- 做了:`be-ut "MinMaxFilterNaN*:MinMaxPredicateTest.*:RuntimeFilterTest*:RuntimeMembershipFilterTest*" b19-be-green`:rc=0、`[  PASSED  ] 96 tests`;MinMaxFilterNaNTest 20 条(/0 与 /1 各 10)、MinMaxFilterNaNSerdeTest 1、MinMaxPredicateTest 含 4 处 nan_build_and_probe
- 下一步:revert-be R1(期望 REVERT-BE OK 并贴 FAILED 列表)
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-15 17:34 红
- 进度:35%,当前步骤:10.4 revert-be R1 完成,转 checkstyle/build
- 做了:`revert-be "MinMaxFilterNaN*:MinMaxPredicateTest.*nan*" R1`:19 FAILED(含 /0 与 /1 的 insert_skips_nan_in_any_position、only_nan_keys_leave_an_empty_range、nan_probe_passes、merge_partial_filters_with_nan、zonemap、topn、global_merge、fill_from_nullable_column;MinMaxFilterNaNSerdeTest.nan_bounds_from_older_peer_filter_nothing;MinMaxPredicateTest 两条),`REVERT-BE OK: 撤改后有 38 行 FAILED,恢复后与本机一致`
- 下一步:10.6 checkstyle、10.7 build b19fix
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-15 17:53 待部署确认
- 进度:50%,当前步骤:10.6/10.7 完成(按 10.8 停在部署前)
- 做了:`checkstyle`:rc=0、0 violations;`build b19fix`:fe-core 11bdb15ad3bbf0fd、fe-grammar-spark b0dd762ed62888fe、starrocks_be 94effd33bce95885(BE 已变)。核对:fe-core 的 sha 与 b18fix/b18fix3 不同,但 `unzip -l` 对比 b18fix3 与 b19fix 的 fe-core 只差 8 个 `com/starrocks/proto/*.proto` 资源条目(总大小差 4624 字节),fe-grammar-spark 的条目与总大小完全一致;工作树里 fe/ 无改动——是 FE 构建里 proto 资源的非确定性,不是本批代码变化(此前 b18fix2→b18fix3 的 grammar jar 也在源码未变时变过 sha)
- 下一步:按 audit 10.8,等需求负责人回复"同意部署 b19fix"后 `deploy b19fix` + `status`
- 需要决定:是否同意部署 b19fix(注意 N1 说部署默认放行,但 N2 指定按第 10 节执行,10.8 要求明确同意)
- 已读 notes 到:N2

## 2026-12-15 18:19 已部署
- 进度:60%,当前步骤:N3 同意部署,deploy b19fix + status + 10.9 复现
- 做了:读 N3(同意部署;10.8 的"等明确同意"作废,以后按 N1 默认放行;fe-core sha 差异的判断被认可)
- 下一步:deploy/status,再 `query native b19/repro.sql spark_diff`
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 18:24 绿(停在拆分前)
- 进度:85%,当前步骤:10.9/10.10 完成,停在 10.11 拆分提交前
- 做了:`deploy b19fix` + status:cluster fe-core 11bdb15ad3bbf0fd be 94effd33bce95885(BE 18:20:04、FE 18:20:15);`query native b19/repro.sql spark_diff`:六行全部 `1-1,2-2,4-4,5-5,7-7,8-8,10-10`;`sql-record sql/test_runtime_filter_nan`:rc=0、`1 OK`、14782 字节;三个 test/sql 全 `1 OK`(runtime_filter_nan、b18、b16)。
- R 对照 T:开头四条数据检查见 `nan`/`inf`/`-inf`(未存成 NULL);A 段 9 类 21 条结果与注释逐条一致(1 `11-1,12-2,14-3,15-4`、2 `11-1,13-3,14-4`、3 `0/0`、4 `11-1,12-2,13-3`、5 `11-1,13-3,14-4`、6 shuffle/自连接/exchange、7 semi `11,12,14,15` / anti `13,16,17`、8 `14-3,15-4`、9 `inf,9`/`-inf,-1` 开与关相同);B 段(global off)与 C 段(无 RF)与 A 段对应条完全相同;R 用 `db_${uuid0}` 占位,无随机库名
- 下一步:等需求负责人审查放行后按 10.11 拆三个提交(先备份 runtime_filter_test.cpp,cherry-pick -x 2c59f045914,再拷回;不能用 stash)
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 18:50 完成
- 进度:100%,当前步骤:按 N4 拆成三个提交(未 push)
- 做了:
  1. `98422f5a0a8` cherry-pick 上游修复:先备份 `runtime_filter_test.cpp`(md5 de31be29782dd5bc31f3737b1963495e),四个 BE 文件 `git checkout HEAD --` 后 `git cherry-pick -x 2c59f045914`,再拷回备份;`git diff --stat` 只剩 `be/test/exprs/runtime_filter_test.cpp`(+60 行本批两条用例)。提交即上游原文(作者 mergify[bot]),没有加 Co-Authored-By
  2. `23fbb316773` [UT] Cover NaN keys of min/max runtime filters in merge, fill and SQL tests — **3 个文件**:be/test/exprs/runtime_filter_test.cpp、test/sql/test_runtime_filter_nan/{T,R}
  3. `fe3a016c46d` [Doc] Record the batch 19 audit material — **6 个文件**:toggle-fixes-r.py、cycle.sh、b19/repro.sql、audit-b19.md、notes-b19.md、progress-b19.md
  - `git show -s --format=%B 98422f5a0a8 | tail -2`:
    `(cherry picked from commit 2c59f0459144c33133a68860f91316390094ec07)`(上一行为空行)
  - 提交后 `git status --short | grep -v '^??'` 无输出(已跟踪文件干净);本条目写在提交之后,progress-b19.md 的这次修改不入提交 3
- 下一步:等需求负责人审查这三个提交
- 需要决定:无
- 已读 notes 到:N4
