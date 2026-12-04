# 第 12 批 K0 阶段审查 r1(需求负责人 2026-11-21 23:59)

结论:**通过**。K0a(hpdev)和 K0b(开发环境)两部分合起来，覆盖了 spec-sr 第 0 节第 2 项的全部验证项。只有两项不在覆盖范围内:
- 4c 转发 DML:单 FE,不适用;
- 10 调低上报间隔:放到 SR2。

## 核对

- **记录属实**:progress 23:56 的每一项都对照了原始输出(onedata-platform `.scratch/engine-run-metrics/k0/k0b/`、`samples-k0b/`)。
  - 我亲自 diff 了 before/after 的 plugins、fe-config、auth 和 restart 文件，都相同。
  - 三份 K0b 产物的 sha256 与 pack 的一致;S10 的 20 个数原样在 `k0b-open-latency.txt`。
- **门禁**:
  - 只用了 cycle.sh 和 audit-b12 B 节的命令;
  - fe/、be/、gensrc/ 都没有改动;HEAD 仍是 `910457dd2bd`;
  - 没有 push、没有提交;
  - 没有启动任何容器(口令按 N32 取);
  - 没有碰 ambari-smoke;
  - 结束时没有停 FE/CN/HMS。
- **STOP 处理**:23:40(环境没起来)和 23:47(P4/P9)两次 STOP 都停在只读阶段，处理得当。

## 结论文件

- `onedata-platform/.scratch/engine-run-metrics/k0/K0a.md`
- `onedata-platform/.scratch/engine-run-metrics/k0/K0b.md`

两份都附样本目录。

## 发现(详见 K0b.md)

- **F1** IMPERSONATE 策略 `user=od_*` 覆盖了 od_sr_denied。这属于 Ranger 配置，交人定。
- **F2** SR 原生的运行中视图把 od 语句挂在 onedata-sr 名下，平台要以 C3 的 live status 为准。
- **F3** OpenSession p50 约 0.7 秒，原因是 D1213 不缓存。
- **F4** `server_version_text` 显示为 UNKNOWN,并入 SR1;SR1 驱动的每个场景都要落盘。

## 下一步

- SR1 可以开始编码。范围是原清单，加上 F4 的两项。
- 插件代码(contrib/)还没提交，按计划在 SR1 完成后拆分提交。
