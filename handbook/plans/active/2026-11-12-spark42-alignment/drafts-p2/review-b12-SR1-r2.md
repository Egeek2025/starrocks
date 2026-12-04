# 第 12 批 SR1 审查 r2(需求负责人 2026-11-22 01:58)

结论:**通过**。R1-1 已整改到位，r1 的其余结论不变(见 `review-b12-SR1-r1.md`)。

## R1-1 复核

- **代码**(`OdExecService.StatementStream`):
  - 收到 Cancel 后立即 kill 一次。之后只要语句还在 FE 里，每 50 ms 重试一次;每次重试都在 `cancelLock` 里先看 fePhase。`fe.run` 返回后，fePhase 在同一把锁里置为假，所以重试不会打到下一条语句上。
  - Terminal 报 CANCELED 只有两种情况：一是语句还没进 FE 就被取消，二是 FE 确实取消了它(`killed` 为真，或者错误原文里带着本语句专属的 kill 文本)。其余都按真实结果报。
  - 收到 Cancel 后，结果行照常发完，不再丢弃。
  - 以上符合 D1215 第②条(平台已澄清)。
- **证据**(hpdev,日志我已复核):
  - sync 69,SYNC OK。
  - K30 撤改后变红的正好是两个新用例;K19 重跑也变红。
  - `/tmp/b12-sr1b-green.log`:`Tests run: 91, Failures: 0`。
  - OdExecServiceTest 连跑 3 遍，每遍 19/0。
  - 构建 sr1b:unrelocated 0,fe classes 0,zip sha256 前缀 `dbd84c678956494c`。
- **小项**:
  - `FeInternals.java:224` 的注释已改。
  - 现场 C3 的 after 快照已补存(`k0/k0b-sr1/after-*.txt`),与 before 做 diff 结果为空，我已复核。
- **门禁**:fe/、be/、gensrc/ 没有改动;proto 没有改动(`d7f4662c…`);没有提交，也没有安装。

## 已知并接受

- 一条长时间解析的语句被取消后，在 coordinator 出现之前,FE 日志每 50 ms 会多一行 `kill query` WARN。
- 现场 T4 已在 sr1 上验证;sr1b 的改动只在插件内部，用单测覆盖，不再去现场。

## 下一步

1. 实施者提交插件代码(N44),然后向平台回报可快进的 HEAD。
2. SR2 派审计代理编写。
