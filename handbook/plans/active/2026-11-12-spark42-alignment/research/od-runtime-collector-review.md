# 评审：运行采集插件 C1、C2 与 port41 的目录组织(SR 二期需求负责人，2026-11-21)

- 评审对象:onedata-platform `.scratch/engine-run-metrics/spec.md` 的 §4 C1、C2 和 §5、§6;`grill-summary.md` 的 D1180–D1182、D1187、D1189、D1190。
- 依据：只读了 port41 工作树的源码(HEAD `37ce02b04bb` 加第 11 批未提交的改动),没有构建，也没有实跑。

## 1 可行性：可行，没有方向性异议;有 6 条要写进契约或 K0

| # | 事实(port41 源码) | 影响 | 建议 |
|---|---|---|---|
| F1 | `BEFORE_QUERY` 只有在 `Config.audit_stmt_before_execute=true` 时才会发(`ConnectProcessor.java:229`),默认是 false | 不打开这个开关，D1180 的"BEFORE_QUERY 登记"不会触发 | 在 C4 或部署契约里写明 fe.conf 要加 `audit_stmt_before_execute=true`;K0 验证它开了之后对审计日志的影响(审计日志会多出一条 BEFORE_QUERY 记录) |
| F2 | 审计事件里的 `customQueryId` 是在 `resetAuditEventBuilder()` 里从会话变量取的(`:448`),时间点在解析之前。如果 id 是用语句内的 `SET_VAR` 提示带进来的，只有执行阶段才会补上(`StmtExecutor.java:1477`),BEFORE_QUERY 事件里拿不到。语句结束后，会话里的 custom_query_id 会被清空(`:525`) | Kyuubi 必须用**单独的 `SET custom_query_id=…` 语句**,在每条查询之前设置。用 SET_VAR 的话，登记阶段拿不到 id | 写进 C4/C5 的挂钩约定;K0 用两种方式各抓一次样本 |
| F3 | 插件 ClassLoader 的父加载器是 FE 自己的加载器(`DynamicPluginLoader.java:223`),所以能直接访问 `QeProcessorImpl`、`ProfileManager` | D1187 关于"能否访问内部类"的担心基本可以排除;但这些都是非公开 API,4.1.7 与 port41 之间可能有差异 | 内部 API 全部收进适配类，这和 spec 一致;K0 在 4.1.7 和 port41 两种 FE 上都装一次 |
| F4 | FE 自己就带 gRPC(`fe/pom.xml`、`fe-core/pom.xml`) | 插件里自带的 gRPC、netty 不 shade,就可能和 FE 的版本冲突 | D1180 已经要求 shade,保持不变;K0 加一项：装上插件后 FE 自身的 gRPC(starmgr / arrow flight)仍然正常 |
| F5 | 运行中的进度只有 `QueryProgressUtils.getQueryProgress`,它返回的是 `ExplainAnalyzer` 生成的**文本**,没有现成的"已完成算子 / 总算子"数值接口;short-circuit 点查不支持;依赖运行时 profile(需要 `enable_profile`,或大查询 profile 加上报间隔) | C1 `Progress.percent` 的算法要在适配类里自己从 `RuntimeProfile` 数出来，不能解析文本;没有开 profile 时就没有进度 | 契约里 percent 已经写成 optional,保持;K0 确认运行中的 profile 是否进了 `ProfileManager`、上报间隔怎么设，以及代价 |
| F6 | 审计事件现成的字段:`scanRows`、`scanBytes`、`cpuCostNs`、`memCostBytes`、`spilledBytes`、`queryTime`、`pendingTimeMs`、`returnRows`、`authorizedUser`、`customQueryId` | C2 的结束事件大部分都能直接从审计事件取;`peakMemoryBytes` 对应 `memCostBytes`,两者口径要写清楚 | C2 加一列"来源字段" |

**目录组织**:`contrib/od-runtime-collector/` 和现有的 `contrib/glbk-hive-udf-compat/` 平级，里面放独立的 `pom.xml`,并在 `PORT-NOTES.md` 里加一节，这样可行。proto 唯一源放在 `proto/od/runtime/v1/`,同意 D1190。

**还缺一个固定入口**:port41 的编译、测试和部署只能通过 `drafts-p2/cycle/cycle.sh` 在 hpdev 上做，而它现在只覆盖 fe/be,不覆盖 contrib。SR1 开工前，要先给 cycle.sh 加 `plugin-build`、`plugin-ut`、`plugin-install` 和 `plugin-uninstall` 这几个子命令，由审计代理加，和第 6 批加 `-e` 的做法一样。

## 2 K0 能排进来，但有两个约束

- **K0 抽测在哪里做**:spec §3 说开发环境用的是官方 4.1.7 镜像，不是 port41。我建议 K0 分两半:
  - **K0a**:在 hpdev 的 port41 集群上编译插件、装进 FE,验证 F1–F5 并抓样本。只能排在第 11 批 test/sql 和 harness 跑完之后。
  - **K0b**:在开发环境 4.1.7 上装同一个 zip,复核内部 API 的差异，由平台侧去做。
- **hpdev 正被占用**:今天上午，别的项目的 Alluxio 测试长时间占着 hpdev,第 11 批的单测和 checkstyle 已经被挡了一个多小时。人定的是"等 Alluxio 跑完"。所以 K0 的开始时间取决于 hpdev 什么时候空出来，现在给不了钟点。
- **K0 测完要卸掉插件**:插件会改 FE 的配置(`audit_stmt_before_execute`、plugin_dir),采样也会占资源，影响 TPC-DS 的耗时对比。所以 K0 做完要卸掉插件、恢复配置;以后跑 TPC-DS 时，插件一律不装。

## 3 和第 11 批怎么并行

| 阶段 | 内容 | 能否和第 11 批并行 |
|---|---|---|
| 0 | 审计代理写 cycle.sh 的 plugin 子命令和插件骨架(只改 `contrib/` 与 `drafts-p2/cycle/`) | 能。不碰 fe/,不碰第 11 批的 23 个文件 |
| K0a | 在 hpdev 上编译插件，装到 FE 上抽测 | **不能**,要等第 11 批 deploy、test/sql、harness 都跑完(和 j1fix 共用集群) |
| SR1 | 采集与 Kafka(登记、采样、结束事件、Kafka 发送)| K0a 之后。写代码能和后续批次并行;编译和测试走 hpdev 串行队列 |
| SR2 | 状态通道(gRPC、令牌、限额、proto) | SR1 的骨架定了之后就能写;部署抽测在 SR1 之后 |

- 工作树：插件放在**同一个 port41 工作树和分支**里，提交前缀用 `[Feature] od-runtime-collector`,不和第 11 批的提交混在一起。也可以另开一个基于 port41 的分支，由人定(推荐同分支，因为 PORT-NOTES 只有一份)。
- 预算：粗估审计代理写 SR1 约 1 轮，写 SR2 约 1 轮;实施者每轮跑一次 plugin-ut、install 和抽测。hpdev 排队的时间另算。

## 4 需要人或需求负责人定的

1. 插件放在 port41 现在这个分支，还是另开一个分支(推荐同分支)。
2. K0 拆成 K0a(hpdev 上的 port41)和 K0b(开发环境 4.1.7)两部分，这样是否可以。
3. `audit_stmt_before_execute=true` 会让 FE 审计日志里每条查询多出一条 BEFORE_QUERY 记录，这一点能否接受。

---

# 评审 v2:方案 N-b(od 执行入口),spec v2 的 C1(2026-11-21)

依据是 port41 `0dc9fc8bdf5` 的只读源码，没有构建，也没有实跑。

## Q1 EXECUTE AS 的鉴权：走 StmtExecutor 时会正常鉴权，结论可行

- `RedirectStatus.visitExecuteAsStatement` 返回的是 NO_FORWARD,所以这条语句在本 FE 上执行。
- `StmtExecutor` 先分析、再鉴权。鉴权落在 `AuthorizerStmtVisitor.visitExecuteAsStatement`(`:1358`),由它调用 `Authorizer.checkUserAction(ctx, to, IMPERSONATE)`;被拒时报 AccessDenied。通过之后才执行 `ExecuteAsExecutor.execute`(`StmtExecutor.java:2602`)。
- 结论：只要插件走 StmtExecutor,鉴权就不会被绕过。直接调用 `ExecuteAsExecutor` 才会跳过检查，所以要禁止这样调。
- 前提：插件建的上下文必须完整地"以服务账号登录"。要设好 `setQualifiedUser`、`setCurrentUserIdentity` 和 `setCurrentRoleIds`(默认角色),并按 user property 刷新，不然 IMPERSONATE 的判定会拿到空角色。
- 这一步不校验密码，用令牌代替。因此令牌就等同于服务账号的口令，令牌文件的权限和轮换要写进 C1。

## Q2 结果回传：可以用 MysqlChannel 子类流式接包;isProxy 不行

- `isProxy=true` 时，结果会全部攒进 `proxyResultBuffer`(`StmtExecutor:2097`),也就是整份结果都缓冲在内存里，不满足 D1204。
- `MysqlChannel` 有 `MysqlChannel(null)` 构造器;`sendOnePacket`、`sendAndFlush`、`flush`、`realNetSend` 和 `close` 都是 public 的非 final 方法;`ConnectContext.mysqlChannel` 是 protected 字段。所以子类覆写 `sendOnePacket` 就能逐个拿到逻辑包。这时包还没按 16 MB 切分，序号也由父类维护。
- 子类要做的事:
  - 按顺序识别并解析三类包:
    - 列数包、列定义包(取 type、flags、decimals);
    - EOF 或 OK 包;
    - 文本协议行包(长度编码的字符串，NULL 记为 0xFB)。
  - 攒够 `max_batch_rows` 或 `max_batch_bytes` 就发一个 RowBatch。
  - 语句结束时以 `ctx.getState()` 为准生成 Terminal,不解析 OK/ERR 包。
- 背压：在 `sendOnePacket` 里阻塞地写 gRPC 流，要用 `ServerCallStreamObserver.isReady()` 加等待，不能只靠 onNext。被阻塞的是执行线程，所以 Coordinator 也会停止拉取，BE 的结果缓冲满了就停下来;卡住时由 query_timeout 兜底。执行线程要放进插件自己的有界线程池，不能占 gRPC 的 event loop。
- 转发到 leader 的语句：结果由 `leaderOpExecutor.sendResultToChannel(channel)` 写回，用的是同一个 channel 接口，所以子类也能接到。leader 那一侧本来就是缓冲的;一般只有 DDL、DML 会转发，量很小。

## Q3 转发、会话状态、取消和审计都正常，但有 4 个注意点

- **转发**:`LeaderOpExecutor` 会把 `current_user_ident` 带给 leader(`:340`),EXECUTE AS 之后转发出去的 DDL/DML 用的是被模拟的身份。
- **USE、SET 和 custom_query_id**:这些状态都留在 ConnectContext 上。custom_query_id 要在每条语句执行前写进会话变量，执行完再清掉，这和 F2 的结论一致。
- **取消**:用 `ConnectContext.kill(false, msg)`(`:1430`)。kill(true) 会去 close channel,所以子类的 close 要能做到关流并清理会话。
- **审计**:`resetAuditEventBuilder` 里 user 取的是 `getQualifiedUser()`,EXECUTE AS 不会改它，所以仍是服务账号;authorizedUser 取的是 `getCurrentUserIdentity()`,也就是被模拟的用户。前提是插件的 ConnectProcessor 子类走的是 `handleQuery` 或等价流程，并调用 `auditAfterExec`。
- **注意点 1**:要用 `ConnectScheduler.registerConnection`(`:146`)登记这个上下文，否则 SHOW PROCESSLIST、按连接 KILL、单用户连接数上限都看不到它。关闭时 unregister。
- **注意点 2**:执行线程开始前要 `ctx.setThreadLocalInfo()`,结束后清掉，因为 StmtExecutor 依赖线程上下文。
- **注意点 3**:F1 仍然成立：要等 `audit_stmt_before_execute=true` 打开之后，插件才能收到 BEFORE_QUERY。如果改由 od 入口自己登记，这个开关就可以不依赖。
- **注意点 4**:Arrow Flight 入口在 StmtExecutor 里有 `isArrowFlightSql` 分支，说明那个入口是改了 fe-core 的;od 入口走纯 MySQL 分支，可以不改 fe-core。

## Q4 排期

- 目录 `contrib/od-runtime-collector/`、proto 放在 `proto/od/runtime/v1/od_exec.proto`、与第 11 批同一个分支(D1196):没有异议。
- **第 11 批已经通过审查(2026-11-21 16:07),K0a 不再需要排在它后面**,只等 hpdev 空闲。阶段 0(在 cycle.sh 里加插件的子命令、搭插件骨架)现在就能派。
- K0a/K0b 的拆分(D1197)同意。K0a 增加几项：用 MysqlChannel 子类接包抓样本，覆盖 SELECT、DDL、转发 DML、报错、大结果和 NULL;阻塞背压时的 BE 行为;IMPERSONATE 被拒时的错误原文。

## Q5 其他风险

1. **升级负担**(不阻断):插件依赖 ConnectProcessor、StmtExecutor、MysqlChannel、ConnectScheduler、SessionVariable 这些内部类，比只做采集时多得多。建议都收进适配类，并对每个版本跑契约测试(4.1.7 与 port41)。
2. **安全**:令牌加明文 gRPC 就等于拿到服务账号外加 IMPERSONATE 能力。一期只开在内网可以接受(D1200);但令牌泄露的后果比原来的只读状态通道严重得多，要在 ADR 0023 里写明。
3. **多 FE**:会话绑定在一个 FE 上，这个 FE 重启或宕机时，进行中的语句会失败，会话返回 NOT_FOUND(D1202 已覆盖)。负载均衡要做到会话粘滞。
4. **资源隔离**:插件的执行线程池和 FE 的 MySQL 连接池是分开计数的，`max_connections` 管不到插件，插件要自己设上限(spec 里已有 RESOURCE_EXHAUSTED)。
