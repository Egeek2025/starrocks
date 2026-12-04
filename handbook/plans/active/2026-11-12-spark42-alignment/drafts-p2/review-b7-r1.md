# 第 7 批正式审查 r1(需求负责人，2026-11-19)

**结论：通过。**

- 提交：`db078d3534d`(FE [BugFix])、`6d04b6d186d`(BE [BugFix])、`6dcf003e225`([UT])、`16fc90a9d73`([Doc]),都在 `6f1bbe86a86` 之后，未 push(ahead 80)。
- 部署：集群上是 f1fix,fe-core `96723c5e4a8ce252`、BE `97d7043306eb9a2e`(我用 `cycle.sh status` 核对过);BE 启动于 17:49:45,FE 启动于 17:49:55。

## 1 范围
- `git diff --name-only 6f1bbe86a86..HEAD` 只包含以下文件:
  - `connector/parser/spark/` 下的代码与测试;
  - 三个钩子:`ExpressionAnalyzer`、`MaterializedViewAnalyzer`、`AST2StringVisitor`,各加 4–5 行;
  - `be/{src,test}/exprs/spark*`;
  - `test/sql/test_spark_*`;
  - `docs/en`。
- 没有夹带 docs/zh、docs/ja、`BE/`、handbook。
- 提交后执行 `sync --check`,结果一致。
- 原生 BE 代码没有改动。

## 2 门禁证据
| 项 | 结果 |
|---|---|
| 先红(第 2 版共 8 轮) | 整体一轮，以及 F1–F5、F7,加上 BE 的 F6:变红的用例都和撤掉的项对得上，每轮 REVERT OK。撤 F3 时 ANSI 物化视图那条是绿的;F5 红在 pinnedCalls 断言上;F6 是 gtest `stringToDecimalWithAnUnresolvedReturnTypeRaises` 变红 |
| 本批 FE 17 个类 | 165 条，0 失败 |
| 大范围 | wide-a 5178 条、wide-b 452 条，都是 0 失败 |
| BE 单测 | 83 条通过 |
| checkstyle | 0 violations |
| test/sql | `test_spark_b7_fixes`(含 R4 段)、`test_spark_decimal_sum_avg`、`test_spark_ansi_view_freeze` 都通过 |
| harness | 第一次只有 `ansi_an_53` 一条 `Unknown error`。我复核了这条查询，两种模式都返回正确的错误类，BE 也没有重启过(N8)。第二次 `RESULT: PASS`,schema 检查 21 项通过 |

## 3 我的抽测(hpdev f1fix,`cycle.sh query`,LEGACY 和 ANSI 两种模式，临时库 rv_b7,用完已删)
- **P9**:`typeof(count(*))`、`typeof(sum/avg/max)`、`typeof(count(*)), count(*)`、空输入的 `typeof(sum)`,都只返回 1 行，值与 `b7/spark-expected.md` 一致。该文件是 Spark 3.5.2 和 4.2.0 的实测结果。
- **P3**:视图 v7 的类型是 `decimal(13,8)`、`tinyint`、`decimal(13,2)`;值是 0.33333333/7/3.00、0.28571429/8/14.00、NULL/9/NULL,与 Spark 一致。
- **P10**:在 Spark 会话里建物化视图,avg 是 6 位小数，列类型 `decimal(11,6)`、`decimal(17,2)`,与直接查询的结果相同。
- 抽测前后，集群上的普通查询都正常。

## 4 遗留(不阻断)
- `%`、`pmod` 等其余隐式 CAST 在视图里同样会丢掉 Spark 类型，还没有逐个核对(审计报告第 9 节)。登记到 phase2-later。
- harness 的 `ansi_an_53` 第一次出现 `Unknown error`,原因不明，只出现过一次。以后再出现就转给审计代理。
- 仍待人决定的:
  - D3:SHOW CREATE MV 显示的是存下的 StarRocks SQL;
  - D4:同步物化视图、增量刷新和无法解析的查询会静默改用原生，是否改为报错;
  - D5:distinct typeof;
  - 准确性方案 A/B/C 的排期。
