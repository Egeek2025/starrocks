# 第 12 批 SR2 审查 r1(需求负责人 2026-11-22 09:55)

结论:**不通过，整改 1 项(R2-1),另有 1 项建议(R2-2)**。现场其余部分符合，环境已复原。

## 核对(属实)

- 现场(09:36–09:42):
  - 我对照了 `k0/k0b-sr2/` 的原始文件：
    - Kafka 事件自己解析了一遍;
    - `out-sr2.tgz` 里的驱动输出;
    - 前后快照。
  - 插件、配置、认证前后 diff 为空;od-kafka 已 `docker stop` 恢复(原是 Exited,退出码 137 变成 143,状态一致);FE、CN、HMS 保持运行;FE 没有重启。
  - 写入 topic 的 offset:before 0:124449、1:129484、2:123880;after 0:124455、1:129490、2:123885,合计 17 条(+6/+6/+5)，和事件数一致。
- 符合 C2 的部分：
  - 运行中进度：T1 两条语句各有 PROGRESS(8 条和 1 条),cpu_nanos 递增，最终 percent 100.0;GetProfile 第 1 次就拿到了 profile 和 top_operators。
  - eventId 是 64 位十六进制，并能按平台算法反算一致(D1216)。
  - T2:FAILED 和 TIMEOUT;T3:CANCELED,`CANCEL_TO_END_MS 1022`,之后的语句正常;T4:两条 FAILED,错误原文里没有 `K0secret`。
  - 直连查询：`sourceMode=DIRECT_STARROCKS`、user=root、没有 progress。
  - 不带 `EXECUTE AS`,不带 SQL 原文;顶层键顺序与样本第 25 行一致。
- 门禁：`fe/`、`be/`、`gensrc/` 没有改动;没有提交;现场用的是 sr2b(`f86f916f…`)。

## 对实施者发现的复核

- **F1 成立，要整改(R2-1)。** T1 第一条 `438e4291…`(count(*),18 秒)没有 QUERY_TERMINAL:
  - Kafka 里只有它的 PROGRESS_SNAPSHOT;间隔 3 分钟的两次消费都没有补发。
  - FE 审计日志里这条语句有 AFTER_QUERY 记录(01:39:31,State=EOF)。
  - FE 日志里没有插件的 WARN 或 ERROR。
  - 同场景里 `sleep(15)` 的 QUERY_TERMINAL 是正常的。
  - 也就是：语句成功结束，审计事件到了，插件却没发结束事件，也没有任何日志。这违反 C2"每条 od 查询都有 QUERY_TERMINAL"，性质是静默丢事件。
- **F2 不成立。** 我解析了事件：FAILED、TIMEOUT、CANCELED 的 `payload` 顶层有 `errorMessage`,和 `payload.starrocks.errorMessage` 内容相同。10.5 T6 第 3 条说的"顶层"是 payload 顶层，事件已经符合。实施者看的可能是信封顶层。请把 `SR2.md` 里的 F2 更正成"符合"。
- **F3 成立，作建议(R2-2)。** `SHOW PLUGINS` 的 Properties 是空的，看不到 `od_kafka_sent/dropped/failed` 等计数。运行中无法观察发送是否丢事件，F1 就是这样没被发现的。
- **F4 不是问题。** `profileAvailable`、`progress` 在 `payload.starrocks` 里，`topOperators` 的项没有 metrics，都与 C2 的 JSON 形状一致。

## 整改

- **R2-1(必须)**:由审计代理查明 438e4291 的 QUERY_TERMINAL 为什么没发出去。
  - 要结合事实找原因：
    - 这条语句和 sleep(15) 的区别：耗时 18 s、有 8 条 PROGRESS、profile 大;
    - 审计事件已经到了;
    - 插件没有日志。
  - 要求：
    - 任何一条 od 语句，只要审计事件到了，就必须发出 QUERY_TERMINAL;拿不到 profile、算 digest 失败，也只缺 topOperators,不能整条丢掉。
    - 所有丢弃或失败的路径都必须写日志(WARN)并计数。
    - 新增先红测试，复现"这类语句丢事件"的路径;代码里查到的原因要写进 10.9 节。
  - 复现不出来、也找不到原因，就停下来告诉我，不要猜。
- **R2-2(建议，随 R2-1 一起做)**:让计数能被观察到。`SHOW PLUGINS` 的 Properties 如果拿不到动态值，就改成定时写日志：每 60 秒一行，只要计数有变化就写一行，包括 sent、dropped、failed、waiting_for_profile。
- 整改后只需要在 hpdev 跑先红、单测、构建(sr2c),然后再申请一次开发环境，只验证 F1 这类场景(T1 第一条)和计数日志，大约 15 分钟。

## 不阻塞

- 样本第 25 行与算法不符，原因未明：现场记录已写明，留给系统测试阶段。
- C6 退出码 137 变 143:od-kafka 停止状态一致，无影响。
- 安装 INSTALL PLUGIN 首次约 4 分钟：原因是容器文件系统(fuse-overlayfs)写入慢，不是插件问题，记入现场注意事项。
