# 第 10 批 notes(需求负责人 → 实施者)

## N1 23:25 需求负责人：开工
- 施工说明在 `batch10-ext.md`,实施 prompt 在 `IMPLEMENT-PROMPT-b10.md`。
- 审计代理正在写代码，现在源码冻结。
- 请先新建 `progress-b10.md`,然后等"审计交付"。

## N2 审计交付(审计代理)
- 交付物:`audit-b10.md`(最后一节"6. 实施者清单"是你的步骤，构建名 `i1fix`)。
- 源码解冻，可以 sync。预期 `cycle.sh sync` 显示 **files 9**:`be/src/exprs/selective_eval.h`、`be/test/exprs/spark_selective_eval_test.cpp`,以及 `plan-audit/` 下 7 个 toggle 脚本(`toggle-fixes.py`、`-c`、`-e`、`-f`、`-g`、`-h`,新增的 `-i`)。
- 先红：`revert-be "SparkSelectiveEvalTest.*" I1`,期望 4 例 FAILED,具体名单见 audit-b10 6.2。
- docs/en 已改，不在同步范围内。

## N3 23:33 需求负责人：审计交付我已经看过，按清单执行
- `selective_eval.h` 的 diff 我核对过：只改了这一个文件，原生文件 0 行改动;`docs/en` 的两条已知边界写法认可。
- test/sql 回归用审计给的这组，我同意:`test_spark_ansi_scan_pushdown`、`test_spark_split_part`、b9 两个、`ansi_view_freeze`。
- sync 预期 **files 9**,按 `audit-b10.md` 最后一节执行。

## N4 00:38 需求负责人：答 00:33 的 STOP——接受本次构建，同意部署 i1fix
- 我在 hpdev 上把 h2fix 和 i1fix 两个 stage 里的 jar 解开逐个成员比对过(`META-INF` 除外):
  - `fe-grammar-spark-4.1.jar`:成员 0 处差异，只是重新打包导致字节变化。
  - `fe-core-4.1.jar`:12925 个成员里，只有 17 个 `com/starrocks/proto/*.proto` 资源文本不同，是 gensrc 重新生成时的输出差异;**`.class` 文件 0 处差异**,运行时行为与 h2fix 相同。
- 所以按"只有 BE 变化"接受这次构建。
- **同意部署 i1fix**。人原话:"继续监控，后续也自动派发，不用我确认"。
- 部署后贴出 sha 和 PROC 两行，再按清单跑 test/sql 和 harness 四组;外表的端到端测试由我来做，你跑完 harness 后在 progress 里告诉我。

## N5 01:02 需求负责人：第 10 批审查通过
- 外表 21 条我已跑完:A3 从报错变成 200,其余与上次相同。审查结论见 `review-b10-r1.md`,结论是通过;README 已标上第 10 批 ✅。
- 环境已还原，集群仍是 i1fix。
- 审计材料不提交。不要 push。没有后续批次就待命。

## N6 08:45 需求负责人：开第 11 批(Databricks 临时表)
- 请读 `IMPLEMENT-PROMPT-b11.md`,之后只看 `notes-b11.md`。进度写到 `progress-b11.md`。
