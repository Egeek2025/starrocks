# 第 12 批:od-runtime-collector(运行采集插件与 od 执行入口)施工说明

需求负责人 2026-11-21 写，基线 HEAD `0dc9fc8bdf5`(第 11 批)。

## 0 来源与已定事项

- 唯一规格：onedata-platform `.scratch/engine-run-metrics/spec.md`(C1、C2)和 `spec-sr.md`(第 0 节是交给 SR 侧的工作项)。决策编号 D1177–D1206,ADR 0022、0023。
- 人的原话:"给主会话(SR)一个spec"。平台需求负责人已把 spec-sr.md 交给我们实施。
- 放在 port41 的 `contrib/od-runtime-collector/`,和第 11 批同一个分支，提交前缀 `[Feature] od-runtime-collector`,并记进 PORT-NOTES。**fe-core 一行都不改**(D1191)。
- proto 唯一源是 `contrib/od-runtime-collector/proto/od/runtime/v1/od_exec.proto`,内容取 spec.md 的 C1,协议版本 1。**冻结之前如果要改 C1,先回平台需求负责人**,因为 Kyuubi 侧在按同一份 C1 并行实现客户端。
- 我对方案的评审见 `research/od-runtime-collector-review.md`,包括 v1 的 F1–F6 和 v2 的 Q1–Q5。

## 1 分阶段

| 阶段 | 内容 | 依赖 | 部署 |
|---|---|---|---|
| **12.0** | cycle.sh 加插件子命令;插件骨架 | — | 不部署 |
| 12.K0b | 在开发环境 4.1.7 上验证(要向主会话申请共享环境时段) | 12.0 | 开发环境装插件 |
| 12.K0a | 在 hpdev 用 port41 构建验证 | 12.0 | hpdev 装插件，验完卸载 |
| 12.1 SR1 | od 执行入口(C1) | K0 | 装插件 |
| 12.2 SR2 | 采样、GetProfile、Kafka(C2) | SR1 | 装插件 |

本文件先写到 12.0;K0 的结论出来后再补 12.1、12.2。

## 2 第 12.0 阶段

### R1 cycle.sh 子命令(由审计代理加，仿照第 6 批加 `-e` 的做法)

- `plugin-build`:在 hpdev 上用一次性容器(或 FE 构建同一套 maven 环境)构建 `contrib/od-runtime-collector`,产物是 zip,带 sha256 打印。
- `plugin-ut "<类,...>" <tag>`:在 hpdev 上跑插件模块的单测。
- `plugin-install <name>`:**只有在需求负责人回复"同意安装 <name>"之后才能执行**。把 zip 放进集群 FE 的 plugin_dir,执行 `INSTALL PLUGIN`,打印插件状态。
- `plugin-uninstall`:执行 `UNINSTALL PLUGIN`,清理插件目录，打印状态。
- `status` 里加一行，显示插件的安装状态。
- 忙检查和其他子命令共用同一套。

### R2 插件骨架

- 目录结构参照 `contrib/glbk-hive-udf-compat`。用独立的 `pom.xml`,对 fe-core 只做 provided 依赖。
- gRPC、netty、protobuf、kafka-clients 打进 zip 并做 shade(D1180)。版本优先用 FE 现有的或 hpdev 本地仓库里已有的;**hpdev 能不能联网下载依赖，先查清楚**,缺依赖就写进"需要决定"。
- `plugin.properties`,以及一个 `AuditPlugin` 实现(这一阶段只加载配置、打印启动日志)。另加一个适配类的空壳 `FeInternals`,以后读 FE 内部对象的代码都放到这里。
- `proto/od/runtime/v1/od_exec.proto`:内容逐字照抄 spec.md C1,用 protobuf/grpc 插件生成代码。
- 单测先写，先红后绿，至少覆盖:
  - 配置解析：缺项和非法值;
  - 用户名整串规则 `[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}`,包括边界、非法字符、长度上限;
  - proto 的协议版本常量，以及 proto 文件的 sha256 和登记值一致的契约测试(D1190)。
- 在 PORT-NOTES 加一节，讲目录、构建入口，以及 fe-core 不改这一点。

### 12.0 验收

- 插件 zip 在 hpdev 构建成功，单测全部通过，先红有证据。
- fe/、be/、gensrc/ 都是 0 行改动。
- 不安装进集群;12.0 不需要"同意安装"。

## 3 平台确认(2026-11-21,写进 spec.md C1 的"审计"条之后)

- D2:配置按审计给的暂定值。读取顺序：先读环境变量 `OD_RUNTIME_COLLECTOR_CONF` 指向的文件，没有设这个变量时读插件目录里的那份。以 `od.` 开头的未知键要报错。端口 9070,和 Kyuubi 的 `kyuubi.engine.starrocks.od.port` 一致。`token_file` 的默认值只供开发用，到 K4 部署时改成密钥卷里的路径。12.0 的实现已经和这些一致。
- 留给 SR1 做的两条强制要求:
  - ExecuteRequest 里的 `max_batch_rows` 和 `max_batch_bytes` 不能超过服务端上限，超过时截到上限，或者返回 INVALID_ARGUMENT,具体在 SR1 定;
  - `tls.enabled` 一期只接受 false。12.0 已按"保留键"处理，SR1 再核对一遍。
- D4:Kyuubi 那份 proto 副本旁边也放一份同格式的 PROTOCOL,两边都核对 sha256 `d7f4662c…b1e4` 和 version=1。
- D5:Kyuubi 侧用的 protoc 是 3.25.5,满足要求。

## 4 第 12.P 阶段：移植 EXTERNAL USER 补丁(人定 D1208,排在 K0a 之前)

- 补丁源：onedata-platform 的 `deploy/dev/starrocks/patches/0001–0004`。它们是基于 4.1.7 的 `git format-patch` 原始输出，内容不手改;sha256 见同目录 README。
- 我已在临时 worktree 里预检过:port41 HEAD `0dc9fc8bdf5` 上执行 `git am --3way`,4 个补丁全部干净应用。预检用的 worktree 已经删掉。
- 涉及的文件:fe-core 里的 AuthenticationAnalyzer、AstBuilder、LDAPAuthProvider、ExecuteAsExecutor,fe-grammar 里的 StarRocks.g4,fe-parser 里的 ExecuteAsStmt,以及 3 个测试类。这些都是**原生 fe-core 改动**,按 D1208 允许，因为插件本身仍然不碰 fe-core(D1191)。
- 做法：实施者用 `git am --3way` 依次应用 0001–0004,保留原作者和原提交说明，不 squash。然后在 PORT-NOTES 加一节，写明来源、4 个补丁的 sha256 和重放方法，这一节作为单独的 [Doc] 提交。
- 测试：补丁自带测试，所以不需要撤改证明;这一阶段的验收标准是"6 个测试类的用例数不少于 4.1.7 基线，且 0 失败"。
  - 基线:ExecuteAsStmtTest 10、ExecuteAsExecutorTest 16、LDAPMemberOfDirectoryTest 25、LDAPAuthProviderTest 25、PrivilegeCheckerTest 73、SecurityIntegrationPermissionTest 17。
  - 另外再跑一遍 wide、checkstyle,以及 Spark 方言的 test/sql 回归，确认 Spark 方言没受影响。
- 构建名 p1fix,只涉及 FE。部署前写"待部署确认 p1fix"。
- **已知限制**:hpdev 集群没有 LDAP 集成，按补丁 0002 的目录守卫,`EXECUTE AS EXTERNAL USER` 在 hpdev 上一定会被拒。所以 K0a 在 hpdev 上只能验证"拒绝"这条路，以及与身份无关的其他项;成功那条路要放到 K0b(开发环境 4.1.7,有 IPA)去验证。这一点已转给平台需求负责人。

## 5 补充(2026-11-21)

- D1209:Q1793 不再单独讨论，插件按 C1 执行 `EXECUTE AS EXTERNAL USER`。
- K0b 加一项实测：开发环境的 `onedata-sr` 只存在于 LDAP,用它建的插件上下文能否执行 EXTERNAL USER。如果不能，就停下回报，交给人决定。
- SR1 评审时要逐条核对：K0 专用的"以服务账号直接执行"开关已经在正式代码里禁用。

## 6 12.P 的测试冲突(人定 D1210,2026-11-21)

- 冲突的测试是上游的 `VariablePriorityTest.testExecuteAsWithEphemeralUser`,它和补丁 0002 的目录守卫(D1152)冲突。
- 处理：在补丁源分支上把这个测试的目录查询打桩为"能找到",保留原断言"临时用户不套用 user property"。修改出成新补丁 **0005**,0002 不动。`VariablePriorityTest` 加进 README 的基线清单。这项问题由主会话登记 ISSUE、指派修复。
- 0005 出来后，主会话告诉我们路径;port41 用 `git am --3way --keep-non-patch` 重放，再跑 7 个基线类(原来 6 个，加上 VariablePriorityTest),全部通过后 12.P 才算完成。
- 在这之前 K0 照常推进。

## 7 第 12.1 阶段 SR1(2026-11-22 需求负责人，K0 审查通过后开工)

依据：平台 spec.md C1(以当前版本为准，平台已把 K0 的结论写进去)、spec-sr 第 0 节第 3 项，以及本说明第 3、5 节。K0 的结论见 onedata-platform `.scratch/engine-run-metrics/k0/K0a.md` 和 `K0b.md`。

范围(由审计代理写代码、测试和实施者清单，交付 `audit-b12.md` 第 8 节，构建名 `sr1`):
1. **去掉 K0 开关**:K0 专用的"以服务账号直接执行"开关(`od.k0.probe.run_as_service_user_for` 等 `od.k0.*` 键)要从正式代码里删掉，或者让它在正式配置下无法生效。评审时逐条核对(第 5 节)。
2. **Cancel**:取消正在执行的语句，语义按 C1。
3. **type_name 映射**:包括 SHOW 类结果列的 type_name 为空的情况(K0b F4)。
4. **批大小上限**:`max_batch_rows` 和 `max_batch_bytes` 不能超过服务端上限(第 3 节),超过时截到上限，还是返回 INVALID_ARGUMENT,由审计按 C1 定并写明理由。
5. **TLS**:`tls.enabled` 只接受 false。
6. **会话限制**:idle timeout、会话数上限、会话清理，按 C1。
7. **D1213**:每次 OpenSession 复查目录，三态，不缓存，保留 K0b 已验证的行为。
8. **函数修正**:当前 catalog 用 `catalog()`,不用 `current_catalog()`。
9. **版本号**:`server_version_text` 从 FE 的版本类取，取不到时给明确的占位(K0b F4)。
10. **其余 C1 条目**:审计按 C1 逐条对照，缺什么补什么，交付时附"C1 条目 × 实现位置 × 测试"矩阵。

测试:
- 每一项先写测试，并加进 toggle 分项(接着 K 编号往下),撤掉改动后必须变红。
- 拒绝路径按 **D1214**:被模拟对象用不以 `od_` 开头的现有 IPA 账号(比如 `onedata-ops`),不再用 `od_sr_denied`。
- 驱动的每个场景都要把输出落盘(K0b 的证据缺口)。

不改：fe/、be/、gensrc/ 0 行改动;proto 不改(要改先回平台需求负责人);不提交。

## 8 第 12.2 阶段 SR2(2026-11-22 需求负责人，在 SR1 r2 通过、提交 `b9edff78f1c` 之后开工)

依据：平台 spec.md 的 C1(Progress、EngineMetrics、GetProfile;D1215)和 C2(Kafka 运行期事件),spec-sr 第 0 节第 4 项，以及 K0a/K0b 的结论。K0b 第 9 项已确认，审计时 profile 还没生成，所以 GetProfile 要在 Terminal 之后再取。

范围(由审计代理写代码、测试和实施者清单，交付 `audit-b12.md` 第 10 节，构建名 `sr2`):
1. **运行中采样**:只采经 od 入口的查询(D1195)。按 C1 在 Execute 流里推 Progress(PERCENT)和 EngineMetrics,数据取自 `QueryStatisticsInfo` 和 RuntimeProfile 的算子计数。采样间隔是配置项，默认值按 C1。成功结束时 percent 收尾到 100。
2. **GetProfile**:在 Terminal 之后按 od query_id(custom_query_id)从 ProfileManager 取，取不到时按 C1 返回(不要一直是 UNIMPLEMENTED)。
3. **Kafka**:按 C2 发 `PROGRESS_SNAPSHOT`(10 s,只发经 od 入口的查询)和 `QUERY_TERMINAL`(经 od 入口的和直连的查询都发)。
   - 信封各字段、eventId 的格式、stream 取值、sourceMode、queryId 和 key 的规则，逐条照 C2 写。
   - payload 顶层要有 `normalizedState`,值按 D1215 第②条取真实结果，和 Terminal 一致;`errorMessage` 要先脱敏。
   - `payload.starrocks` 的字段来源照 C2 的"字段来源"表。
   - 发送失败不能拖慢或卡住查询：用有界队列，满了就丢弃并计数，放在后台线程发。
   - Kafka 客户端要重定位(relocate)打进插件，不能和 FE 的 classpath 冲突。
4. **审计**:AFTER_QUERY 里的状态和 Kafka 的口径一致，都报真实结果(D1215 第②条)。
5. **清理**:hpdev 树里两个旧文件(`OdExecProbeService.java`、`K0Samples.java`)本机已删，但 sync 不会删 hpdev 上的文件。给 cycle.sh 加一个只读核对加删除的子命令(只删插件目录下本机已不存在的文件，先列出来，确认后再删),或者用别的不违反"只走 cycle.sh"的办法，由审计定。

测试:
- 每一项都先写测试，toggle 接着 K31 往下编号，撤改后必须变红。
- Kafka 信封的样本用平台仓库里现有的真实网关事件样本(平台说 V1 有)，对照字段名和形状;StarRocks 段的取值用 K0a/K0b 抓到的审计原文。
- 脱敏用例要有真实的报错原文。

现场：功能场景要用开发环境。od-kafka 现在是停着的，可以 `docker start` 现有容器(人已放开，见主会话 2026-11-22 的消息)。不新建 topic,如果 `etlmeta_runtime_events` 不存在就 STOP。审计在第 10.5 节写现场清单，格式沿用 8.5。

不改:fe/、be/、gensrc/ 0 行改动;proto 不改(要改先回平台需求负责人);不提交。
