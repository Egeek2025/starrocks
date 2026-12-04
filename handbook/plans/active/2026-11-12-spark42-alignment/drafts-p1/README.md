# 一期参考代码:实施人员使用说明

## 这是什么,能不能直接用

- `p1-all.patch` 是一期(Spark 4.2,关 ANSI + LEGACY)的**完整参考实现**:FE、BE、语法文件、`functions.py`、harness、测试,一份补丁。基线 `dfb652d5ecc`。
- **能直接应用,不能直接合入**。差在三件事,必须由实施人员补完:
  1. **BE 没编译过,gtest 没跑过**:BE 只在宿主机用 g++ 编了抽出来的算法头文件 `spark_dialect_kernels.h` 并与 Spark 对拍。`be/notes.md` §4.1 列了按出错概率排序的 5 个可能编译错误点。
  2. **FE 没走正式构建**:用 javac + 自写 JUnit launcher 编译并跑过 387 个测试,没跑 `build.sh`、`run-fe-ut.sh`、checkstyle。
  3. **没连 SR 跑过 harness**:需要新构建部署后跑一次 3.5 与 4.2 全量。
- 也就是说:代码与测试都写好了,期望值都是实测的,实施人员的工作是"应用 → 构建修编译错误 → 跑测试 → 部署跑 harness → 补文档 → 提交",不需要重新设计。偏离草稿的改动先回到需求负责人。

## 文件地图

| 文件 | 内容 |
|---|---|
| `p1-all.patch` | 唯一要应用的补丁(其余 `*/x.patch` 是合并前的分片,只供对照,不要再应用) |
| `contract.md` | 四部分共用的接口:`SparkSemantics` API、会话变量、BE 函数名/签名/fn_id、FE 映射规则 |
| `integration-notes.md` | 合并时的处理、集成编译与测试的做法和结果、后续修正(列优先、移位、current_date 等) |
| `fe-a/notes.md` | 会话变量、快照接线、函数映射的逐项说明 |
| `fe-b/notes.md` | 语法与解析器(空分组集、`!`、CTE、`::`、移位、4.2 不支持语法)的逐项说明 |
| `be/notes.md`、`be/harness/` | BE 函数说明、编译风险点、宿主机对拍脚本与 Spark 输出 |
| `tool/notes.md` | harness 版本维度的说明与运行输出 |
| `../research/evidence-p1/expected.md` | 所有期望值的 Spark 实测原文(与任何文档冲突时以它为准) |
| `../spec-phase1-spark42.md` §7 | 照抄顺序、与原设计的差异、可推翻的取舍、已知局限 |

## 步骤

### 0. 建分支并应用

```bash
cd <StarRocks 工作树>                      # feature/spark-sql-dialect-4.1 的最新提交
git switch -c spark42-phase1
git apply --3way handbook/plans/active/2026-11-12-spark42-alignment/drafts-p1/p1-all.patch
```

在 `c5197cf0f02`(夏令时修复,基线之后的提交)上应用时有 2 处冲突,处理方法:

- `be/test/exprs/spark_date_functions_test.cpp`:两边都是新增测试,**两段都保留**(先 ours 的 `legacyParsingRejectsGapsAndUsesTheStandardOffsetOnOverlap`,再 theirs 的 `timestampToIntegral*`)。c5197cf0f02 只改了解析路径的 `lookup`,没改 CAST 用的 `spark_wall_clock_epoch_seconds`,两者语义不冲突。
- `tools/spark-compat/diff/allowlist.csv`:不要手工合,取分支上的版本后重新迁移:
  ```bash
  git checkout --ours tools/spark-compat/diff/allowlist.csv
  python3 tools/spark-compat/diff/migrate_allowlist_version.py   # 给所有现有行补 version=3.5,幂等
  ```
  若分支又往前走了,冲突可能更多;原则相同:测试文件两边都留,allowlist 用迁移脚本重生成,源码冲突回报需求负责人。

### 1. 构建与单测(按 spec §7.2 的顺序,每步先确认基线为红)

```bash
# FE
./build.sh --fe
./run-fe-ut.sh --test com.starrocks.connector.parser.spark.SparkSemanticsTest,com.starrocks.connector.parser.spark.SparkSemanticsUsageTest,com.starrocks.connector.parser.spark.SparkVersionAlignmentTest,com.starrocks.connector.parser.spark.SparkVersion42ParserTest,com.starrocks.connector.parser.spark.SparkVersion42PlanTest,com.starrocks.connector.parser.spark.SparkCommandSetTest
./run-fe-ut.sh --test 'com.starrocks.connector.parser.spark.*'      # 全量 Spark 方言回归
# BE
./build.sh --be
./run-be-ut.sh --gtest_filter 'SparkDateFunctionsTest.timestampToIntegral*:SparkDateFunctionsNoStateTest.*:SparkMathShiftTest.*:SparkSplitTest.*:RegexpSplitTest.*:AggregateTest.test_spark_collect_*'
# 工具
cd tools/spark-compat/diff && python3 -m unittest test_allowlist
```

`run-fe-ut.sh`/`run-be-ut.sh` 的参数写法以仓库脚本为准。编译错误按 `be/notes.md` §4.1 与 `fe-a/notes.md` 的"实施注意"排查;修编译错误不算偏离,改语义要回报。

### 2. 部署与差分测试

```bash
cd tools/spark-compat/diff
python3 run.py --spark-version 3.5            # 必须与改动前完全一致(allowlist 之外无新差异)
python3 run.py --spark-version 4.2            # 4.2 基线
```

4.2 的剩余差异先对照 `research/spark42-version-design.md` §3 与 spec 第 6 节、§7.5,确认属于范围外或已知局限后再登记 allowlist;**不要直接 `--update-allowlist`**。`v42_functions` 组含 `split('abcd','',n)`,在 N-I9 修复部署前会让共享 BE 报内存超限。

### 3. 文档与提交

- `docs/en/sql-reference/Spark_sql_dialect.md`:按 spec §7.6 原设计 S5 第 2 条写(版本开关、默认值、4.2 需显式关 ANSI、视图语义、4.2 不支持清单、已知差异)。`docs/zh`、`docs/ja` 不改。
- 提交按 FE / BE / 工具 / 文档拆分,说明里引用本目录。

## 改了 3.5 的哪些行为(回归时注意)

草稿顺带修掉了几处 3.5 缺陷,3.5 的结果会变(都对齐 Spark 3.5.2 实测):时间戳/日期转整数、`shiftleft/shiftright/shiftrightunsigned`、无括号 `current_user/user/current_date/current_timestamp` 的列优先、`collect_set` 的 ±0.0、无参 `grouping_id()`、同一 WITH 内 CTE 重名报错、`split` 空正则内存超限、日期与整数的加减(`date ± n`)。harness 3.5 组里这些探针由失败变通过,allowlist 中对应的旧条目要删除(运行时会报 stale)。

## 已在草稿中修复:日期与整数的加减(原"新发现的 3.5 缺陷",2026-11-12 实测,`../research/evidence-p1/dm.sql`)

日期与整数的加减在 SR Spark 方言里原先按数字算,静默错值:

| SQL | Spark 3.5.2 / 4.2.0 | SR 原状 | 草稿之后 |
|---|---|---|---|
| `date'2026-11-12' - 7` | `2026-11-05`(date) | `20261105.0` | `2026-11-05`(date,即 `date_sub`) |
| `date'2026-11-12' + 7`、`7 + date'…'` | `2026-11-19`(date) | `20261119.0` | `2026-11-19`(date,即 `date_add`) |
| `date'2026-11-12' - date'2026-11-01'` | `11 days`(interval day) | `11.0` | 报 `Spark interval result is not supported yet: …` |
| `date - bigint/decimal/double/string`、`7 - date`、`timestamp ± 7`、`date * 2` | `DATATYPE_MISMATCH.*` 错误 | 静默按数字算 | 报同一错误类 |

`current_date - 7` 因此也能裁剪分区(`dt = current_date - 7` 的计划与 `date_sub(current_date, 7)` 相同,`partitions=1/3`)。实现与完整实测矩阵见 `integration-notes.md` 第 8 节。
