# 第 8 批正式审查 r1(需求负责人，2026-11-19)

**结论：通过。**

- **执行人**:8.3 后半段起(g1-wide-b 到 run5、提交)由需求负责人自己执行，原因有两个:
  - 人要求"在相同问题上反复修"的情况由需求负责人接手(notes-b8 N5);
  - 实施者会话 19:51 超出上下文上限，停止了。
  
  因为执行人和审查人是同一个，本审查以原始日志和集群抽测为证据，不依赖进度记录。
- **提交**:`4de90b92493`、`76bdf1777c6`、`88be14e960b`、`0f10d522d21`,都在 `16fc90a9d73` 之后，未 push(ahead 84)。
- **部署**:集群上是 g1fix,fe-core `9ea863b540734650`,BE `97d7043306eb9a2e`(与 f1fix 相同)。run5 结束时执行了 restore,556 个 fe/lib 文件和 BE 的 sha256 都和清单一致。

## 1 范围
- `git diff --name-only 16fc90a9d73..HEAD` 共 10 个文件，都在以下范围内:
  - `connector/parser/spark/` 下的代码与测试;
  - `ExpressionAnalyzer`,只改了注释;
  - `test/sql/test_spark_b8_closure`;
  - `docs/en`。
- BE 没有改动。没有夹带 docs/zh、docs/ja、`BE/`、handbook。

## 2 门禁证据
| 项 | 结果 |
|---|---|
| 先红 | 整体一轮 15/11,G1–G6 每项都变红，变红的用例和撤掉的项对得上，每轮 REVERT OK。e16 改断言后补做了一次 G1:6/4 |
| 本批 FE 20 个类 | 210 条，其中 e16 两条按第 9 节改断言后 `SparkViewStoredTypeTest` 6/0;其余 19 个类 0 失败(`SparkTPCDSPlanTest` 7/0) |
| wide-a | 5188 条，0 失败 |
| wide-b | 442 条，0 失败。跑到 `MvRewritePartitionTest` 时 fork VM 退出;单独重跑 10/0,442 + 10 = 452,与第 7 批一致 |
| checkstyle | 0 violations |
| test/sql | `test_spark_b8_closure`(含 19 个补测形状和 D4 报错)、`test_spark_b7_fixes`、`test_spark_decimal_sum_avg`、`test_spark_ansi_view_freeze` 全部 OK |
| harness | `RESULT: PASS`,schema 检查 21 项通过、0 项失败 |
| TPC-DS run5 | 原生 DIFF 0,v2/v0 = 0.9858。对真 Spark 不一致为 0:LEGACY 一致 93、容差内相等 10;ANSI 一致 92、容差内相等 10,q84 两边同样报错。Spark 方言耗时是原生的 1.04–1.05 倍(LEGACY 69.7 s、ANSI 69.8 s、原生 66.7 s),和 run4 相同 |
| 方案 A(5 个变体 × 3 种模式) | DIFF 0(`tpcds/run5/variants.md`) |

## 3 我的抽测(hpdev g1fix,`cycle.sh query`,LEGACY 和 ANSI 两种模式;临时库 rv_b8,用完已删)
- 视图里的类型和值与 `b8/spark-expected.md` 一致:
  - x1 `v % 3`:decimal(3,2);
  - e2 `pmod`:decimal(7,2),k=2 为 4.25;
  - e5 `round(v,1)`:decimal(7,1);
  - e8 `-v`:decimal(7,2);
  - x5 `ceil(i)`:bigint;
  - e16:decimal(7,2),k=2 为 7.00。
- D4:同步物化视图和 `refresh_mode='incremental'` 都报错，消息写了原因和改法。

## 4 遗留
- 交人决定:**D6**,`timestamp_seconds` 对负数秒返回 NULL(Spark 返回实际时间)。推荐登记后续项，并在 docs/en 已知差异里补一句。目前 docs/en 还没写，test/sql 里暂时过滤了这一格。
- 已定为后续项，本批不做:
  - bround 和带 scale 的 ceil/floor(新增函数支持);
  - 原生 CASE 用转换前的 ELSE 类型求返回类型(未找到会触发的例子);
  - harness 和 wide-b 各有一次偶发失败。
