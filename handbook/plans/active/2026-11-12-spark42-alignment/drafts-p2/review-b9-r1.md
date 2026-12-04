# 第 9 批正式审查 r1(需求负责人，2026-11-20)

**结论：通过。**

- **提交**:4 个，都在 `816c3ff363c` 之后，未 push(ahead 89):
  - `257bb1d2b19`:9b 舍入函数;
  - `c0435ef4c05`:9a 下推守卫;
  - `488af68e769`:docs/en;
  - `ed0583bc69c`:L9 [BugFix]。
- **部署**:集群上是 h2fix,fe-core `b1c813f70af10a91`,BE `7bb19aa1cd9d8482`(与 h1fix 相同)。run6 结束时已 restore,集群 alive。

## 1 范围

- `git diff --name-only 816c3ff363c..HEAD`:
  - Spark 包里的代码与测试;
  - `be/src|test/exprs/spark_*`;
  - `gensrc/script/spark_functions.py`;
  - `test/sql/test_spark_b9_*`;
  - `docs/en`。
- 除上面这些，只有 5 个原生文件，都在人定的范围内:
  - `PushDownAggregateCollector.java`:+1 个 import,`canPushDown` 里的条件追加 `|| SparkDialectHooks.blocksAggregatePushDown(context)`,行尾有理由注释，符合 5a"一行钩子";
  - `TimeWatcher.java` 两个读方法加 `synchronized`,`StmtExecutor.java` 错误分支用 try/catch 包住 profile 的生成(L9 的 A、B,人定"改原生两处",单独的 [BugFix] 提交);
  - 两个对应的新测试 `TimeWatcherTest`、`StmtExecutorPlannerProfileTest`。
- 没有夹带 docs/zh、docs/ja、`BE/`、`partitioned_db/`、handbook。

## 2 门禁证据(核对了原始日志)

| 项 | 结果 |
|---|---|
| 先红 | H1–H21 每项都按期望变红，每轮都打印 REVERT OK。H20 在第 1 轮就报 AIOOBE(`/tmp/b9-h20b.log`),H21 撤掉后丢了原报错 |
| 本批 FE 26 个类 | 402/0(`/tmp/b9-green4.log`)。中间两次失败的处理:<br>- `TimeWatcherTest` 超时：测试设计问题，见 N19。写线程加 deadline、读线程 yield,改完后单类 2.1 秒通过，仍然能先红;<br>- `StmtExecutorTest` 的 JMockit 录制期偶发：见 N20,单类 29/0,全量重跑也通过 |
| BE | 126 个 gtest 通过(h1 阶段;交付 4 没改 BE,BE 制品 sha 相同) |
| wide | h2-wide 440 个类,`Tests run: 6323, Failures: 0, Errors: 0, Skipped: 5`(hpdev `cycle/fe-ut-h2-wide.log`) |
| checkstyle | 0 violations |
| test/sql | b9 两个(agg_pushdown、rounding)、b8_closure、b7_fixes、decimal_sum_avg、ansi_view_freeze 全部 OK,没有出现过 `Unknown error` |
| harness 四组 | 3.5/false、4.2/false:21 项通过;3.5/true、4.2/true:20 项通过加 1 项 allowlist(既有的);四组都是 `RESULT: PASS`。四组是 N23 补齐的，实施者起初只跑了默认的一组 |
| TPC-DS run6 | 见下面的说明 |

TPC-DS run6 的结果:

- native 版本间 DIFF 0,v2/v0 为 0.984。
- 对真 Spark:
  - legacy 一致 93、容差内 10、不一致 0;
  - ansi 一致 92、容差内 10、不一致 0;
  - q84 两侧报同一个错，和 run5 相同。
- 方案 A 的 5 个变体 DIFF 0。
- 耗时:
  - Spark 方言相对原生:legacy 1.052、ansi 1.058(run5 为 1.045);
  - 绝对值比 run5 多 0.9–1.2 秒(1–2%),在噪声范围内;
  - q2、q78 和 run5 相同。

## 3 需求负责人抽测(用的是测试里没有的新形状)

脚本在 scratchpad 的 `rv9/q.sql`。集群跑 h2fix;真 Spark 是本机 4.2.0(JDK21,ANSI 开)和 3.5.2(JDK17,ANSI 关)。

- **DOUBLE 舍入**:六行结果，两版 Spark 都和集群对应模式逐格相同。逐项是:
  - `round(1.005d,2)`=1.01、`bround(0.125d,2)`=0.12;
  - `round(-0.5d)`=-1.0、`bround(-0.5d)`=0.0、`bround(-2.5d)`=-2.0;
  - `round(1.23456789e10d,-3)`、`round(float 123.456,1)`=123.5,类型 float;
  - `bround(1.0E23d,-22)`:3.5 得 9.999999999999999E22,4.2 得 1.0E23。这是 JDK 带来的版本差异，集群按 spark_version 区分，正确。
- **带 scale 的 ceil/floor/ceiling**:`ceil(decimal(5,3) -1.001, 2)`=-1.00、decimal(5,2);`floor(12345.678d,-2)`=12300、decimal(16,0);`ceil(tinyint 9,-1)`=10、decimal(4,0);`ceiling(bigint -9,-1)`=0、decimal(21,0)。
- **DECIMAL 与整数**:`round(decimal(2,1) 2.5)`=3、decimal(2,0);`bround(decimal(4,2) 99.95,1)`=100.0、decimal(4,1);`bround(smallint -15,-1)`=-20、smallint;`bround(25L,-1)`=20;`round(-25L,-1)`=-30。
- **L5**:用的是一个新形状，三行数据里有一行会被 join 滤掉，跑在强制下推、关掉运行时过滤器的设置下。查询是 `min(if(f.k>0, cast(f.s as int), 0)), max(cast(f.s as int)*2)`,两种模式都得 `1, 5, 14`,和手算的 Spark 语义一致，没有提前报 CAST_INVALID_INPUT。探测库 `rv9_probe` 用完已删。

## 4 遗留

- 审计材料(`toggle-fixes-h.py`、`cycle.sh`、`b9/gen_b9.py`、`audit-b9.md`)都在 `drafts-p2/` 下。这个目录整体没有纳入版本库，和前几批的做法一样，本批不提交。
- push 的时机还要问人。多节点验证仍在等人安排环境。
