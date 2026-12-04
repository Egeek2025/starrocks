# 第 3+4 批审查 r1(需求负责人，2026-11-15 07:57)

结论：**有条件通过**。功能、测试、harness、原生方言安全都已满足门禁;只差性能这一项。性能达标后即可进入提交和原生回归(README 文末"第 3+4 批收尾流程"第 4、5 步)。

## 审查依据
- 独立审查 `review-b3-r1-independent.md`(R1–R16),以及四轮审计修复:`audit-b3-fable.md`、`audit-b3-fable-r2.md`、`audit-b3-r3-flaky.md`、`audit-b3-r4.md`。决定见 notes N26–N41。
- 实施者完成汇报 `progress-b3.md` 的 `## 07:44 完成(性能一项待补)`。
- 我在已部署的 SR 上抽测(FE/BE 是 03:37 部署的审计版):
  - R1:Spark 方言 LEGACY 下 `decimal(38,10)` 的 10/3 得 3.333333,类型 `decimal(38,6)`(修前是 NULL);ANSI 下 1e20 × decimal(38,18) 的 1 正常出值。
  - R3:`x in ('1','2','5')` 在 ANSI 下正常;R7:默认方言 PIVOT 的报错和基线一致。
  - 短路：在 OLAP 表 `spark_t3_perf.big`(其中有 a=0 的行)上，`a <> 0 and 10 div a > 1` 不报错，计数 500;`a = 0 and 10 div a > 1` 报 `DIVIDE_BY_ZERO`,两条都符合预期。
  - LEGACY:`2147483647 + 1` 回绕成 -2147483648,`1/0`、`cast('abc' as int)` 得 NULL,`cast('2020' as date)` 得 2020-01-01(R5)。
  - 原生方言:10/3 得 3.333333333333,`2147483647 + 1` 得 2147483648,`1/0` 得 NULL,和基线一致。
- 改动范围：工作区里 be/fe/gensrc/tools/docs/en 以外的改动都是别人的(docs/zh、docs/ja、handbook)，本批没有碰。

## 已知边界(不阻塞，登记)
1. **WHERE 里的短路只在 OLAP 扫描上成立**。`select ... from values (0),(5) t(x) where x <> 0 and 10 div x > 1` 在 ANSI 下仍然报 `DIVIDE_BY_ZERO`:非 OLAP 扫描不做合并(PlanFragmentBuilder 的 D5/R6 边界)。由 5a 的"解法 A 覆盖所有扫描"解决;在这之前，完成汇报和 docs/en 里要写明这个边界。
2. 溢出报错的文本只有 `overflow`,Spark 原文还带 "Use 'try_add' ..." 的提示。错误类一致，低优先级，登记 phase2-later。
3. 集群的全局变量 `spark_ansi_enabled` 被设成了 `false`,所以 4.2 默认不开 ANSI。这是环境设置，探针都显式设了 ANSI,不受影响。

## 剩余条件
- 性能 14 格按 N41/N33 测完，并达到门禁。ANSI 有格超过 1.05 时，交需求负责人处理。

## 补记(2026-11-15 17:28):结论改为通过
- 原结论里"性能待补"一项已经补完:
  - N33 的 profile 作废，按 N44 的方法在 c6-wn0 上重测;
  - r7(`1f2f978f860`)和 r8(`cfdbe59aff5`)之后,14 格中 13 格不超过 1.05;
  - `ansi:gsum` 为 1.099,人答复"授受"(接受)，记为已知边界。原因是 ANSI 下多一个独立的 Project 节点，原生 FE 的 `ExtractAggregateColumn` 不内联带字面量参数的聚合。
- 本轮还新增两个提交：支持 EXPLAIN ANALYZE/VERBOSE(`175e85bb335`);r7/r8 的 BE 性能优化。harness 四组 PASS。
- 原生回归:
  - FE 受影响子集：基线和分支的失败相同，都是 DNS 环境问题;
  - `test/sql` 原生子集：剩下的 3 个失败在基线上同样失败;
  - 没有分支独有的失败。
- 已知边界在原有三条基础上追加:
  4. `ansi:gsum` 约 1.10;
  5. Spark 方言不支持 `TABLE(generate_series(...))`,会降级到原生解析(N59 期间发现，登记到 phase2-later)。
