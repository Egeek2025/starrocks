# 第 20 批实施进度

## 2026-12-15 20:35 进行中
- 进度:2%,当前步骤:10.1 sync
- 做了:读完 notes-b20 N1–N3、audit-b20(第 10 节)、batch20-zonemap-nan.md;N1 的调查步骤被 N2 作废,直接按 N3 执行修复版;工作树 HEAD c541e452943,审计代码未提交:be/src 5(zone_map_index.cpp、column_reader.cpp、meta_reader.cpp、column_predicate_cmp.cpp、column_not_in_predicate.cpp)、be/test 2、test/sql/test_zonemap_nan(仅 T)、toggle-fixes-s.py、docs/en/table_design/indexes/indexes.md
- 下一步:cycle.sh sync、sync --check
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 20:35 进行中
- 进度:5%,当前步骤:10.1 完成,10.2 be-ut 在跑
- 做了:`sync` + `--check`:93 文件两边一致
- 下一步:等 b20-be-green(10 个套件,新增 10 条 NaN 用例)
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 20:52 绿
- 进度:15%,当前步骤:10.2 be-ut 绿完成,10.3 存储抽查在跑
- 做了:`be-ut ...(10 套件) b20-be-green`:rc=0、`[  PASSED  ] 82 tests`,0 FAILED;ColumnZoneMapNaNTest 4、ColumnZoneMapLegacyNaNTest 2、SegmentMetaCollecterNaNTest 4 全部跑到;LakeMetaReaderTest 类存在并跑了
- 下一步:10.3 `be-ut "SegmentReaderWriterTest.*:SegmentIteratorTest.*:DataSampleTest.*" b20-be-storage`
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 20:52 绿
- 进度:20%,当前步骤:10.3 存储抽查绿,S1/S2/S3 撤改在跑
- 做了:`be-ut "SegmentReaderWriterTest.*:SegmentIteratorTest.*:DataSampleTest.*" b20-be-storage`:rc=0、`[  PASSED  ] 26 tests`、0 FAILED
- 下一步:等 revert-be S1、S2、S3 三项(逐项贴 FAILED)
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 20:57 红
- 进度:35%,当前步骤:10.4 三项撤改完成,转 checkstyle/build
- 做了:
  - S1:`FAILED` ColumnZoneMapNaNTest.Double/FloatNaNPositions、Double/FloatNaNAcrossBatchesAndPages 4 条 + SegmentMetaCollecterNaNTest.max_min_skip_nan_in_new_zone_map、real_infinity_is_kept;REVERT-BE OK(12 行 FAILED)
  - S2:`FAILED` ColumnZoneMapLegacyNaNTest.Double/FloatNaNBoundsDoNotSkip + SegmentMetaCollecterNaNTest.nan_bound_of_old_zone_map_is_read_from_data、segment_of_only_nan_answers_nan;REVERT-BE OK(8 行)
  - S3:`FAILED` ColumnZoneMapNaNTest.Double/FloatNaNPositions;REVERT-BE OK(4 行)
- 下一步:10.6 checkstyle、10.7 build b20fix、10.8 deploy + status
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 21:03 已部署
- 进度:50%,当前步骤:10.6-10.8 完成,10.9 test/sql
- 做了:`checkstyle`:rc=0、0 violations;`build b20fix`:fe-core 0d796673f949b6df、fe-grammar-spark 6d7332419a29a037、starrocks_be 24f9627752350399(BE 已变);`deploy b20fix` + status:cluster 一致(BE 21:01:42、FE 21:01:52)
- 下一步:sql-record test_zonemap_nan;sql 四个目录;核对 R;EXPLAIN max(d) 的 MetaScan
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 21:04 绿
- 进度:80%,当前步骤:10.9 test/sql 完成,停在 10.10 拆分前
- 做了:`sql-record sql/test_zonemap_nan`:rc=0、`1 OK`、13332 字节;四个目录:test_zonemap_nan、runtime_filter_nan、b18 已 `1 OK`,b16 在跑。R 核对:5 条数据检查都见 `nan`(未存成 NULL);10 组 filter/scan 逐列相等(t_mid `1 2 1 1 1 4 4`、t_start/t_end `1 1 1 1 1 3 3`、t_one `1 0 0 0 0 1 1`、t_only `0 0 0 0 0 2 2`,d 与 f 相同);min/max 每表三行一致:t_mid `5 0 5 0`、t_start/t_end `5 1 5 1`、t_one `7 7 7 7`、t_only `±1.7976931348623157e+308 / ±3.4028235e+38`(普通聚合初值)
  - EXPLAIN `select max(d) from t_mid`(N3 第 4 条):`0:MetaScan / Table: t_mid / <id 5> : max_d / Partitions: [t_mid]`,meta scan 改写被采用
- 下一步:等 b16 跑完确认;然后等需求负责人审查放行拆分提交
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 21:04 绿(停在拆分前)
- 进度:90%,当前步骤:10.9 全部完成,停在 10.10 拆分提交前
- 做了:四个 test/sql 全 `1 OK`(zonemap_nan、runtime_filter_nan、b18、b16)
- 下一步:等需求负责人审查放行后按 10.10 拆提交(S1+S3 与 S2 可分开或合并、UT、docs、审计材料)
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 21:19 完成
- 进度:100%,当前步骤:按 N4 拆成四个提交(未 push)
- 做了:
  1. `cdfd75cf79b` [BugFix] Keep NaN out of float zone map bounds and do not prune on NaN bounds (BE) — **5 个文件**:zone_map_index.cpp、column_reader.cpp、meta_reader.cpp、column_predicate_cmp.cpp、column_not_in_predicate.cpp(S1+S2+S3 同一提交)
  2. `17a41ba71a1` [UT] Cover NaN in float zone maps and meta scan — **4 个文件**:zone_map_index_test.cpp、meta_reader_test.cpp、test/sql/test_zonemap_nan/{T,R}
  3. `ffa38d8fdf0` [Doc] Note the zone map bounds of float columns with NaN — **1 个文件**(docs/en/table_design/indexes/indexes.md)
  4. `b1b4a162473` [Doc] Record the batch 20 audit material — **5 个文件**:toggle-fixes-s.py、cycle.sh、audit-b20.md、notes-b20.md、progress-b20.md
  - 提交后 `git status --short | grep -v '^??'` 无输出;本条目写在提交之后,progress-b20.md 的这次修改不入提交 4
- 下一步:等需求负责人审查这四个提交
- 需要决定:无
- 已读 notes 到:N4
