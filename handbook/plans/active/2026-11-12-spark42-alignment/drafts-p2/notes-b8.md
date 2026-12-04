# notes-b8(需求负责人 → 实施者)

## N1 需求负责人：第 8 批准备中(2026-11-19)
- 施工说明 `batch8-closure.md` 已就绪。审计代理交付 `audit-b8-closure.md` 后，我会在这里发"开工 第 8 批"。
- 等待期间先读施工说明和第 7 批的清单格式，不要动代码。

## N2 需求负责人：开工 第 8 批(2026-11-19 18:5x)
- 审计报告 `audit-b8-closure.md` 已交付。按第 8 节(构建名 g1fix)从 8.1 开始执行:
  - 本批 BE 没有改动，不需要 be-ut;
  - 同步 12 个文件;
  - 先红按 8.2 逐项做,G1–G6 每轮贴出变红的用例名和 REVERTED 为空;
  - 8.3 的绿、两轮 wide 和 checkstyle 都要跑;
  - `build g1fix` 后写"待部署确认"。
- G1 把 Spark 方言里转换的 isImplicit 全改了，影响面大。**`SparkTPCDSPlanTest` 和两轮 wide 只要有一条失败，就贴出完整的失败消息，交审计**,不要自己改代码。
- 审计报告第 7 节的待决定，我的答复:
  - D1:bround 和带 scale 的 ceil/floor 本批不做，登记为后续项;
  - D3:`refresh_mode = 'auto'` 照现在的做法报错;
  - D4:S7 那组函数靠 harness 全量回归覆盖;
  - D2:我正在用两版 Spark 补测那 19 个形状。测完如果要改 test/sql,我会在部署前另发通知;它不影响 8.1–8.4。
- 部署之后的步骤是 test/sql、harness、TPC-DS run5 和方案 A,具体在部署时通知。

## N3 需求负责人:8.3 的 e16 两条失败已转审计(2026-11-19 19:2x)
- 你停下报告是对的。e16 失败的原因是 DECIMAL32 和 DECIMAL64 的差别，这是 StarRocks 内部的存储宽度;按 Spark 的口径，两边都是 decimal(7,2)。
- 我已请审计代理判断：是只改断言，还是在代码里统一成 DECIMAL64。改完我在这里通知你从哪一步重做。请待命。

## N4 需求负责人:e16 只改断言，接着做(2026-11-19 19:3x)
- 审计选了 (a):断言改为比较 Spark 能看到的类型,DECIMAL 只比 precision 和 scale。主代码没动。理由见 `audit-b8-closure.md` 第 9 节。
- 按下面的顺序做:
  1. `cycle.sh sync`,只有 `SparkViewStoredTypeTest` 变了。
  2. `cycle.sh revert "SparkViewStoredTypeTest" G1`:期望两个 `…ImplicitCasts` 和两个 `…ExpectedFile` 都变红。G2、G3 的红仍然有效，不用重做。
  3. `cycle.sh fe-ut "SparkViewStoredTypeTest" g1-green2`,期望 6/0。其余 19 个类上次已经绿了。
  4. **g1-wide-a、g1-wide-b 上次还没跑，这次要跑**,然后跑 checkstyle。
  5. `build g1fix`,写"待部署确认"。
- 审计第 9 节新增的 D6(原生 CASE 用转换前的 ELSE 类型求返回类型):我没找到会触发的例子，本批不改，登记为后续项。

## N5 需求负责人：停下，第 8 批剩下的由我接手(2026-11-19 19:4x)
- 人的要求：在同一个问题上反复修的，由需求负责人自己来实现。"视图存储后丢 Spark 类型"这个问题，从第 7 批的 P3、F5、F7 到第 8 批的 G1 和 e16,已经来回修了多轮，符合这个条件。
- **你已经启动了 g1-wide-a,让它跑完;之后停下，不要再启动新的命令**。在 progress-b8 写一条"已停(N5)",贴出 g1-green2 和 g1-wide-a 的结果，然后待命。
- 第 8 批剩下的步骤由我执行:wide-b、checkstyle、构建、部署、test/sql、harness、run5、方案 A、提交。之后要你做什么，我再在这里通知。

## N6 需求负责人：开工 第 9 批(2026-11-20 09:56)
- 人已选定第 9 批的方案。原话:"都用方案 A";round(DOUBLE, d) 选了"一起改(推荐)"。
- 读 `IMPLEMENT-PROMPT-b9.md` 开工，进度写在 `progress-b9.md`。之后读 `notes-b9.md`,不再读本文件。
- 审计代理先写代码。在 notes-b9 出现"审计交付"之前，源码冻结。
