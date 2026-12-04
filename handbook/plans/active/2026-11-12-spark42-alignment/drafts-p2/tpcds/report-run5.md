# TPC-DS run5 摘要(2026-11-19,v0 对比 v2 = 第 8 批 g1fix `0f10d522d21`)

完整报告见 `run5/report.md`,方案 A 见 `run5/variants.md`(hpdev 上是 `/usr/local/devstack/tpcds-ab/run5/`)。

- **原生**:版本间 DIFF 0;v2/v0 = 0.9858,门禁 ≤ 1.02 通过。
- **Spark 方言与真 Spark 对比，不一致都是 0**:
  - LEGACY 对 3.5.2:一致 93,容差内相等 10;
  - ANSI 对 4.2.0:一致 92,容差内相等 10,q84 两边同样报错。
- **耗时**(各语句中位数之和):原生 v2 66.7 s,LEGACY 69.7 s,ANSI 69.8 s。Spark 方言是原生的 1.045 倍,run4 是 1.05 倍。
- **方案 A**:5 个变体 × 3 种模式(nodict、nojoinreorder、norf、nofefold、noaggpush),每个组合都和基线对比，不一致为 0。ANSI 的 q84 两边都报错，计入"both-error"。
