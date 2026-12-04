# 第 12 批 SR1 审查 r1(需求负责人 2026-11-22 01:40)

结论:**不通过，需整改 1 项(R1-1)**。其余全部符合：证据属实，门禁守住，现场 T1–T7 都符合期望。整改只涉及插件内 Cancel 的一处时序，不需要再去开发环境。

## 核对(属实)

- **hpdev**
  - 先红：日志 `/tmp/b12-reverts6.log` 有 28 条 `PLUGIN-REVERT OK`,`NOT RED` 为 0。
  - 单测:`/tmp/b12-sr1-green.log` 结果为 `Tests run: 89, Failures: 0`;OdExecServiceTest 连跑三遍，都是 17/0。
  - 构建:unrelocated 为 0,FE 类为 0。
  - 打包:sr1-pack 的 `sha256sum -c` 两项都 OK。
  - 用 K0 配置安装被拒，原文是 `od.k0.probe.enabled is a K0 probe key: removed in SR1`,卸载后 status 显示 not installed。所以 K0 开关在正式代码里已经禁用(第 5 节要求)。
- **开发环境(01:18–01:25,FE 未重启)**
  - `k0/k0b-sr1/out-sr1.tgz` 里有 9 个场景文件和 INDEX.txt,我逐个看过：
    - T1 身份、`catalog()`、type_name(varchar/bigint/int)都符合;
    - T2 按 D1214,IMPERSONATE 拒绝原文正确;
    - T3 目录守卫拒绝符合;
    - T4 Cancel 结果是 found=false、found=true、CANCELED,`CANCEL_TO_END_MS 71`,之后的 `after_cancel` 执行成功;
    - T5 INVALID_ARGUMENT;
    - T6 四项都符合，其中 reserved 只有 Terminal(D1215)。
  - C1 我自己 diff 过。C3 是用管道直接 diff 的，没有存 after 文件，但实施者会话原文里有 `C3 config diff empty`、`C3 auth diff empty`,可以接受。下次请把 after 文件也存下来。
- **门禁**
  - fe/、be/、gensrc/ 没有改动;proto 没有改动(`d7f4662c…`);没有提交，也没有 push。
  - EXECUTE AS 只有一处调用(`OdExecService.open` → `OdSql.executeAs`),走 FE 的语句路径，没有直接调 ExecuteAsExecutor。
  - 会话槽位和信号量在各条路径上都只释放一次(`drop` 用 `remove(id, s)`,`release` 用 CAS)。
  - Terminal 之前先 release(D1215)。

## R1-1 整改:Cancel 落在"FE 还没建 executor"的窗口里会丢失，Terminal 也会报错状态

代码 `OdExecService.StatementStream`:
- `cancelRequested()` 只在 `fePhase` 为真时调 `fe.cancel` → `ConnectContext.kill(false, msg)`。
- FE 的 `kill(false)` 只会 cancel 当前的 `executor`,见 `ConnectContext.java:1430–1440`;它不设 isKilled,也不留待执行标记。
- 设置 `fePhase = true` 之后，到 `ConnectProcessor` 解析完语句、建好新的 StmtExecutor 之前，有一段窗口。这段时间里 `ctx.executor` 要么为空，要么还是上一条已经结束的语句。

窗口内到达的 Cancel,在 FE 侧什么都不做，语句会照常跑完。可是 `run()` 只要看到 `cancelRequested` 为真，就把 Terminal 标成 CANCELED。后果:
1. Cancel 没有生效，长查询会一直跑到 query_timeout;
2. 对 INSERT 或 DDL 来说，数据已经提交了，客户端却收到 CANCELED。这是错误的终态，平台会据此误报。

窗口的长短取决于解析和分析的耗时。复杂 SQL 或 catalog 元数据慢时，窗口会变长。T4 的语句 sleep 已经在跑，所以 T4 没碰到这个问题。

整改要求(由审计代理写，具体实现由它定，并写明理由):
- **a. Cancel 必须生效。** 窗口内到达的 Cancel 要保证落到这条语句的 executor 上。比如在 fePhase 期间，只要 cancelRequested 为真，就持续或按事件重试 cancel,直到 FE 返回;或者用其他办法。不能改 fe/。
- **b. Terminal 报真实结果。** FE 实际没有取消这条语句时(`s.killed` 为假，且语句成功或失败)，按真实结果报 SUCCEEDED 或 FAILED,不报 CANCELED。只有"FE 开始之前就取消了"和"FE 报告 killed"这两种情况才报 CANCELED。
- **c. 测试。** 新增 K30 并先红：用假 FE 模拟"executor 迟到"(cancel 在 executor 出现之前到达),断言 cancel 最终落到 executor 上;再模拟"cancel 没能取消、语句已成功",断言 Terminal 是 SUCCEEDED。
- 这一项需要平台需求负责人核对是否和 C1 的 Cancel 语义一致:Cancel 之后仍可能收到 SUCCEEDED。我会同时告知平台。

## 小项(随 R1-1 一起改，不单独复审)

- `FeInternals.java:224` 的注释还写着"Only K0b exercises this branch",请改成现在的说法。
- 现场的 C3 请把 after 文件也存下来(以后的 SR2 现场用)。

## 下一步

1. 审计代理按 R1-1 整改并交付 audit-b12 第 9 节。
2. 实施者在 hpdev 上执行 sync、K30 先红、plugin-ut(90)、`plugin-build sr1b`。
3. 不需要再去开发环境：Cancel 的现场路径 T4 已经验证过，这次改动只在插件内部，用单测覆盖。
4. 复审 r2。

## 补记(01:34):平台确认语义

平台需求负责人已同意 R1-1 的整改方向，并在 spec C1 里把 D1215 第②条补写清楚：
- Cancel 尽力而为;
- Terminal 只报 FE 的真实结果;
- Kafka 的 QUERY_TERMINAL 和审计也按真实结果写(SR2 实现时照此)。

K3 客户端在用户取消后会关闭流，不受这次整改影响。
