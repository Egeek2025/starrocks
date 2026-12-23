# 第 32 批 全量回归报告(合并上游 branch-4.1 之后)

日期:2026-12-23。被测:产品代码 `e3077917b81`(合并提交 `8145d1008fa`,上游父提交 `7ed986b9703`,加 P31-99、P31-100 两处修复),stage `b32b`(FE `d607eeedf845599f`,BE `3e0b1b9cfdc8cf55`)。之后的提交只有脚本与文档。未 push。

## 结论

- 没有发现合并引入、尚未修复的失败。合并后测出的两条真缺陷(P31-99、P31-100)已修,用例由红变绿。
- TPC-DS 门禁 PASS:结果 DIFF 0,耗时在 1.02 以内。
- 剩余失败都在下面逐条列出,均为集群环境、用例自身或上游已有问题。

## 1. test/sql

`cycle.sh sql-par b32full -j 4`,31m48s;每条用例连跑 3 遍。

- 原生 21 个目录:单跑后仍失败 56 条,与此前串行跑的名单逐条相同(串行 58 条,差的 2 条即 P31-99、P31-100)。44 条是单 BE 建不了 3 副本;其余 12 条已在 N87、N88 定性。FLAKY 0。
- test_spark* 46 个目录:全部 OK。
- 补跑:脚本按同名找 R 文件,漏了 test_decimal 的 5 条;修脚本后 `sql-par dec` 17/17 OK。
- 44 条 3 副本用例另在副本数临时改为 1 时跑过:42 个文件 39 个全过。余下 3 个:物化视图 group_by_exprs(期望不严)、colocate(集群残留 3 副本分组)、`test_mv_partition_compensate_olap`(连跑 3 遍超过框架 10 分钟上限;2026-12-23 11:09 人同意后再次临时改副本数,用 `--skip_reruns` 分 3 路各完整跑一遍,3/3 通过,每遍约 210 s)。

@sequential 用例(`sql-par b32seq --seq-only`,26 个文件跑 23 个):

- 通过 11 个。
- 失败 10 个:9 个要用故障注入,报 `FailPoint is not supported, need re-compile BE with ENABLE_FAULT_INJECTION`,当前发布版编译的 BE 测不了;`test_flat_json_compaction_string_limit_fallback` 报 `nose.tools` 没有 `assert_dict_contains_subset`,是测试机的 Python 环境问题。这 10 个都没有测到被测行为。
- 0 用例 2 个:`test_approx_top_k`(缺数据)、`test_low_cardinality_parquet_cancel`(缺外部组件)。
- 没有跑 3 个(都会改共享集群的 FE 配置,而且现有环境缺条件):`test_low_cardinality_force_encode_unused_column` 要故障注入,`test_mv_backup_restore_tpch_mvs` 要阿里云 OSS 备份仓库,`test_mv_with_iceberg_recreate` 要 Iceberg。

没有覆盖:上面 15 个 @sequential 文件;需要 iceberg、hive 等外部组件的用例。

环境副作用:测试框架 `test/test_sql_cases.py` 每条用例开始时会 `admin set frontend config`,把 `enable_mv_refresh_query_rewrite` 设为 true(默认 false)、`task_runs_concurrency` 设为 16(默认 4),跑完不还原,FE 重启后才恢复。因此所有 test/sql 都是在这两个值下跑的;TPC-DS 每次换版本都重启,不受影响。2026-12-23 11:13 已把两项改回默认值,全部 FE 配置与补测前快照一致。

## 2. 回放与 harness

- replay-check-all 四模式 PASS:s35 10343/837、s35a 1280/0、s42 1523/0、s42a 13914/3847(与登记的预期相符/超范围)。**PASS 只表示没有比登记的变差,不表示与 Spark 一致**(2026-12-23 更正:原来误写成"一致/已登记差异")。
- 实际分类(expected/*.tsv 逐条计数,单位条;括号为 b31rc1):

| 模式 | 与 Spark 一致 | P0 结果不同 | P1 该报错却执行 | P2 我方报错 |
|---|---|---|---|---|
| 3.5 | 7261(7208) | 26(37) | 7(7) | 264(291) |
| 3.5 ANSI | 707(707) | 0(0) | 3(3) | 3(3) |
| 4.2 | 796(796) | 0(0) | 0(0) | 5(5) |
| 4.2 ANSI | 8524(8410) | 64(76) | 48(64) | 667(722) |
- harness 3.5、4.2 × ansi=false、true 四组 PASS。

## 3. FE 单测

| 段 | Tests run / Failures / Errors / Skipped |
|---|---|
| sql | 7756 / 0 / 0 / 4 |
| connector | 2984 / 0 / 1 / 3 |
| 其余 | 12935 / 1 / 0 / 71 |

- `IcebergPartitionUtilsTest`:b31reg 已有。读代码推断为上游测试自身问题(父子两个 @TempDir 在 JUnit 5.8.2 下共用目录,重复建 junit 目录);两个测试文件相对上游无改动。未改测试验证。
- `ProcProfileCollectorTest`:b31reg 已有的偶发,单跑通过。

## 4. BE 单测

逐套件各起一个进程(hpdev `/home/app/b32-gate`,2335 个进程 + 11 条慢用例),计划内用例都有结果:ok 11465、skipped 70、failed 2、crash 1。

- 3 条非 ok 与 b31 门禁相同,当时基线侧也不过:`KVStoreTest.calc_rocksdb_write_buffer_size_test`、`LakeDataSourceTest.test_warmup_pk_index_sst_files`、`ParquetCLIReaderTest.SLOW_ReadArrowFuzzingParquetFiles`。
- 相比 b31 少 5 条(上游 #85969 删除),多 200 条。
- 单进程跑全部用例会互相影响:`be-ut b32full-be` 16 条失败后 SIGABRT,后面没跑到,**不作为结果**;涉及的 7 个套件单独跑都通过。
- 按项目默认规则没有跑:S3 用例 40 条、DISABLED 用例 12 条。

## 5. TPC-DS run12(SF100,103 条,4 遍计时,ABBA 排列)

耗时比(本批 v3 ÷ 对照,各语句中位数之和;门槛 1.02):

| 原生 v3/v0 上游原版 | 原生 v3/merge1 上一发布版 | Spark 3.5 v3/merge1 | Spark 4.2 v3/merge1 |
|---|---|---|---|
| 0.9778 | 0.9759 | 0.9901 | 0.9973 |

- 版本之间结果 DIFF 0;5 种计划变体 × 3 模式 DIFF 0;restore IDENTICAL。
- 只有 Spark 4.2 模式的 q84 报错,与此前各次相同,真实 Spark 4.2 也报 DATATYPE_MISMATCH。
- 计时有效性:运行中被别的项目占用打断过。
  - merge1 Spark 4.2 第 11 遍 89.8 s 是续跑时漏了预热的冷跑,作废;10:18 在没有外来任务的窗口里重做,为 74.8 s。上表用的是重做后的值;完全剔除这一遍为 1.0033,结论相同。
  - merge1 Spark 3.5 第 11 遍疑似与外来任务重叠,已重做,仍为 75.5 s。
- 重做前的报告与计时留在 hpdev `tpcds-ab/run12/report.before-redo.md`、`times.before-redo.tsv`。

## 6. 待定

- `test_variant_cast`:上游 4.1 缺前置行为(缺失字段返回 variant null),不是我们引入;是否修待人定。
- 是否另编带故障注入的 BE,补测 10 个要故障注入的 @sequential 用例,待人定。
- **2026-12-23 第 33 批:下面第 1–4 项已修**(P31-101..104,`audit-b33-fix1.md`;selectExcept:38 仍不一致,剩下的根因是含 NULL 元素的数组比较)。
- 盘点 P0(跨模式按语句去重 58 条)后确认的静默错结果,以下为修复前的记录。前 4 项 2026-12-23 在共享集群(b32b)3.5 与 4.2 ANSI 两种模式下实跑复现,都不依赖 Spark 旧语义开关:
  1. `PIVOT (sum(e * s) FOR ...)`:聚合参数是表达式时,e、s 没有从隐式分组列里去掉,行数变多(pivot:10)。
  2. 没有 GROUP BY 的 `HAVING`:按行过滤,应当是全局聚合、只出一行(postgreSQL/select_having:17、19)。
  3. `array(*)` 得到空数组(selectExcept:29、38)。
  4. 同一 select 列表里 `5 AS pos, posexplode(...) AS (pos, val), pos * 10`:pos 取了 posexplode 的列,应取前面的别名(generators-resolution-edge-cases:48)。
  5. INSERT 存储赋值(postgreSQL/numeric 5 条),第 31 批已登记未做;本次没有重跑。
- in-null-semantics s35 23/24、s42a 27/28 不是缺陷:文件里开着 `spark.sql.legacy.nullInEmptyListBehavior=true`,应改登记为 `known:null-in-empty-subquery`。exists-count-bug 11-16 同理,开着旧的 count bug 开关。
