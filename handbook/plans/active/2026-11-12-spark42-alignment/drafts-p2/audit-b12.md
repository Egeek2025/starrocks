# 第 12 批审计:od-runtime-collector 12.0 阶段(cycle.sh 插件子命令、插件骨架)

审计代理，2026-11-21。基线 HEAD `0dc9fc8bdf5`。施工说明见 `batch12-od-collector.md`;规格见 onedata-platform `.scratch/engine-run-metrics/spec-sr.md` 第 0 节、`spec.md` 的 C1/C2,三份都只读;评审见 `../research/od-runtime-collector-review.md` 的 v1(F1–F6)和 v2(Q1–Q5)。

本批没有编译，没有跑测试，没有提交，没有部署。fe/、be/、gensrc/ 都是 0 行改动(`git diff --stat HEAD -- fe be gensrc` 为空)。docs/zh、docs/ja、`BE/` 和别人的 handbook 文件都没碰。

**需要说明的一处越界**:我在本机执行过一次 `bash cycle/cycle.sh`(不带参数，只为看帮助文字)。脚本开头有一行无条件的 `ssh hpdev "mkdir -p $CY"`,所以这次实际上对 hpdev 做了一次 `mkdir -p`。这个目录本来就存在，没有其他副作用，但它违反了"不 ssh 到 hpdev"。之后我没有再运行 cycle.sh,只用 `bash -n` 检查语法。

## 1. 结论

| 项 | 结论 |
|---|---|
| R1 cycle.sh | 加了 6 个子命令:`plugin-deps`(只读的依赖检查，见 2.1)、`plugin-ut`、`plugin-revert`(撤改即失败)、`plugin-build`、`plugin-install`(要在 notes-b12 里出现"同意安装 <name>"之后才执行)、`plugin-uninstall`。`status` 末尾加了一行插件状态。PREFIXES 加了 `contrib/od-runtime-collector/` 和 `toggle-fixes-k.py`,`target/` 不同步。帮助文字已同步，`bash -n` 通过 |
| R2 插件骨架 | 放在 `contrib/od-runtime-collector/`,用独立的 pom:<br>· 编译时依赖集群正在用的 `output/fe/lib/fe-core-4.1.jar`、`fe-spi-4.1.jar`(system scope,不打包);<br>· grpc-netty-shaded、grpc-protobuf/stub、protobuf-java、Guava、kafka-clients 都打进包，并整体 relocate 到 `com.onedata.sr.collector.shaded`;<br>· 带 `plugin.properties` 和默认配置文件;<br>· `OdRuntimeCollectorPlugin`(AuditPlugin)本阶段只加载配置、打印启动日志，不接收任何审计事件，也不开端口;<br>· `FeInternals` 是空壳;<br>· proto 逐字照抄 C1,并有协议登记文件 `PROTOCOL` |
| 版本 | 一律用 FE 自身用的版本(`fe/pom.xml`):grpc 1.76.0、protobuf 3.25.5、kafka-clients 3.9.1、log4j 2.19.0。构建插件的版本见 2.1。hpdev 上有没有这些依赖我没能直接查(见 2.1),由实施者第一步跑 `plugin-deps` 查清 |
| 测试 | 3 个测试类，共 22 例(见第 4 节)。用户名规则的样本取自 Kyuubi commit 4048ecf9b 的 `SessionInitSqlSuite`,原样照搬，是真实回归样本，不是手写替身 |
| 先红 | 新建 `plan-audit/toggle-fixes-k.py`,有 K1–K8 八项，每个用例至少对应一项;用 `cycle.sh plugin-revert` 逐项撤改。本机自测过 off/on 的幂等性和 sha1 一致，K8 撤改后的 proto 也用本机 protoc 3.21.12 检查过能解析 |
| proto | sha256 `d7f4662c14535d2389d2a96bf494730b1371c1d4055810b54287deb6e0b9b1e4`,协议版本 1。内容与 spec.md 第 37–146 行逐字一致，也与 spec-sr.md 里的副本逐字一致(diff 为空)。本机 protoc 解析通过 |
| 同步文件数 | **24**:`contrib/od-runtime-collector/` 下 15 个，toggle 脚本 9 个(`toggle-fixes.py`、`-c`、`-e`、`-f`、`-g`、`-h`、`-i`、`-j`、`-k`)。PORT-NOTES、audit、notes 不同步 |

## 2. 设计理由

### 2.1 hpdev 的 maven 能不能联网、依赖从哪来

我没有登录 hpdev(约束不允许 ssh),下面是从现有记录里能确定的事实:

- 容器直连外网不通;FE、BE 的 maven 都用 `-s /m2/repository/.r5b-settings.xml`,里面配的是 nexus 镜像。见 `wp7/02-build.sh` 的注释:"java-extensions 的 maven 改用 nexus 的 settings,容器连不上外网"。
- 走 nexus 能在线下载：第 5b 批的 B14 去掉 `-o` 后在线跑通了(progress-b5b 的 N54)。
- hpdev 的本地仓库是宿主机的 `/usr/local/devstack/maven/repository`,挂进容器的 `/m2/repository`。
- FE 的构建只做 `package`,不做 `install`,所以 `/m2` 里**多半没有** `com.starrocks:fe-core:4.1`。

由此定的版本和做法:

- **FE 依赖**:不走 maven 仓库，用 system scope 直接指向本树 `output/fe/lib` 里的 jar,也就是集群正在跑的那份 FE。这样插件一定是对着它要装进去的 FE 编译的，也不会往共用的 `/m2` 里装 fe-core,影响别的树。
- **运行依赖**:用 FE 自己用的版本(grpc 1.76.0、protobuf 3.25.5、kafka-clients 3.9.1、log4j-api 2.19.0)。这些都是 FE 构建本来就会解析的，hpdev 的 `/m2` 里很可能已经有。
- **构建插件**:protobuf-maven-plugin 0.6.1、os-maven-plugin 1.7.1、protoc 3.25.5(exe)、protoc-gen-grpc-java 1.76.0(exe)、shade 3.5.1、assembly 3.6.0、compiler 3.13.0、surefire 3.2.5、junit 5.10.2。这几个都在 dev03 的本地仓库里有(`~/.m2/repository` 能列出来),但**FE 构建不会用到其中的 protoc、grpc 生成器、shade 和 assembly**,所以 hpdev 上有没有，取决于 nexus 能不能代理到中央仓库。
- **确认手段**:`cycle.sh plugin-deps` 是只读检查，会列出:
  - FE lib 里那两个 jar 在不在;
  - `/m2` 里 13 个关键坐标各自 HAVE 还是 MISSING;
  - `mvn dependency:resolve` 和 `dependency:resolve-plugins` 经 nexus 能不能解析;
  - 两个 exe 能不能 `dependency:get`。

  实施者在 sync 之后、先红之前先跑它，有缺的就 STOP(见第 5 节 D1)。

### 2.2 shade 的范围

- **为什么整体 relocate**:插件的类加载器是 `URLClassLoader(插件 jar, FE 加载器)`,父优先(`DynamicPluginLoader.java:223-226`)。FE 自带 io.grpc、com.google.protobuf、Guava、kafka-clients,不 relocate 的话，插件加载到的会是 FE 的版本(F4)。所以整体 relocate 这些包:`io.grpc`、`com.google`(protobuf、Guava、Gson、common protos、各种注解)、`io.perfmark`、`org.apache.kafka`、animal_sniffer。
- **ServicesResourceTransformer**:gRPC 用 ServiceLoader 查找 transport、name resolver 和 load balancer,改了包名之后 META-INF/services 也要跟着改写，所以加了这个 transformer。
- **不打包的**:kafka-clients 依赖的 zstd-jni、snappy-java、lz4-java,以及 slf4j-api,都排除在外。前三个带 JNI,relocate 之后本地库就加载不了;排除后在父优先规则下用的是 FE 自带的那份。
- **netty 的本地传输**:grpc-netty-shaded relocate 之后，epoll/tcnative 本地库的名字对不上，会退回 NIO。一期在内网、不开 TLS,这可以接受;K0a 记录启动日志里的 transport。
- **构建时自查**:`plugin-build` 会打印两个计数，期望都是 0:
  - shaded jar 里残留的未 relocate 类(`io/grpc`、`io/netty`、`io/perfmark`、`com/google`、`org/apache/kafka`);
  - 被误打进去的 `com/starrocks` 类。

### 2.3 配置

- **配置文件位置**:优先读 FE 进程的环境变量 `OD_RUNTIME_COLLECTOR_CONF` 指向的文件;没设这个变量时，读插件目录里的 `od-runtime-collector.conf`。zip 里带的是开发环境的默认值;令牌文件只写路径，不进 zip,这一阶段也不读它的内容。
- **解析规则**:
  - 值先 trim;可选键留空就用默认值;
  - `od.` 开头但不认识的键报错，防止键名拼错后悄悄退回默认值;
  - 所有问题一次性列出来;
  - `od.exec.tls.enabled=true` 报"保留，一期不支持"(D1200)。
- **配置项**:12.0 只解析、不使用，列出来是为了让 SR1、SR2 有处可放。键名和默认值不在 C1/C2 里，交给 C4 确认(第 5 节 D2):
  - `od.exec.port` / `bind_host` / `token_file` / `service_user` / `tls.enabled` / `max_sessions` / `max_running_statements` / `idle_timeout_ms` / `max_batch_rows` / `max_batch_bytes` / `progress_interval_ms`;
  - `od.cluster_id`;
  - `od.kafka.bootstrap_servers` / `topic` / `snapshot_interval_ms`。
- **生效时机**:配置非法时 `init` 抛 PluginException,`INSTALL PLUGIN` 会带着问题清单失败。

### 2.4 用户名规则

`[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}`,用 `Matcher.matches()` 整串匹配。Kyuubi 的 Scala 写法是 `^...$`,如果用 find 去匹配，`$` 会放过末尾的换行;Java 这边用 matches,`"a\n"` 不会通过，有专门的用例覆盖。`requireValid` 报错时不回显被拒的名字。

### 2.5 proto 的唯一源和登记

- **唯一源与登记文件**:`proto/od/runtime/v1/od_exec.proto` 是唯一源;`proto/od/runtime/v1/PROTOCOL` 登记 `version=1` 和 `sha256=...`。
- **常量**:`OdExecProtocol` 里有 `VERSION`、`PROTO_SHA256`、`VERSION_HEADER="od-exec-version"`。
- **契约测试**:检查三件事：文件的 sha256 等于登记值;常量等于登记值;生成代码与 C1 一致(5 个方法的全名、Execute 是 server streaming、ExecuteEvent 的字段号 1/2/10–14、`State.TIMEOUT=4`)。
- **Kyuubi 副本**:建议照同样的格式登记，并跑同样的检查(第 5 节 D4)。

## 3. 改动清单(sha1 前 12 位)

| 文件 | 行数 | sha1 |
|---|---|---|
| `contrib/od-runtime-collector/.gitignore` | 1 | `4bcdd0ef500e` |
| `contrib/od-runtime-collector/pom.xml` | 235 | `8840e53abd1a` |
| `…/proto/od/runtime/v1/od_exec.proto`(sha256 `d7f4662c…b9b1e4`) | 110 | `09a96cbe578e` |
| `…/proto/od/runtime/v1/PROTOCOL` | 4 | `627e60265edb` |
| `…/src/main/assembly/plugin-zip.xml` | 26 | `dbaab0ee1b93` |
| `…/collector/CollectorConfig.java` | 302 | `3d238237330d` |
| `…/collector/FeInternals.java` | 17 | `e76b794f16a2` |
| `…/collector/OdExecProtocol.java` | 27 | `240ab8b28689` |
| `…/collector/OdRuntimeCollectorPlugin.java` | 87 | `8c05885dca22` |
| `…/collector/UserNames.java` | 34 | `681c160f4820` |
| `…/src/main/plugin/od-runtime-collector.conf` | 27 | `811c1d9470fc` |
| `…/src/main/plugin/plugin.properties` | 8 | `5722522e7a1b` |
| `…/test/…/CollectorConfigTest.java` | 186 | `2949a1f7b2fc` |
| `…/test/…/OdExecProtocolContractTest.java` | 93 | `3a18fe990bca` |
| `…/test/…/UserNamesTest.java` | 83 | `8b20b2b3527d` |
| `$D/plan-audit/toggle-fixes-k.py`(新) | — | `80119f3ae351` |
| `$D/cycle/cycle.sh` | — | `f7fcd506a0df` |
| `PORT-NOTES.md`(末尾加一节 "od runtime collector plugin") | — | `4fd096b99893` |

## 4. 测试与撤改

| 类(例数) | 覆盖 | 撤改项 |
|---|---|---|
| `UserNamesTest`(6) | Kyuubi 4048ecf9b 的接受样本 5 个、拒绝样本 11 个;长度 1/128/129;首字符;整串匹配(末尾 `\n`、`\r\n`、前后空格、`\0`、反引号);只认 ASCII(é、全角、中文、零宽空格);报错不回显名字 | K5(`matches` 改成 `find`)。只有 `testOnlyAscii` 里不含 ASCII 字母的那几例在撤改后仍然是绿的，零宽空格那例会变红 |
| `CollectorConfigTest`(12) | 默认值;trim 和"空值即默认";缺必填项(一次报全);越界;格式不对;多个问题一起报;`od.` 下的未知键;TLS 保留;zip 里的默认配置能加载;load 报错带文件名;summary 不含秘密;环境变量优先 | K1 缺项、K2 范围、K3 未知键、K4 TLS;K5 会让 `testValuesOfTheWrongForm` 变红 |
| `OdExecProtocolContractTest`(4) | 文件与登记一致;常量与登记一致;生成的服务与 C1 一致;字段号与 C1 一致 | K6(常量 sha256 置空)、K7(版本置 0)、K8(改 proto 不登记)。后两例守的是构建(protoc 插件、relocate),没有撤改项，是补测 |

撤改项都能编译。K1 是注释掉一行;K2–K4 把条件换成 `false`;K5 把 `matches()` 换成 `find()`;K6、K7 改常量;K8 在 proto 的分号前加一个空格，proto 仍合法，本机 protoc 已验证。

先红的失败原因都是"行为不符"，不是编译错误：测试和实现是同时交付的，靠撤改得到红态，这是 AGENTS.md 里"撤改即失败"的做法。实施者第一次 plugin-ut 跑出来的是绿;红态证据由 `plugin-revert` 的 8 轮给出。

本机自测:K 全量 off 两次、on 两次;K1–K8 逐项 off/on。contrib 下所有文件的 sha1 都与自测前一致，没有 REVERTED 残留。

## 5. 需要决定

- **D1 hpdev 的依赖**(先由实施者用 `plugin-deps` 查实)。
  - 如果 nexus 拿不到 protoc/grpc 的 exe,或者拿不到 shade/assembly 插件，推荐把 dev03 本地仓库里对应的目录打包交给人传过去。这几个目录都远小于 50MB,也可以直接 rsync,但这一步要人批准。
  - 替代：改用 hpdev 上 StarRocks thirdparty 里的 protoc(`protocExecutable`)。grpc 生成器仍然需要单独提供。
- **D2 配置键、默认值和端口**。键名、默认值(端口 9070、`max_sessions` 64、`max_running_statements` 16、`idle_timeout_ms` 22200000 即 6 h 10 min、批量 1024 行或 1 MiB、进度 2 s、快照 10 s),以及配置文件的位置(环境变量优先，否则读插件目录),都不在 C1/C2 里。请平台需求负责人在 C4 里确认，尤其是端口号要和 Kyuubi engine 侧约定一致。
- **D3 编译时依赖的 FE jar**。现在用 system scope 指向 `output/fe/lib`,也就是集群正在跑的那份。代价是 `output/` 必须先有一次构建，hpdev 上早已满足。替代：先 `mvn install` fe-core 到共用的 `/m2`,但这样会影响其他工作树，所以不推荐。
- **D4 Kyuubi 副本的登记格式**。建议 Kyuubi 侧也放一份同格式的 `PROTOCOL`(`version=1`、`sha256=d7f4662c…`),跑同样的 sha256 加版本测试。C1 的头注释写的是"服务端在 response header 返回自身版本",header 名 `od-exec-version` 已经做成常量。C1 本身不用改。
- **D5 一个兼容性提示，不改 C1**。C1 用了 proto3 的 `optional` 字段，要求 protoc 3.15 及以上(本插件用 3.25.5)。Kyuubi 侧生成代码时要用同样满足这个要求的 protoc。

## 6. 风险

- **R1 没有编译过**。pom 的插件组合、system scope 加 shade 的行为，以及生成代码的类名(`com.onedata.runtime.v1.OdExecGrpc`、`ExecuteEvent`、`State`),都是按惯例推出来的，第一次 plugin-ut 才能证实。如果有编译错误，贴原文。
- **R2 测试会加载插件类**。`CollectorConfigTest.testTheConfigFileOfTheEnvironmentWins` 会加载 `OdRuntimeCollectorPlugin`,这需要测试 classpath 上有 FE jar(system scope 会带上)和 log4j-api。没有 log4j-core 时 log4j 只打一条警告。
- **R3 kafka-clients relocate 之后的反射**。kafka 用字符串形式的类名做序列化器配置，shade 会改写看起来像类名的字符串常量。12.0 不用 Kafka,SR2 用它时要做冒烟测试。
- **R4 netty 本地传输**。见 2.2,会退回 NIO。

## 7. 实施者清单(第 12.0 阶段，构建名 k0)

所有命令都在 dev03 上执行，工作树是 `/home/app/workspaces/starrocks/sr-worktrees/port41`,目录是其中的 `$PLAN`(`PLAN=handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2`)。只用固定入口。任何一步和期望不符，就贴出原文并写 STOP。本阶段不安装插件，不需要"同意安装"。

### 7.1 sync

```bash
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:files 24(contrib/od-runtime-collector 15、toggle 9),SYNC OK。fe/ be/ gensrc/ 0 个
```

### 7.2 依赖检查(只读，先红之前)

```bash
./cycle/cycle.sh plugin-deps
# 期望:
#   - 两个 FE jar 都在;
#   - m2 一行 MISSING 都没有,或者 MISSING 的那些 mvn 解析成功(BUILD SUCCESS,没有 Could not resolve/transfer);
#   - 两个 exe 都是 BUILD SUCCESS。
# 有一项失败就 STOP,把输出原样贴进 progress-b12(第 5 节 D1)
```

### 7.3 先红(K1–K8 逐项)

```bash
for x in "CollectorConfigTest:K1" "CollectorConfigTest:K2" "CollectorConfigTest:K3" "CollectorConfigTest:K4" \
         "UserNamesTest,CollectorConfigTest:K5" "OdExecProtocolContractTest:K6" "OdExecProtocolContractTest:K7" \
         "OdExecProtocolContractTest:K8"; do
    ./cycle/cycle.sh plugin-revert "${x%%:*}" "${x##*:}" || break
done
# 期望:每轮都是 RED <类> 和 PLUGIN-REVERT OK。失败的用例与第 4 节的表一致
#   (贴每轮 plugin-ut-revert.log 里的 Tests run 行和失败用例名);失败原因是断言不符，不是编译错误
```

### 7.4 plugin-ut(绿)

```bash
./cycle/cycle.sh plugin-ut "UserNamesTest,CollectorConfigTest,OdExecProtocolContractTest" k0-green
# 期望:BUILD SUCCESS;Tests run 22,Failures 0,Errors 0(UserNamesTest 6、CollectorConfigTest 12、OdExecProtocolContractTest 4)
```

### 7.5 plugin-build k0

```bash
./cycle/cycle.sh plugin-build k0
# 期望:
#   - CONTENTS 里有且只有 od-runtime-collector.jar、plugin.properties、od-runtime-collector.conf 三个文件;
#   - "unrelocated 0 (期望 0)"、"fe classes 0 (期望 0)";
#   - 打印 zip 的 sha256 前 16 位。
# 把这三项贴进 progress-b12。不安装
./cycle/cycle.sh status
# 期望:最后一行 plugin od_runtime_collector: not installed
```

### 7.6 收尾

- 这一阶段不提交(按需求负责人的安排)。fe/、be/、gensrc/ 的 0 行改动，用 `sync` 的文件清单佐证。
- 后续的 K0a 要等需求负责人在 notes-b12 写出"同意安装 k0"之后才进行。那时用 `plugin-install k0`;K0a 做完用 `plugin-uninstall` 卸载，配置要恢复(评审 v1 的 2 节)。

---

# K0:探针代码(构建名 k0p)

审计代理，2026-11-21。依据是 spec-sr.md 第 0 节第 2 项、评审 v2 Q4 里追加的样本，以及需求负责人对 12.0 的审查结论(插件单测 22/0,k0 已构建，没有安装)。仍然没有编译、没有提交;fe/、be/、gensrc/ 0 行改动。

## K.1 结论

| 项 | 结论 |
|---|---|
| 开关 | `od.k0.probe.enabled`,默认 false。打开后，插件启动时在 `od.exec.port`(9070)上开 gRPC,用令牌认证。`od.k0.probe.samples` 打开时，把每个结果包按 hex 落到插件目录的 `k0-samples/`,同时记录每条 AFTER_QUERY 事件。`od.k0.probe.execute_as` 取 external 或 plain,见 K.5 的 Q-K1。zip 里带的默认配置三项都是关闭的;K0 用的配置单独放在 `$D/b12/od-runtime-collector-k0.conf`,由 `plugin-install <name> k0` 换进 zip 的副本，stage 里的 zip 不动 |
| 服务 | `OdExecProbeService` 实现 C1 的 `OpenSession`、`Execute`、`CloseSession`,消息和字段全部照 C1;`Cancel`、`GetProfile` 返回 UNIMPLEMENTED。Execute 依次发 Registered、ResultMeta、RowBatch、Terminal。Progress 不发，留到 SR2 |
| 登录与身份 | `FeInternals.openAsServiceUser` 按 `AuthenticationHandler.setAuthenticationResultToContext` 的做法设置：qualifiedUser、currentUserIdentity、distinguishedName、默认角色(`setCurrentRoleIds(identity, groups)`)、user property。另外必须设置账号自己的 AuthenticationProvider,因为 `ConnectProcessor` 对没有 provider 的上下文会直接报 "Unknown authentication method"。然后向 `ConnectScheduler.registerConnection` 登记;EXECUTE AS 经 `processOnce` 走 StmtExecutor 执行;被拒时返回 PERMISSION_DENIED,description 是 FE 的原文 |
| 执行 | `ConnectProcessor.processOnce(RequestPackage)`(public)接收一个 COM_QUERY 包，走完和 MySQL 连接相同的解析、分析、鉴权、执行、审计(`auditAfterExec`),最后发出 OK/EOF/ERR 包。`OdConnectProcessor` 是子类，只为拿到当前的 executor,用它的 analyzed query 取 type_name/precision/scale |
| 接包 | `CapturingChannel extends MysqlChannel`,用 `MysqlChannel(null)` 构造，覆写了 `sendOnePacket`、`sendAndFlush`、`flush`、`realNetSend`、`close`。每个逻辑包交给 `MysqlPackets.Decoder` 解析：列数、ColumnDefinition41、EOF、OK、ERR、文本行(0xFB 表示 NULL),兼容有 EOF 和 CLIENT_DEPRECATE_EOF 两种形态。解析器是纯 Java,能离线测试 |
| 背压 | 执行线程每发一个事件前检查 `ServerCallStreamObserver.isReady()`,为 false 时在锁上等待，由 onReady 唤醒，每 100 ms 复查一次。这期间执行线程被阻塞，Coordinator 不再拉取;卡住时由 query_timeout 兜底。阻塞的次数和时长记进 `k0-samples/statements.jsonl` |
| 线程 | 线程池是插件自己的，有界:`max_running_statements` 个线程,SynchronousQueue,满了返回 RESOURCE_EXHAUSTED。OpenSession 和 Execute 都在这个池里跑，不占 gRPC 线程。执行前调用 `setThreadLocalInfo`,结束后调用 `ConnectContext.remove()` |
| custom_query_id | 按 F2,每条语句执行前写进会话变量，执行后清掉。语句文本里出现 `custom_query_id` 时，直接返回 `Terminal{FAILED, OD_RESERVED_VARIABLE}`,不执行(D1193) |
| 审计 | 由 `processOnce` 内部的 `auditAfterExec` 记录，和 MySQL 连接一样。探针另外在 `exec(AFTER_QUERY)` 里记录 user、authorizedUser、customQueryId,以及当时 `ProfileManager.hasProfile` 的结果 |
| K0 驱动 | `src/test/.../K0Driver`,是 Java 写的 gRPC 客户端，手动做流控(每次只 request(1))。它只在设了系统属性 `od.k0.scenario` 时才运行，所以 plugin-ut 永远不会跑到它。共 15 个场景，见 K.3。由 `cycle.sh plugin-k0 <场景>` 调用 |
| 单测 | 新增 4 个纯 Java 测试类，共 25 例:`MysqlPacketsTest` 11、`RowBatcherTest` 5、`TokensTest` 4、`OdSqlTest` 5。`CollectorConfigTest` 加了 1 例(K0 开关)。合计 **48 例**。拿到真实样本后，第二步把样本加进 `MysqlPacketsTest`(K.4) |
| 先红 | `toggle-fixes-k.py` 新增 K9–K15。本机自测：全量 off/on 各两次、K1–K15 逐项 off/on,sha1 都不变，没有 REVERTED 残留 |
| 同步文件数 | **36**:插件目录 27 个，toggle 脚本 9 个 |

## K.2 文件(sha1 前 12 位)

| 文件 | 行数 | sha1 | 说明 |
|---|---|---|---|
| `pom.xml` | 259 | `792b7f283226` | system 依赖加了 fe-parser、fe-type、xnio-api(MysqlChannel 构造器的参数类型),都取自 `output/fe/lib` |
| `…/collector/FeInternals.java` | 358 | `a7a114b26afd` | `CapturingChannel`、`OdConnectContext`、`OdConnectProcessor`、`openAsServiceUser`、`close`、`run`、`cancel`、`outputTypes`、`hasProfile`、`feHost`、`serverVersionText` |
| `…/collector/OdExecProbeService.java` | 446 | `9739f9e79bbe` | 三个方法、会话表、空闲超时、`StatementStream`(解码、分批、背压) |
| `…/collector/OdExecServer.java` | 120 | `108ddd344f2f` | NettyServerBuilder(shaded)、令牌拦截器(每次调用都重读令牌文件)、`od-exec-version` 响应头、对端 IP、线程池 |
| `…/collector/MysqlPackets.java` | 279 | `56672d94830a` | 包解码 |
| `…/collector/RowBatcher.java` | 60 | `24b5cde6136c` | 按 max_batch_rows/bytes 分批(D1204) |
| `…/collector/Tokens.java` | 52 | `12f628462f73` | 令牌文件每行一个，轮换期间新旧两份都接受;用常量时间比较 |
| `…/collector/OdSql.java` | 49 | `819c304b17ae` | EXECUTE AS 的两种写法(用户名先过 UserNames)、保留变量、标识符和 SET 的转义 |
| `…/collector/K0Samples.java` | 123 | `256b8bc219f9` | hex 落盘(每条语句最多 2000 个包)、jsonl |
| `…/collector/OdRuntimeCollectorPlugin.java` | 134 | `76460bacaa95` | 探针的启停;AFTER_QUERY 记录;status 里加 k0_probe |
| `…/collector/CollectorConfig.java` | 353 | `7595a1187d1b` | 三个 `od.k0.probe.*` 键 |
| `src/main/plugin/od-runtime-collector.conf` | 34 | `8db3f9d3d45d` | 默认关闭探针 |
| `…/test/…/MysqlPacketsTest.java` | 220 | `826913c9faa4` | |
| `…/test/…/RowBatcherTest.java` | 67 | `a8e92568d1ba` | |
| `…/test/…/TokensTest.java` | 43 | `4cb40db68ba7` | |
| `…/test/…/OdSqlTest.java` | 54 | `65c6180c7991` | |
| `…/test/…/CollectorConfigTest.java` | 207 | `5a8a2023a036` | |
| `…/test/…/K0Driver.java` | 386 | `4ec835dffda5` | K0 驱动 |
| `$D/b12/od-runtime-collector-k0.conf`(新，不同步，安装时 scp) | — | `f7157f475ccd` | 探针开、抓样本、`execute_as=plain`、令牌放在 FE 容器里的 `/opt/od-k0/od-exec.token` |
| `$D/plan-audit/toggle-fixes-k.py` | — | `56fb1b3dcb02` | K9–K15 |
| `$D/cycle/cycle.sh` | — | `4b6744364422` | `plugin-k0`;`plugin-install <name> k0`;`plugin-deps` 改为检查 5 个 FE jar |

proto、`UserNames`、`OdExecProtocol` 没有改,sha1 与 12.0 时相同(proto 的 sha256 仍是 `d7f4662c…b9b1e4`)。

## K.3 K0 场景(`plugin-k0 <场景>`,报告写到 hpdev 的 `$W/k0/out/<场景>.txt`)

| 场景 | 内容 | 对应的验证项 |
|---|---|---|
| select | `select 1 a, 'x' b, 1.5 c` | SELECT 的列定义包和行包 |
| ddl | 建表、删表 | DDL 的 OK 包和 affected_rows |
| dml | 建表、insert、count | DML。集群只有一个 FE,不会转发到 leader,报告里写"不涉及" |
| error | 表不存在、语法错误、运行时错误 | 报错原文、error_code、ERR 包 |
| null | 几种 NULL 和空串 | 0xFB 与空串的区别 |
| types | BOOLEAN、LARGEINT、DECIMAL(38,9)、DATETIME、VARBINARY、JSON、ARRAY、MAP 各三行(正常值、边界值、NULL),另外 TINYINT/SMALLINT/BIGINT/FLOAT/DOUBLE/DATE/DECIMAL(10,2)/CHAR/STRUCT 各一个 | 每种类型的类型码、flags、文本格式，以及 type_name、precision、scale |
| session | OpenSession 带 `query_timeout=123`,再执行 `USE`、`SET` | 会话状态，以及 Terminal 里的 current_catalog/current_database |
| running | 以 k0_user 身份执行 `SHOW RUNNING QUERIES`、`SHOW PROCESSLIST` | 普通用户能否执行;od 会话是否出现在 processlist 里 |
| audit | 带 `enable_profile=true` 和指定 query_id 的查询 | 拿 query_id 去 `k0-samples/audit.jsonl` 里查 user、authorizedUser、customQueryId、profileAtAudit |
| big | `generate_series(1, 200000)` 加一个 64 字节的列，前 200 个消息每个慢 50 ms | 背压。`statements.jsonl` 里 backpressureWaits 应大于 0 |
| denied | 被模拟用户是 k0_denied(没有 IMPERSONATE 授权) | 被拒的原文 |
| baduser | 用户名用 Kyuubi 的注入样本 | INVALID_ARGUMENT,并且这条语句不会被执行 |
| badtoken | 用错误的令牌 | UNAUTHENTICATED |
| reserved | 语句里写 `set custom_query_id` | OD_RESERVED_VARIABLE |
| busy | 同一个会话里并发两条语句 | 第二条返回 FAILED_PRECONDITION |

辅助子命令:
- `plugin-k0 setup`:建账号和库(服务账号 onedata-sr 是原生用户，口令随机生成后丢弃;k0_user 有 IMPERSONATE;k0_denied 没有;库 k0db),并生成令牌。令牌在 hpdev 上生成，只经文件和标准输入传递，不出现在命令行里;FE 容器里的令牌文件权限是 0400。
- `plugin-k0 collect`:把 k0-samples 和报告打包拷回 `$D/b12/k0-samples/`,超过 50 MB 就停下。
- `plugin-k0 teardown`:删掉账号、库和令牌。

K0 的结论和样本要按 spec 写进 onedata-platform 的 `.scratch/engine-run-metrics/k0/`。这一步跨仓库，不在实施者清单里，由需求负责人转交。

## K.4 测试与撤改

| 类(例数) | 覆盖 | 撤改项 |
|---|---|---|
| `MysqlPacketsTest`(11) | OK;带和不带 SQL state 的 ERR;带 EOF 的结果集;NULL;CLIENT_DEPRECATE_EOF;以 0xFE 开头的行;0xFC/0xFD 长度;行中间出错;连续两个结果;列定义的各字段;解码不消耗缓冲区 | K9(0xFB 不当 NULL)、K10(以 0xFE 开头的都当 EOF)、K11(0xFC 少读 1 字节) |
| `RowBatcherTest`(5) | 行数上限;字节上限，以及单行超过上限时自成一批;NULL 记 1 字节;空的 flush;请求值与服务端上限取较小者 | K12(去掉字节上限) |
| `TokensTest`(4) | 一个令牌的各种错法;轮换时两份都接受;空文件或缺文件一律拒绝;解析 | K13(任何非空令牌都接受) |
| `OdSqlTest`(5) | EXECUTE AS 两种写法;注入样本被拒;保留变量;标识符转义;SET 转义与拒绝 | K14(不检查用户名)、K15(不保留 custom_query_id) |
| `CollectorConfigTest` 新增 1 例 | K0 开关的默认值、取值、非法值 | 没有撤改项,K3 仍然覆盖未知键 |

这些测试用的包是按协议手工构造的。按 AGENTS.md"测试先行"第 4 条，真实样本拿到之后，要把 `k0-samples/*.packets` 里 select、types、null、error 四个场景的包加进 `MysqlPacketsTest`,作为第二组用例，放在 SR1 里做。

探针里依赖 FE 运行态的部分(`FeInternals`、`OdExecProbeService`、`OdExecServer`)没有单测，由 K0 场景实测;SR1 再补上下文和处理器的契约测试(D1179)。

## K.5 需要决定

- **Q-K1 port41 没有 `EXECUTE AS EXTERNAL USER`**。port41 的 `StarRocks.g4:1846` 只有 `EXECUTE AS user (WITH NO REVERT)?`,EXTERNAL USER 是开发环境 4.1.7 打的补丁(onedata-platform `deploy/dev/starrocks/patches/0001–0004`)。
  - 所以 K0a 在 hpdev 上用 `execute_as=plain`,被模拟用户必须是预先建好的原生用户(setup 会建 k0_user);K0b 在 4.1.7 上用 external,也就是 C1 的写法。
  - 推荐：C1 保持 EXTERNAL USER 不变，这是生产路径。port41 要不要移植这个补丁，由人定;不移植的话,SR1 在 port41 上只能用 plain 做验证。
- **Q-K2 服务账号必须是原生用户**。`openAsServiceUser` 用 `getBestMatchedUserIdentityForLogin` 查找账号，找不到就失败。如果开发环境的 `onedata-sr` 只存在于 LDAP,需要改成按临时(ephemeral)身份登录，那是另一套代码路径，请确认 D1154 里的账号类型。
- **Q-K3 非查询语句的 `Column.type_name`**。SHOW 之类的结果没有 analyzed query,现在 type_name 留空。C1 写的是"必填"。推荐在 C1 里补一句"非 QueryStatement 的结果可空，由 engine 按 mysql_type 处理",或者由插件按 mysql_type 给一个名字。等 K0 的 running、session 样本出来后再定。
- **Q-K4 K0 会改集群**:`plugin-k0 setup` 在 hpdev 集群上建 3 个用户和 1 个库，并授权;teardown 会删掉。这些写在清单里，需要和"同意安装 k0p"一并同意。
- **Q-K5 端口能不能连通**。驱动在 r5b-ut-branch 容器里，连的是 `200.100.152.126:9070`。这要求 hpdev-fe 容器用 host 网络，或者把 9070 映射出来。我没能核实;连不上时驱动的报告会是 `GRPC UNAVAILABLE`,遇到就 STOP。
- C1 本身不需要改。

## K.6 风险

- 没有编译。FeInternals 用到的内部 API(构造器、protected 字段、方法签名)我都对着源码逐一核对过，见 K.1 的依据。编译类路径只有 fe-core、fe-spi、fe-parser、fe-type、xnio-api。如果 javac 因为签名里出现别的 FE 类型而报找不到类，贴原文，我补 system 依赖。
- AFTER_QUERY 由审计线程异步处理，所以 `profileAtAudit` 反映的是审计处理那一刻 profile 是否存在，不完全等于事件发出的时刻。K0 报告里要写明这一点。
- `kill(false)` 只取消语句;客户端断流也走这条路。FE 的 wait_timeout 超时会 `kill(true)` 并关闭 channel,这时 `CapturingChannel.close` 会把会话从会话表里删掉。
- 背压期间每 100 ms 复查一次，有轻微的忙等。正式版(SR1)改用 onReady 计数信号。

## K.7 实施者清单(K0,构建名 k0p)

所有命令都在 dev03 的 `$PLAN` 目录下执行，只用固定入口。不符合期望就贴原文并写 STOP。

### K.7.1 sync

```bash
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:files 36(contrib/od-runtime-collector 27、toggle 9),SYNC OK
./cycle/cycle.sh plugin-deps
# 期望:5 个 FE jar 都在(fe-core、fe-spi、fe-parser、fe-type、xnio-api-3.8.16.Final),依赖解析没有失败
```

### K.7.2 先红(K1–K15 逐项)

```bash
for x in "CollectorConfigTest:K1" "CollectorConfigTest:K2" "CollectorConfigTest:K3" "CollectorConfigTest:K4" \
         "UserNamesTest,CollectorConfigTest:K5" "OdExecProtocolContractTest:K6" "OdExecProtocolContractTest:K7" \
         "OdExecProtocolContractTest:K8" "MysqlPacketsTest:K9" "MysqlPacketsTest:K10" "MysqlPacketsTest:K11" \
         "RowBatcherTest:K12" "TokensTest:K13" "OdSqlTest:K14" "OdSqlTest:K15"; do
    ./cycle/cycle.sh plugin-revert "${x%%:*}" "${x##*:}" || break
done
# 期望：每轮都是 RED 和 PLUGIN-REVERT OK,失败的用例与 audit 第 4 节、K.4 的表一致;失败原因是断言不符或解码异常，不是编译错误
```

### K.7.3 plugin-ut(绿)

```bash
./cycle/cycle.sh plugin-ut "UserNamesTest,CollectorConfigTest,OdExecProtocolContractTest,MysqlPacketsTest,RowBatcherTest,TokensTest,OdSqlTest" k0p-green
# 期望:BUILD SUCCESS,Tests run 48,Failures 0,Errors 0;没有跑 K0Driver
```

### K.7.4 plugin-build k0p

```bash
./cycle/cycle.sh plugin-build k0p
# 期望:CONTENTS 里有 3 个文件;unrelocated 0;fe classes 0;打印 zip 的 sha256。把这三项贴进 progress-b12
```

### K.7.5 待安装确认

在 progress-b12 末尾写"待安装确认 k0p",并贴出 zip 的 sha256。同时说明安装会改动集群：会装插件、在 9070 开端口，`plugin-k0 setup` 会建 3 个用户和库 k0db。然后等 notes-b12 里出现"同意安装 k0p"。

### K.7.6 安装

```bash
./cycle/cycle.sh plugin-install k0p k0
# 期望:打印 k0 zip 副本的 sha256;INSTALL PLUGIN 成功;最后一行是 plugin od_runtime_collector: ...(已安装)
./cycle/cycle.sh plugin-k0 setup
# 期望:K0 setup OK;令牌文件的属主与 FE 进程用户一致,0400
```

### K.7.7 plugin-k0 各场景

```bash
for s in select ddl dml error null types session running audit big denied baduser badtoken reserved busy; do
    ./cycle/cycle.sh plugin-k0 $s
done
./cycle/cycle.sh plugin-k0 collect
# 期望:
#   - 每个场景都有报告，报告第一行之后不是 DRIVER ERROR;
#   - select、ddl、dml、error、null、types、session、running、audit 都有 TERMINAL 行;
#   - big 的 COUNTS 里 ROWS=200000,statements.jsonl 里 backpressureWaits > 0;
#   - denied 是 PERMISSION_DENIED,带原文;baduser 是 INVALID_ARGUMENT;badtoken 是 UNAUTHENTICATED;
#     reserved 是 OD_RESERVED_VARIABLE;busy 的第二条是 FAILED_PRECONDITION;
#   - collect 把 samples-*.tgz、out-*.tgz 拷回 $PLAN/b12/k0-samples/。
# 有一个场景连不上(GRPC UNAVAILABLE)就 STOP(K.5 Q-K5)。其余与期望不符的，原样记下，不要改代码，交需求负责人判断
```

### K.7.8 卸载与状态

```bash
./cycle/cycle.sh plugin-k0 teardown
./cycle/cycle.sh plugin-uninstall
./cycle/cycle.sh status
# 期望:最后一行是 plugin od_runtime_collector: not installed;FE 容器里没有 /opt/od-k0
```

K0a 做完不提交，结论由需求负责人汇总进 `.scratch/engine-run-metrics/k0/`。

# 12.P EXTERNAL USER 补丁移植后的插件调整(D1208、D1209)

## P.1 改了什么

| 文件 | 改动 |
|---|---|
| `PORT-NOTES.md` | 新增一节"EXECUTE AS EXTERNAL USER patches":来源(onedata-platform `deploy/dev/starrocks/patches/`,README 为准)、4 个补丁的 sha256、与 4.1.7 的关系(基于 4.1.7,在本线用 `git am --3way` 重放,补丁只在源分支改)、重放步骤、6 个测试类的 4.1.7 基线(10/16/25/25/73/17);不复述补丁内容。插件一节里"fe-core is not changed"改成"插件不改 fe-core,EXTERNAL USER 来自单独提交的补丁" |
| `OdSql.java` | 去掉 `ExecuteAsForm`;`executeAs(user)` 只产出 `EXECUTE AS EXTERNAL USER `u` WITH NO REVERT`。用户名校验 `UserNames.requireValid` 那一行原样保留(K14 仍指向它) |
| `CollectorConfig.java` | 删 `od.k0.probe.execute_as`;新增 K0 专用键 `od.k0.probe.run_as_service_user_for`(见 P.2),方法 `k0RunsAsServiceUser(user)`,状态里显示 `(off)` 或名字 |
| `OdExecProbeService.java` | OpenSession:`k0RunsAsServiceUser(user)` 为真时不执行 EXECUTE AS、打 WARN,会话保持服务账号;否则执行 EXTERNAL USER,被拒照旧返回 PERMISSION_DENIED 带 FE 原文 |
| `od-runtime-collector.conf`(随插件发的默认配置) | `execute_as=external` 换成 `od.k0.probe.run_as_service_user_for=`(空=关),注释写明 K0 专用、SR1 删除 |
| `$PLAN/b12/od-runtime-collector-k0.conf` | `execute_as=plain` 换成 `od.k0.probe.run_as_service_user_for=k0_user` |
| `OdSqlTest` | `testExecuteAsForms` 改为 `testExecuteAsIsTheExternalUserForm`(只有一种写法);注入样本用例改调 `executeAs(bad)`;仍 5 例 |
| `CollectorConfigTest` | `testK0Probe` 去掉 execute_as,加一句"旧键 `od.k0.probe.execute_as` 现在是未知键";新增 `testK0RunAsServiceUserOnlyForTheNamedUser`:只对配置的那个名字逐字、区分大小写生效(`k0_denied`、`K0_USER`、带空格、null 都不生效),探针没开时设这个键被拒,非法用户名被拒;14 例 |
| `K0Driver`(测试目录) | 只改类注释:hpdev 上 k0_user 经开关以服务账号执行,denied 走 EXTERNAL USER 记守卫原文;代码不变 |
| `toggle-fixes-k.py` | 新增 K16(见 P.3) |
| `cycle.sh` | `plugin-k0 setup` 不再建 k0_user/k0_denied、不再授 IMPERSONATE,库权限改给 onedata-sr;teardown 仍删三个用户(清旧环境);帮助里的 `execute_as=plain` 改掉。`sync` 改为同步 `SYNC_BASE` 之后的改动(见 P.4) |

插件单测合计 49 例(此前 48,加 1 例 CollectorConfigTest)。fe/、be/、gensrc/ 我没有改;fe/ 的改动只来自实施者 `git am` 的 4 个提交。

## P.2 K0 专用开关 `od.k0.probe.run_as_service_user_for`

- **为什么**:补丁 0002 是目录守卫,没有 LDAP 集成就一律拒绝 EXTERNAL USER。hpdev 没有 LDAP 集成,所以在 hpdev 上任何被模拟用户都过不了 EXECUTE AS,拿不到与身份无关的成功路径样本。
- **规则**:
  - 值为空(默认)就是关;只在 `od.k0.probe.enabled=true` 时允许设置,否则配置校验报错、插件不加载;值必须是合法用户名(UserNames 规则)。
  - 只对 OpenSession 的 user **逐字等于**配置值的会话生效(区分大小写,不去空格):这个会话不执行 EXECUTE AS,以服务账号 onedata-sr 执行,并打 WARN。其他名字一律走 `EXECUTE AS EXTERNAL USER`,所以同一次安装里既能抓成功路径(k0_user),也能抓守卫拒绝的原文(k0_denied)。
  - 用户名校验规则不变:OpenSession 先过 `UserNames.isValid`,开关不绕过它;baduser 场景照旧是 INVALID_ARGUMENT。
- **SR1 必须禁用**:SR1 正式代码删掉这个键和 `k0RunsAsServiceUser`,删掉之后旧配置里还设这个键会被未知键检查(K3)拒绝,插件不加载。SR1 评审逐条核对:代码里没有跳过 EXECUTE AS 的分支、默认配置里没有这个键、K16 随之删除。
- **样本解读**:走开关的会话,`current_user()`、审计的 user/authorizedUser、SHOW RUNNING QUERIES / PROCESSLIST 里看到的都是 onedata-sr,不是 k0_user。这些与身份相关的结论不从 K0a 取,移到 K0b(有目录的集群)。

## P.3 测试与撤改

| 项 | 撤改 | 变红的用例 |
|---|---|---|
| K14(不变) | `executeAs` 不校验用户名 | `OdSqlTest.testExecuteAsRefusesAnUnsafeName` |
| K16(新) | 开关一旦配了名字就对所有用户生效(去掉逐字比较) | `CollectorConfigTest.testK0RunAsServiceUserOnlyForTheNamedUser`(`k0_denied` 也被放过) |

我在本机做了 K1–K16 的自检:全部 off → 全部 off(跳过)→ 全部 on → 全部 on(跳过),插件目录各文件 sha1 与改前一致,没有 REVERTED 残留;`bash -n cycle.sh` 通过。没有编译、没有跑测试。

## P.4 sync 与提交后的补丁

`git am` 后补丁改的 9 个 fe 文件(AuthenticationAnalyzer、AstBuilder、LDAPAuthProvider、ExecuteAsExecutor、StarRocks.g4、ExecuteAsStmt,和 ExecuteAsExecutorTest、LDAPMemberOfDirectoryTest、ExecuteAsStmtTest)已经提交,原来的 `sync` 只传 `git diff HEAD` 和未跟踪文件,不会把它们传到 hpdev,p1-green 会在没打补丁的树上跑。所以 `sync` 改为传 `SYNC_BASE`(= 12.P 前的 HEAD `0dc9fc8bdf5`,也是 hpdev 树当前对应的提交)之后的改动;`SYNC_BASE` 不是 HEAD 的祖先时 STOP。PORT-NOTES 不在同步前缀里,不影响。

sync 文件数:

| 时点 | files | 组成 |
|---|---|---|
| 现在(补丁未打) | 36 | contrib 27、toggle 9 |
| `git am` 0001–0004 之后 | 45 | contrib 27、toggle 9、fe 9 |

## P.5 实施者清单更新(替换 N7 之后的 K.7.1–K.7.4 期望)

N7 的 12.P 步骤 1–5 不变,只是第 2 步 sync 的期望写成 **files 45(contrib 27、toggle 9、fe 9),SYNC OK**。p1fix 之后、重新构建 k0p 时(N9):

```bash
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:files 45,SYNC OK
for x in "CollectorConfigTest:K1" "CollectorConfigTest:K2" "CollectorConfigTest:K3" "CollectorConfigTest:K4" \
         "UserNamesTest,CollectorConfigTest:K5" "OdExecProtocolContractTest:K6" "OdExecProtocolContractTest:K7" \
         "OdExecProtocolContractTest:K8" "MysqlPacketsTest:K9" "MysqlPacketsTest:K10" "MysqlPacketsTest:K11" \
         "RowBatcherTest:K12" "TokensTest:K13" "OdSqlTest:K14" "OdSqlTest:K15" "CollectorConfigTest:K16"; do
    ./cycle/cycle.sh plugin-revert "${x%%:*}" "${x##*:}" || break
done
# 期望:16 轮都是 RED 和 PLUGIN-REVERT OK;K16 变红的是 testK0RunAsServiceUserOnlyForTheNamedUser
./cycle/cycle.sh plugin-ut "UserNamesTest,CollectorConfigTest,OdExecProtocolContractTest,MysqlPacketsTest,RowBatcherTest,TokensTest,OdSqlTest" k0p-green
# 期望:BUILD SUCCESS,Tests run 49,Failures 0,Errors 0;没有跑 K0Driver
./cycle/cycle.sh plugin-build k0p
# 期望同 K.7.4;12.P 之前的 k0p 作废
```

插件编译要用打过补丁的 `output/fe/lib`:plugin-deps / plugin-build 读的是 hpdev 树的 output,p1fix 部署后它才带补丁。插件本身不调用补丁新增的 API,用旧 jar 也能编译,但 k0p 要在 p1fix 部署之后构建,以免误装到旧 FE。

K.7.6–K.7.8 照旧,K.7.7 的期望按 P.6 改。

## P.6 K0a 场景期望(hpdev,替换 K.3 表与 K.7.7 的相应条目)

| 场景 | 新期望 |
|---|---|
| select、ddl、dml、error、null、types、big、reserved、busy | 不变;以 onedata-sr 执行,库权限来自 setup 给 onedata-sr 的授权 |
| session | 不变;`current_user()` 是 onedata-sr,只记录不下结论 |
| running | 只记录服务账号能否执行;"普通被模拟用户能否执行、od 会话在 processlist 里显示成谁"移到 K0b |
| audit | 记录 customQueryId、profileAtAudit;user/authorizedUser 是 onedata-sr,被模拟身份的审计字段移到 K0b |
| denied | k0_denied 走 `EXECUTE AS EXTERNAL USER`,期望 PERMISSION_DENIED,描述是补丁 0002 目录守卫拒绝的 FE 原文(原样记下,不改写);k0_denied 不必是 StarRocks 用户 |
| baduser、badtoken | 不变(INVALID_ARGUMENT、UNAUTHENTICATED) |

另外看一眼 FE 日志里有 "K0 probe: od session for k0_user runs as the service account" 的 WARN。

## P.7 需要决定

- 无新的 C1 改动。
- 一处由我定的做法,请需求负责人确认:PORT-NOTES 写的是"补丁只在源分支(4.1.7)改,本线只重放",即本线不从自己的提交重新 `format-patch`。依据是平台 README 的"补丁不要手改、回源仓库改"。

## P.8 风险

- 没有编译。新代码只用到已有的 `UserNames.isValid`、`serviceUser()`、`LOG`;`OdExecProbeService` 里 `s` 在两个分支里的定义性赋值我核对过。
- `SYNC_BASE` 写死为 `0dc9fc8bdf5`。如果 hpdev 树其实不在这个提交上(此前的 sync 都以它为 HEAD),45 个文件以外的差异不会被发现;遇到 fe-ut 结果和预期不符时先查这一点。

## P.9 编译错误修复:FeInternals:215 未处理的 AuthenticationException

- **原因**:port41 的 `AuthenticationMgr.getBestMatchedUserIdentityForLogin(String, String)` 声明了 `throws AuthenticationException`(`fe/fe-core/.../authentication/AuthenticationMgr.java:249-250`;多个身份按不区分大小写匹配时拒绝登录)。`AuthenticationException` 定义在 fe-spi(`fe/fe-spi/.../authentication/AuthenticationException.java:20`,继承 `StarRocksException`,是受检异常)。K0 那一版我没有对照这个 throws,按"返回 null 表示找不到"写了。
- **修复**:`openAsServiceUser` 里捕获 `AuthenticationException`,转成 `IllegalStateException("the service account <u>@<host> cannot log in: <FE 原文>")`。调用方 `OdExecProbeService.open` 已经把 RuntimeException 转为 UNAVAILABLE,所以不用再改。fe-spi 本来就在编译类路径上。
- **逐个核对**:下表是 FeInternals 和其他新文件里调用的全部 FE 方法和构造器,throws 都按 port41 源码逐条查过(行号对应 `fe/` 当前树;12.P 的补丁不改这些签名)。

| 调用 | port41 声明 | 插件里的处理 |
|---|---|---|
| `AuthenticationMgr.getBestMatchedUserIdentityForLogin` | `throws AuthenticationException`(AuthenticationMgr:250) | **本次补上 catch** |
| `ConnectScheduler.getNextConnectionId` | `throws ConnectionIdExhaustedException`(ConnectScheduler:398,`extends Exception`,:82) | 已 catch |
| `ConnectProcessor.processOnce(RequestPackage)` | `throws Exception`(ConnectProcessor:1308) | `FeInternals.run` 声明 `throws Exception`;`runQuiet` 和 `StatementStream.run` 的 catch 是 `Exception` / `Throwable` |
| `MysqlChannel(StreamConnection)` 构造器、`accSequenceId`、`close`;字段 `isSend`(protected) | 无 throws(MysqlChannel:85、124、132、82) | — |
| 覆盖的 `sendOnePacket`、`sendAndFlush`、`flush`、`realNetSend` | 原方法都是 `public ... throws IOException`(:327、344、270、247) | 覆盖为 public,throws 不变或收窄,合法 |
| `ConnectContext()`、字段 `mysqlChannel`(protected) 与 setGlobalStateMgr、setRemoteIP、setCurrentUserIdentity、setQualifiedUser、setDistinguishedName、setGroups、setCurrentRoleIds(UserIdentity, Set<String>)、updateByUserProperty、setConnectionId、setStartTime、cleanup、getSessionVariable、setThreadLocalInfo、getState、isKilled、getCurrentCatalog、getDatabase、remove、getQueryId、getCurrentUserIdentity、kill(boolean, String)、getAccessControlContext、getConnectionId | 全部无 throws(ConnectContext:372、156、499–1764) | — |
| `ConnectProcessor(ConnectContext)`、字段 `executor`(protected) | 无 throws(:139、136) | — |
| `GlobalStateMgr.getCurrentState`、`getAuthenticationMgr`;`AuthenticationMgr.getUserProperty`;`UserAuthenticationInfo.getAuthPlugin/getPassword/getAuthString`;`AuthenticationProviderFactory.create`;`AccessControlContext.setAuthenticationProvider`;`UserIdentity.isEphemeral/toString` | 无 throws | — |
| `ExecuteEnv.getInstance/getScheduler`;`ConnectScheduler.registerConnection/unregisterConnection` | 无 throws | — |
| `RequestPackage(int, ByteBuffer)` | record,无 throws | — |
| `QueryState.getStateType/getErrType/getErrorCode/getErrorMessage/getAffectedRows`;`SessionVariable.getQueryTimeoutS/setQueryTimeoutS/setCustomQueryId` | 无 throws | — |
| `StmtExecutor.getParsedStmt`;`QueryStatement.getQueryRelation`;`QueryRelation.getOutputExpression`;`Expr.getType`;`ScalarType.getScalarPrecision/getScalarScale`(fe-type);`Type.toSql` | 无 throws | — |
| `ProfileManager.getInstance/hasProfile`;`FrontendOptions.getLocalHostAddress`;`GlobalVariable.versionComment`(静态字段) | 无 throws | — |
| 插件入口:`Plugin.init` 覆盖 | 原方法 `throws PluginException`(Plugin:40) | 一致;`PluginException(String, Throwable)` 存在(:27) |
| `Plugin.close` 覆盖 | 原方法 `throws IOException`(Plugin:48) | 一致 |
| `AuditPlugin.eventFilter/exec` | 无 throws(AuditPlugin:27、34) | 一致 |
| `PluginContext.getPluginPath`、`PluginInfo.getVersion`;`AuditEvent` 的 type、queryId、customQueryId、user、authorizedUser、state、queryTime、stmt(public 字段) | 无 throws | — |

其他新文件(OdExecProbeService、OdExecServer、K0Samples、CollectorConfig、Tokens、RowBatcher、MysqlPackets、OdSql、UserNames)只通过 FeInternals 调 FE;它们自己的受检异常(`IOException` 来自 Files 和 gRPC `Server.start`,`StatusException` 来自 `open` 的 Callable,`ExecutionException`/`InterruptedException` 来自 `Future.get` 与 `wait`)我也逐个对过:每个 catch 的受检类型在 try 里确实会抛(不会出现"never thrown"),没有漏 catch 的。仍然没有编译,以 hpdev 的 plugin-ut 为准。

# K0a 结论交付与 K0b 步骤

## A.1 K0a 结论与样本(N18 判定通过)

- 结论:onedata-platform `.scratch/engine-run-metrics/k0/K0a.md`。按 spec-sr 第 0 节第 2 项逐项标了"已验证 / 挪到 K0b / 不适用",每项附证据原文。其中写明三点:背压确实生效(backpressureWaits=28,9.6 s 的语句里有 9.4 s 在等客户端);FE 先做 IMPERSONATE 鉴权(AuthorizerStmtVisitor),再过目录守卫(ExecuteAsExecutor.requireKnownToDirectory);`current_catalog()` 是探针写错了，应为 `catalog()`。
- 样本:`k0/samples-k0a/`。两个 tgz 原样保留(sha256 见 K0a.md),并原样解压成 `k0-samples/`、`out/`;另有 `index.md`(query id → 场景、SQL、包数、背压)和 `types.md`(按类型列出 mysql_type、charset、列长、flags、decimals、列定义包 hex、单元格 hex 与文本，以及行包原文)。
- 交 SR1 的另外几点(K0a.md"其他发现"):
  - 语句结束后从 ctx 取不到 query id(statements.jsonl 的 srQueryId 全为空),只能用执行期间拿到的值;
  - authorizedUser 的格式是 `'u'@'%'`;
  - processlist 里 od 会话的 Host 为空;
  - 语法错误没有 error_code;
  - p1fix 的 server_version_text 是 `UNKNOWN-UNKNOWN`。

## A.2 解码测试第二组(真实样本)

- 新增 `contrib/od-runtime-collector/src/test/java/com/onedata/sr/collector/MysqlPacketsK0aSamplesTest.java`(8 例):select、null、types-table(BOOLEAN、LARGEINT、DECIMAL(38,9)、DATETIME、VARBINARY、JSON、ARRAY、MAP 各三行，含 NULL)、types-cast(TINYINT 到 STRUCT)、分析错误、语法错误、算术出错得 NULL、INSERT 的 OK。
- 样本是从 K0a 包里原样复制的 8 个文件，放在 `src/test/resources/k0a/`,README 写了 query id 和对应 SQL。期望值来自 SQL 里的字面量和 MySQL 协议常量，不用驱动报告里的解码结果，避免拿自己验证自己。我用一个独立的 Python 解析器核对过每个期望值。
- 撤改：K9(0xFB 不当 NULL)会让 `testNullCells`、`testTheTypesTable`、`testAnArithmeticErrorIsANullResult` 变红。已写进 `toggle-fixes-k.py` 的 K9 说明;plugin-revert 跑 K9 时类清单要加上这个类(见 B.4)。
- `MysqlPacketsTest` 的类注释改为指向第二组。插件单测合计 57 例(49 + 8)。

## A.3 FeInternals:目录服务账号(K0b 的前提，请确认 Q-K0b-1)

开发环境的 onedata-sr 只存在于 LDAP(D1154、D1209)。原来的 `openAsServiceUser` 找不到原生用户就直接失败(`is not a native StarRocks user`),K0b 的所有场景都会在 OpenSession 这一步停下。另外，原来的代码把组设成空集;而开发环境的 IMPERSONATE 授权落在 Ranger 策略 `onedata:system:starrocks-impersonate`(授给 IPA 组 `od_sr_impersonators`)上，没有组一定会被 IMPERSONATE 拒绝。所以我按 `AuthenticationHandler` 的登录路径补了这一支(FeInternals 新 sha1 `76a64251556f`):

- 先查原生用户(和原来一样)。查不到时，按 `Config.authentication_chain` 的顺序取第一个 provider 是 `LDAPAuthProvider` 的 security integration:provider 用它的，`setSecurityIntegration` 设为它的名字，身份为 `UserIdentity.createEphemeralUserIdent(serviceUser, remoteHost)`,不读 user property(与 LDAP 登录后相同)。
- 两条路径都用 `AuthenticationHandler.resolveGroupsFromProviders(identity, serviceUser, groupProviders)` 取组，再 `setCurrentRoleIds`。原生路径用 `Config.group_provider`,目录路径用 integration 的 `group_provider`(为空时退回全局配置)。hpdev 的 `group_provider` 为空，结果仍是空集，K0a 已验证的行为不变。
- 不做目录绑定(没有口令),所以不核实这个账号是否真的在目录里。账号名来自管理员配置;不在目录里的账号没有组，IMPERSONATE 会拒绝。目录里的 DN 不需要:开发环境的 group provider 设了 `ldap_user_search_attr`,按用户名查组(init-starrocks.sh 第 11 行)。
- **D1213(Q1797,人"按推荐"):每次 OpenSession 都向目录核实服务账号还在，不在会话之外缓存身份。**
  - 实现：新类 `ServiceAccountCheck`(纯 Java,不依赖 FE)负责判定;FeInternals 把补丁的 `LDAPAuthProvider.lookupInDirectory(user)` 三态(`DirectoryLookup.Status` FOUND/ABSENT/UNAVAILABLE,port41 HEAD 与 exec-as-external 的 LDAPAuthProvider.java 第 361–451 行，两边相同)转换成 `ServiceAccountCheck.Outcome` 再交给它。用的是登录所走的那个 integration 的 provider。
  - 判定规则:
    - FOUND 且目录报告的登录名里有逐字相同的配置名(区分大小写，与补丁目录守卫的判定一样):通过;
    - FOUND 但只有其他写法，或者 ABSENT:抛 `Refused`,入口返回 **PERMISSION_DENIED**,原文 `od service account <u>, security integration <si> (D1213): it was not found in the directory`(写法不一致时原文是 `… the name must match the login name in the directory exactly, including case`,不回显目录里的写法);
    - UNAVAILABLE、没有回答、查询抛异常：抛 `Unavailable`,入口返回 **UNAVAILABLE**,原文 `… the directory could not be asked (<异常类名>); retry later`。以三态里的 UNAVAILABLE 为准，不回显异常文本。
  - 时机：查询在设置 provider 和解析组**之前**;通过之后再从 group provider 重新解析组(`resolveGroupsFromProviders`,每次 open 都调用)。group provider 自身的组缓存(开发环境 `ldap_cache_refresh_interval` 60 秒)属于 FE,插件不再另外缓存。
  - **原生账号路径不受影响**:hpdev 的 onedata-sr 是原生用户，先查原生用户就命中，不进目录分支，也不做 D1213 查询;`directoryLookupMs` 记为 -1。K0a 已验证的行为不变。
  - 计时：每次 open 的目录查询耗时记在 `Session.directoryLookupMs()`;探针在开了样本时写一行 `k0-samples/sessions.jsonl`,内容为 user、serviceUser、directoryLookupMs 和建服务账号会话的总耗时 serviceSessionMs。
  - 单测 `ServiceAccountCheckTest`(6 例，给目录三态打桩):精确写法通过;ABSENT 被拒(核对整句原文);其他写法被拒且不回显;UNAVAILABLE 的整句原文;无回答或抛异常按 UNAVAILABLE 处理且不带异常文本;每次 open 都重新查询，账号从目录删掉后下一次 open 就被拒。撤改项 **K17**:ABSENT 改成放行，会让 `testAnAbsentAccountIsRefused`、`testEveryOpenAsksTheDirectoryAgain` 变红。FeInternals 里的转换要依赖 FE 运行态，只能在 K0b 实测(S10、S11)。
- 用到的 FE API 在 port41 和 4.1.7(补丁后)上签名一致，并对照两边源码核对了 throws(见 B.2)。`LDAPAuthProvider.DirectoryLookup`(record,`status()`、`loginNames()`、`failureType()`)和 `lookupInDirectory(String)` 两边也相同。`SecurityIntegration.getAuthenticationProvider()` 声明了 `throws AuthenticationException`,已捕获并转为 IllegalStateException。

## A.4 sync 文件数

files **55** = contrib 37(此前 27,加 MysqlPacketsK0aSamplesTest 和 resources/k0a 下 8 个包文件 + README)+ toggle 9 + fe 9。D1213 之后是 **57**(contrib 39:再加 ServiceAccountCheck 和 ServiceAccountCheckTest)。`b12/od-runtime-collector-k0b.conf` 在 `$PLAN/b12/` 下，不在同步前缀里。

# K0b(开发环境 4.1.7)执行步骤

**动环境前的门禁**(主会话的规矩):
- 环境时段要人亲口确认后才排;
- 本节步骤先交主会话核对，核对过才能动环境;
- 开始前确认测试专员的 V1 整套复跑已经跑完，且共享环境已交还(V1 的目标脚本 `deploy/verify/erm/` 会用到同一个 FE);
- 时段内只有本会话的执行者用环境。

**INSTALL/UNINSTALL PLUGIN 需要 root**:由 StarRocks 的 root 在 FE 容器里执行(B.1 的 `SRQ`),批时段时请一并确认。

只用 compose 里现有的 FE 容器 `onedata-dev-od-starrocks-fe-1`(镜像 `onedata-dev/starrocks-fe:4.1.7`,带补丁 jar)。**不改 compose,不改 IPA、Ranger 的任何配置，不建也不改 StarRocks 用户、库和授权**;要是哪一步看起来非改不可，就停下回到"需要决定"。

## B.1 用平台现有入口，还是手工步骤

- 我查了 onedata-platform `deploy/dev/starrocks/`:现有入口是 `up.sh`(构建镜像并拉起)、`init-starrocks.sh`(建 CN/存储卷/catalog/LDAP 对象)、`build-fe-patch.sh`、`verify-fe-patch-image.sh`(只读核对镜像里的补丁 jar)、`smoke-execute-as-external.sh`(只读冒烟)。**没有装 FE 插件的入口**;`redeploy.sh` 也不接受 od-starrocks-fe(README 307–326 行)。
- 所以：装、卸插件用下面的手工步骤，全部是 `docker cp` / `docker exec` 和容器内 root 的 SQL;前后核对复用两个只读脚本(`verify-fe-patch-image.sh`、`smoke-execute-as-external.sh`)。插件包和驱动包的产出要在 cycle.sh 加一个子命令，见 B.6 的 Q-K0b-2。
- 记号:`FE=onedata-dev-od-starrocks-fe-1`;在 onedata-platform `deploy/dev/` 下执行。`SRQ` 是在容器内以 root 执行的查询，口令只在容器里从 `/opt/od/secrets/root.env` 读出，不进 argv,也不打印。
  - 仓库里已有同样的用法:`deploy/dev/starrocks/init-starrocks.sh:94`(`sed -n 's/^LOGIN_PASSWORD=//p' "$ROOT_ENV_FILE"`,文件位置见第 34 行，之后经 `MYSQL_PWD` 带口令，第 25、97 行);`deploy/verify/authz-sr/lib.sh:22`(在 FE 容器内脚本里读 root.env 并 `export MYSQL_PWD`)。
  - **root 只用于三类语句**:只读语句(SHOW、ADMIN SHOW FRONTEND CONFIG、`select sleep(10)` 这类不写数据的查询)、SHOW PLUGINS、INSTALL/UNINSTALL PLUGIN。不用 root 建、改任何用户、库、授权或配置。

```bash
FE=onedata-dev-od-starrocks-fe-1
SRQ() { docker exec -i "$FE" bash -c 'MYSQL_PWD=$(sed -n "s/^LOGIN_PASSWORD=//p" /opt/od/secrets/root.env | head -n1); export MYSQL_PWD; mysql -h127.0.0.1 -P9030 -uroot --batch -e "$1"' _ "$1"; }
K0B=<onedata-platform>/.scratch/engine-run-metrics/k0/k0b      # 本次的原始输出都放这里
```

## B.2 插件在 4.1.7 上的 API 差异(对照 `sr-worktrees/exec-as-external`,即 4.1.7 + 0001–0004)

- 逐个比对了 FeInternals 和插件入口用到的类、方法、字段，结论是**没有签名差异**:类所在模块相同(fe-core/fe-spi/fe-parser/fe-type),方法签名和 throws 相同，受保护字段 `mysqlChannel`、`executor`、`isSend` 相同。xnio 的依赖坐标两边也一样。
- 比对范围:
  - MysqlChannel:构造器、accSequenceId、sendOnePacket、sendAndFlush、flush、realNetSend、close;
  - ConnectContext 的 27 个方法(含 setSecurityIntegration、getDistinguishedName);
  - ConnectProcessor:构造器、processOnce;
  - AuthenticationMgr:getBestMatchedUserIdentityForLogin(两边都声明 `throws AuthenticationException`)、getUserProperty、getSecurityIntegration;
  - AuthenticationHandler.resolveGroupsFromProviders、AuthenticationProviderFactory.create、SecurityIntegration 的 4 个方法、LDAPAuthProvider 类;
  - Config.authentication_chain / group_provider(都是 `String[]`);
  - ConnectScheduler 的 3 个方法和 ConnectionIdExhaustedException;
  - QueryState 的 5 个方法、SessionVariable 的 3 个方法、StmtExecutor.getParsedStmt、QueryStatement、QueryRelation、Expr、ScalarType、Type;
  - UserIdentity:isEphemeral、toString、createEphemeralUserIdent;
  - UserAuthenticationInfo、AccessControlContext、RequestPackage(record)、ProfileManager、FrontendOptions、GlobalVariable.versionComment;
  - Plugin.init/close、AuditPlugin、PluginContext、PluginInfo、PluginException,以及 AuditEvent 的 8 个字段。
- 仍然要在环境里实测的(源码比对证明不了):FE 镜像的 JDK 版本是否满足 plugin.properties 的 `java.version=17.0.0`(B.3 P3);port41 编出来的 class 在 4.1.7 的 jar 上能否加载(INSTALL PLUGIN 和首个 OpenSession 即可证明)。

## B.3 前置核对(只读，约 5 分钟)

| # | 命令 | 期望 |
|---|---|---|
| P1 | `docker ps --filter name=$FE --format '{{.Status}}'` | `Up … (healthy)` |
| P2 | `deploy/dev/starrocks/verify-fe-patch-image.sh --container $FE` | 三个补丁 jar 与记录一致(脚本的 PASS 行) |
| P3 | `docker exec $FE bash -c 'java -version 2>&1 \| head -1; ps -eo user,args \| grep -m1 [S]tarRocksFE \| cut -d" " -f1'` | JDK 17 或更高;第二行是 FE 进程用户，记为 `FEU=<该用户>`(W2 的令牌文件属主要和它一致) |
| P4 | `deploy/dev/starrocks/smoke-execute-as-external.sh` | `冒烟通过`:A 允许 `od_ops_user`、C 目录守卫拒绝 `od_ghost_zz`、D 普通写法被拒。用来证明 Ranger IMPERSONATE 策略、onedata-sr 的 LDAP 登录和目录守卫都在,K0b 不用新授权 |
| P5 | `SRQ "SHOW PLUGINS" > $K0B/before-plugins.txt` | 没有 `od_runtime_collector` |
| P6 | `SRQ "ADMIN SHOW FRONTEND CONFIG" > $K0B/before-fe-config.txt`;`SRQ "SHOW SECURITY INTEGRATIONS; SHOW GROUP PROVIDERS" > $K0B/before-auth.txt` | 保存下来供 C3 对比(只有名字和配置值，不含口令) |
| P7 | `docker exec $FE bash -c 'ls /opt/od-k0 /tmp/od-k0-driver 2>&1; (echo > /dev/tcp/127.0.0.1/9070) 2>&1 \| tail -1'` | 两个目录都不存在;9070 连不上(`Connection refused`) |
| P8 | `SRQ "ADMIN SHOW FRONTEND CONFIG LIKE 'plugin_dir'"` | 记下 plugin_dir(默认 `/opt/starrocks/fe/plugins`) |
| P9 | (D1213,S11 用)`deploy/dev/starrocks/smoke-execute-as-external.sh --ghost od_ghost_sa_zz`;`SRQ "SHOW USERS" \| grep -c od_ghost_sa_zz` | 冒烟通过，其中 C 项是目录守卫拒绝 `od_ghost_sa_zz`,说明目录里没有这个名字;grep 计数为 0,说明它也不是 StarRocks 原生用户。只读，不建对象 |

任何一项不符合期望就 STOP,不动环境。

## B.4 环境写入(逐项列出;授权对象：主会话按本节核对后放行)

| # | 写入 | 命令 | 耗时 | 撤销 |
|---|---|---|---|---|
| W1 | 插件 zip 拷进 FE 容器 `/tmp` | `docker cp $K0B/od-runtime-collector-k0b.zip $FE:/tmp/od-runtime-collector-k0b.zip && docker exec $FE sha256sum /tmp/od-runtime-collector-k0b.zip` | <1 分钟 | R2 删除 |
| W2 | 令牌文件 `/opt/od-k0/od-exec.token`(0400,属主为 P3 记下的 FE 进程用户 `$FEU`) | `head -c 32 /dev/urandom \| od -An -tx1 \| tr -d ' \n' \| docker exec -i -u "$FEU" $FE bash -c 'mkdir -p /opt/od-k0 && umask 077 && cat > /opt/od-k0/od-exec.token && chmod 400 /opt/od-k0/od-exec.token'`(用 `-u` 以 FE 进程用户的身份建文件，属主自然就对;令牌不落宿主磁盘，不打印)。如果 `$FEU` 不能在 /opt 下建目录，改为以 root 建好后在 chmod 400 之前 `chown "$FEU" /opt/od-k0 /opt/od-k0/od-exec.token`。接着核对:`docker exec $FE ls -ln /opt/od-k0/od-exec.token`,期望 `-r--------`,属主 uid 等于 `docker exec $FE id -u "$FEU"`,不符就 STOP(B.11) | <1 分钟 | R4 删除 |
| W3 | **装插件**(FE 元数据里记一条插件，插件目录 `<plugin_dir>/od_runtime_collector`) | `SRQ 'INSTALL PLUGIN FROM "/tmp/od-runtime-collector-k0b.zip"'; SRQ "SHOW PLUGINS"` | 1 分钟 | R1 UNINSTALL、R2 删目录 |
| W4 | **开 9070 端口**:插件在容器内监听 `127.0.0.1:9070`(k0b.conf 的 bind_host);compose 不改，也不映射到宿主或 od 网络 | 随 W3 生效;核对 `docker exec $FE bash -c '(echo > /dev/tcp/127.0.0.1/9070) && echo open'` | 0 | R1 卸载后端口关闭(C2 核对) |
| W5 | 驱动包拷进容器 `/tmp/od-k0-driver`(test-classes、classes、依赖 jar),输出写 `/tmp/od-k0-driver/out` | `docker cp $K0B/k0-driver.tgz $FE:/tmp/ && docker exec $FE bash -c 'mkdir -p /tmp/od-k0-driver && tar -C /tmp/od-k0-driver -xzf /tmp/k0-driver.tgz && rm /tmp/k0-driver.tgz'` | <1 分钟 | R3 删除 |
| W6 | **重启 FE 一次**(场景 S7,验证 FE 重启后的会话) | 见表下的 W6 命令。只重启已有容器，不重建，也不会带起 depends_on 的服务。**不要用 up 或 --force-recreate**:插件还装着时重建，容器层里的插件目录会丢，FE 元数据却还记着这个插件 | 2–4 分钟(start_period 60 s;上限 15 分钟) | 不用撤;S7 之后插件随 FE 一起重新加载 |
| W7 | IMPERSONATE 授权 | **不新增**。用现有 Ranger 策略 `onedata:system:starrocks-impersonate`(组 `od_sr_impersonators` → `user=od_*`,D1154),P4 已证明它生效;不做 SR 原生授权 | 0 | 无 |
| W9 | **(B.8 新增,D1213)换装一次插件**:S9 之后 UNINSTALL,再装 `od-runtime-collector-k0b-sa-absent.zip`(配置里 `od.exec.service_user=od_ghost_sa_zz`,只写在插件自己的配置里，不建用户，也不改 FE、IPA、Ranger 的配置),跑 S11,马上 UNINSTALL | `SRQ "UNINSTALL PLUGIN od_runtime_collector"`;`docker exec $FE rm -rf <plugin_dir>/od_runtime_collector`;`docker cp $K0B/od-runtime-collector-k0b-sa-absent.zip $FE:/tmp/ && SRQ 'INSTALL PLUGIN FROM "/tmp/od-runtime-collector-k0b-sa-absent.zip"'; SRQ "SHOW PLUGINS"` | 2 分钟 | R1–R2(R2 同时删 `/tmp/od-runtime-collector-k0b-sa-absent.zip`) |
| W8 | 测试用户、库 | **不新建**。被模拟用户用现有的 IPA 用户 `od_ops_user`;`od_ghost_zz` 本来就不存在(在策略范围内、目录里没有);`od_sr_denied` 是现有 IPA 账号(2026-11-11 的 fixture impersonate-denied.out 显示代理它被 IMPERSONATE 拒绝;但现行策略资源是 `user=od_*`,字面上覆盖它，所以以 S3 实测为准);场景不建库也不建表 | 0 | 无 |

审计样本写在 `<plugin_dir>/od_runtime_collector/k0-samples/`,随 R2 一起删除;删除之前由 S9 拷出。

W6 命令。写法照 `deploy/dev/redeploy.sh:129`、`lib/stale-mounts.sh:91`:在 `deploy/dev` 下执行，使用默认的 compose 文件(`docker-compose.yml`,加上存在时自动叠加的 `docker-compose.override.yml`),project 名是 `onedata-dev`(docker-compose.yml 第 10 行 `name: onedata-dev`,`.env.example` 的 `COMPOSE_PROJECT_NAME`)。这里显式加 `-p onedata-dev`,免得读到别的 project。不用 redeploy.sh 后面那步 `up -d --no-deps --wait`,因为 up 在配置有变化时会重建容器;改为轮询健康状态:

```bash
cd /home/app/workspaces/onedata-platform/deploy/dev
docker inspect -f '{{.Image}} {{.Id}}' "$FE" | tee $K0B/restart-before.txt
docker compose -p onedata-dev restart od-starrocks-fe
for i in $(seq 1 90); do                                   # 最多 15 分钟(90 × 10 s)
    s=$(docker inspect -f '{{.State.Health.Status}}' "$FE"); [ "$s" = healthy ] && break; sleep 10
done; echo "health=$s after $((i * 10))s"
docker inspect -f '{{.Image}} {{.Id}}' "$FE" | tee $K0B/restart-after.txt
diff $K0B/restart-before.txt $K0B/restart-after.txt && echo "same image, same container (not recreated)"
```

期望:`health=healthy`;两行完全相同(镜像 id 和容器 id 都没变)。15 分钟内没有变成 healthy,或者两行不同，就 STOP 并报给主会话(B.11)。

## B.5 场景(驱动在 FE 容器内用 FE 的 java 运行，连 127.0.0.1:9070;约 15 分钟)

驱动命令(`DRV <场景>`):

```bash
DRV() { docker exec $FE bash -c 'cd /tmp/od-k0-driver && java -cp "test-classes:classes:lib/*" \
    -Dod.k0.scenario="$1" -Dod.k0.target=127.0.0.1:9070 -Dod.k0.token_file=/opt/od-k0/od-exec.token \
    -Dod.k0.user=od_ops_user -Dod.k0.denied_user=od_sr_denied -Dod.k0.ghost_user=od_ghost_zz -Dod.k0.db= \
    -Dod.k0.out=/tmp/od-k0-driver/out com.onedata.sr.collector.K0Driver; cat /tmp/od-k0-driver/out/"$1".txt' _ "$1"; }
```

| # | 场景 | 期望,原样记录 | 对应 spec 验证项 |
|---|---|---|---|
| S1 | `DRV k0b-identity` | **D1209 加测**:OpenSession 成功，说明以只存在于 LDAP 的 onedata-sr 建出了上下文，并执行了 `EXECUTE AS EXTERNAL USER od_ops_user`;`current_user()` = `'od_ops_user'@'%'`,`current_group()` 含 `od_analysts`(对照 fixture allowed.out);Registered 的 authorized_user 是 od_ops_user。如果 OpenSession 报 UNAVAILABLE 或 PERMISSION_DENIED,原文原样记下就 STOP,这就是 D1209 的结论,不改代码重试 | 2 成功路径 |
| S2 | `DRV k0b-ghost` | `GRPC PERMISSION_DENIED EXECUTE AS EXTERNAL USER refused: user 'od_ghost_zz' was not found in any LDAP security integration of authentication_chain`:目录守卫原文，与 directory-refused.out 同文 | 3 目录守卫原文 |
| S3 | `DRV k0b-denied` | 期望 `GRPC PERMISSION_DENIED Access denied; you need (at least one of) the IMPERSONATE privilege(s) on USER od_sr_denied …`(与 fixture impersonate-denied.out 同文;Ranger 路径的文本可能和 K0a 的原生路径不同，原样记下)。如果 OpenSession 成功了(策略 `user=od_*` 覆盖了它),那就是一个发现：原样记下，驱动会立刻关闭会话，不执行任何语句，也不改策略，交主会话判断 | 3 IMPERSONATE 原文 |
| S4 | `DRV k0b-audit` | 两个 QUERY_ID 都能在审计里查到：`user`、`authorizedUser` 是被模拟用户还是 onedata-sr,原样记下;第二条(300 万行计数)记 profileAtAudit | 7、9 |
| S5 | S4 之后约 10 秒:`SRQ "SHOW PROFILELIST"`(只读)里找 S4 第二条的 sr_query_id | 记下审计之后 profile 是否出现 | 9 |
| S6 | `DRV k0b-running`,同时另开一个终端 `SRQ "select sleep(10)"`(root 的并发语句) | 会话 B 的 `show running queries` 能不能看到会话 A(同一用户)和 root 的语句;`show processlist` 里两个 od 会话显示成哪个用户 | 11 |
| S7 | `DRV k0b-restart-before` → W6 重启 FE → 等 healthy → `docker exec $FE bash -c '(echo > /dev/tcp/127.0.0.1/9070) && echo open'` → `DRV k0b-restart-after` | 重启后插件重新加载，9070 又在监听;旧会话 id 返回 `NOT_FOUND od session … does not exist`;新会话 `select 1` 成功。另记重启后 `SRQ "SHOW PLUGINS"` 的状态行 | 8 |
| S8 | 背压 BE 侧:`DRV big`(沿用 K0a 场景;`od.k0.db` 为空，不建表),执行期间 `SRQ "SHOW RUNNING QUERIES"`、`SRQ "SHOW PROC '/current_queries'"` 各执行一次 | 记下语句在背压期间的状态和执行时长 | 5 BE 侧 |
| S10 | **(B.8 新增,D1213)** `DRV k0b-open-latency`(20 次 open/close,`-Dod.k0.repeat=20`,在 S1 之后跑) | 每次都成功;报告里 `OPEN_MS n=20 p50=… p95=…` 是驱动测得的整个 OpenSession 耗时(含 EXECUTE AS)。目录查询本身的耗时在 S9 拷出的 `k0-samples/sessions.jsonl` 里，在本机按 directoryLookupMs 算 p50/p95,两组都写进 K0b.md | D1213 耗时 |
| S9 | 取样本:`docker exec $FE tar -C <plugin_dir>/od_runtime_collector -czf - k0-samples > $K0B/samples-k0b.tgz`;`docker exec $FE tar -C /tmp/od-k0-driver -czf - out > $K0B/out-k0b.tgz`;`ls -l $K0B` | 两个 tgz 都远小于 50 MB | — |
| S11 | **(B.8 新增,D1213)** W9 换装之后执行 `DRV k0b-sa-absent`,再执行 `docker exec $FE tar -C <plugin_dir>/od_runtime_collector -czf - k0-samples > $K0B/samples-k0b-sa-absent.tgz` | `OPEN user=od_ops_user -> GRPC PERMISSION_DENIED od service account od_ghost_sa_zz, security integration od_ipa_ldap (D1213): it was not found in the directory`(integration 名以实际为准)。如果目录不可用，会得到 `GRPC UNAVAILABLE … the directory could not be asked (…)`,原样记下。如果出现 `UNEXPECTED: the session was opened`,就是 D1213 没有生效：按 B.11 STOP | D1213 原文 |

## B.6 回滚与卸载(用完立刻执行;S1 就 STOP 时也要从 R1 做起)

| # | 撤销 | 命令 | 耗时 |
|---|---|---|---|
| R1 | UNINSTALL PLUGIN(同时关掉 9070) | `SRQ "UNINSTALL PLUGIN od_runtime_collector"` | <1 分钟 |
| R2 | 删插件目录和 zip | `docker exec $FE bash -c 'rm -rf <plugin_dir>/od_runtime_collector /tmp/od-runtime-collector-k0b.zip /tmp/od-runtime-collector-k0b-sa-absent.zip'` | <1 分钟 |
| R3 | 删驱动包和输出 | `docker exec $FE rm -rf /tmp/od-k0-driver` | <1 分钟 |
| R4 | 删令牌 | `docker exec $FE rm -rf /opt/od-k0` | <1 分钟 |
| R5 | 撤销授权、删测试对象 | 无:W7、W8 没有做任何写入 | 0 |
| R6 | 恢复 FE 配置 | 插件不改 FE 配置，正常情况下不需要;C3 有差异时停下报给主会话，不自己改 | 0 |
| R7 | 再重启一次(只在需要时) | 只有 C1 仍显示插件、或 FE 日志里卸载报错时，才按 W6 的命令(含前后两次 `docker inspect`)重启一次，然后重做 C1–C3 | 2–4 分钟 |

## B.7 结束时的核对(每条贴实际输出)

| # | 命令 | 期望输出 |
|---|---|---|
| C1 | `SRQ "SHOW PLUGINS"` | 与 `before-plugins.txt` 相同，没有 `od_runtime_collector` |
| C2 | `docker exec $FE bash -c 'ls -d <plugin_dir>/od_runtime_collector /opt/od-k0 /tmp/od-k0-driver /tmp/od-runtime-collector-k0b.zip /tmp/od-runtime-collector-k0b-sa-absent.zip 2>&1; (echo > /dev/tcp/127.0.0.1/9070) 2>&1 \| tail -1'` | 五个路径都是 `No such file or directory`;9070 是 `Connection refused` |
| C3 | `SRQ "ADMIN SHOW FRONTEND CONFIG" \| diff $K0B/before-fe-config.txt -`;`SRQ "SHOW SECURITY INTEGRATIONS; SHOW GROUP PROVIDERS" \| diff $K0B/before-auth.txt -` | 两个 diff 都为空(如有差异，原样贴出，交主会话判断) |
| C4 | 授权没有新增:`deploy/dev/starrocks/smoke-execute-as-external.sh` | 与 P4 相同(`冒烟通过`);W7 没有写入，这条用来证明 Ranger 策略和 LDAP 都还是原样 |
| C5 | `docker ps --filter name=$FE --format '{{.Status}}'` | `Up … (healthy)` |

全部通过后交还环境。K0b 的结论和样本由我写进 `k0/K0b.md`、`k0/samples-k0b/`。

## B.8 时长估计

- 环境外(不占时段):sync → plugin-revert K9(带新类)、K17(`ServiceAccountCheckTest`)→ plugin-ut(63 例)→ plugin-build **k0p3** → Q-K0b-2 的打包与回传，约 40 分钟(hpdev 空闲时)。**D1213 带来的变化**:构建名从 k0b 改为 k0p3;打包多出一份 `od-runtime-collector-k0b-sa-absent.zip`。
- **INSTALL/UNINSTALL PLUGIN 需要 root**(B.1 的 SRQ,只用于只读语句、SHOW PLUGINS、INSTALL/UNINSTALL PLUGIN)。
- 时段内:P 约 5 分钟，W 约 5 分钟,S1–S6 约 10 分钟,S7 约 6 分钟(含重启),S8–S9 约 5 分钟,R+C 约 8 分钟，合计约 40 分钟。**D1213 新增**:P9 1 分钟,S10 2 分钟,W9 + S11 4 分钟，共约 47 分钟。按历史上实际用量约为估计的 2 倍，仍**申请 90 分钟**。
- **B.4 写入项的变化(D1213)**:新增 **W9**,即同一个插件换装一次，配置里写一个目录里不存在的服务账号名，跑完 S11 马上卸载。没有新增授权、用户、库，也不改 FE、IPA、Ranger 的配置。B.3 新增只读核对 P9;B.5 新增 S10、S11。FE 重启的 2–4 分钟里，开发环境的 StarRocks 不可用(Kyuubi 的 StarRocks 引擎、authz-sr 验证都会受影响),时段内不能有别人用环境。

## B.9 需要决定

- **Q-K0b-1 目录服务账号的建上下文方式(A.3,已写好代码，未构建)**。推荐：照 A.3 的做法，按 AuthenticationHandler 的 LDAP 登录路径建临时身份，组来自 group provider,不核实口令(由令牌代替,C1)。不这样做,K0b 的 S1 会停在 `is not a native StarRocks user`,其余场景都跑不了。备选：只把这句失败原文当作 D1209 的结论记下，再另议。确认之前不构建 k0b。
- **Q-K0b-2 cycle.sh 新增子命令 `plugin-k0-pack <name>`**。推荐在 hpdev 上执行:
  1. 在 r5b-ut-branch 里 `mvn test-compile dependency:copy-dependencies -DincludeScope=test`;
  2. 把 test-classes、classes、`target/dependency/*.jar`(放在 `lib/` 下)打成 `k0-driver.tgz`;
  3. 和 `plugin-install` 一样，在 zip 副本里换配置：用 `$PLAN/b12/od-runtime-collector-k0b.conf` 生成 `od-runtime-collector-k0b.zip`,用 `$PLAN/b12/od-runtime-collector-k0b-sa-absent.conf`(D1213,S11)生成 `od-runtime-collector-k0b-sa-absent.zip`(stage 里的 zip 不改);
  4. 打印两份文件的 sha256,超过 50 MB 就 STOP;
  5. 用 scp 拷回本机 `$PLAN/b12/k0b/`,再由主会话复制到 B.1 的 `$K0B`。

  K0Driver 已经加了 `main()`,可以直接用 java 运行，不需要 maven 或 junit 启动器。备选：交人手工打包传输。
- 不需要改 compose、IPA、Ranger;不需要新授权，也不建测试对象。

## B.10 风险

- 插件类是按 port41 的 jar 编译的。B.2 只能证明签名一致，证明不了行为一致;首次 INSTALL PLUGIN 和 S1 失败时，原文就是结论。
- A.3 的目录路径在 port41 和 4.1.7 上都没有编译过、也没有跑过。plugin-ut 不覆盖它(依赖 FE 运行态),只有 S1 能证明。
- S7 重启 FE 时如果插件加载失败,FE 会带着坏插件起来:先 R1–R4,再按 R7 重启一次，然后核对。
- `SHOW PROFILELIST`、`SHOW PROC '/current_queries'` 是只读语句，但输出可能带其他用户的 SQL 文本;贴进 K0b.md 前要删掉别人的语句。
- **给 K4 的前置提醒**:插件现在绑在 `127.0.0.1:9070`(k0b.conf),只有容器内能连。K4 部署时，要改成 od 网络能访问的地址，Kyuubi 才连得上。一期不开 TLS(D1200),只靠令牌认证，所以端口只能开在内网(od 网络，不映射到宿主或外网),到时要人确认。

## B.11 STOP 清单

出现下面任一情况，**先执行 R1–R4,不改代码、不重试**,再做 C1–C5 并贴出输出，然后停下报给主会话:

1. P1–P8 任一项与期望不符(这时还没有写入环境,R1–R4 都是空操作，照样执行并核对);
2. W2 之后令牌文件的属主或权限不是 FE 进程用户、0400;
3. W3 或 W9(INSTALL PLUGIN)失败;
4. S1 返回 UNAVAILABLE 或 PERMISSION_DENIED(原文就是 D1209 的结论，原样记下);S10 有任意一次 open 失败;S11 出现 `UNEXPECTED: the session was opened`(D1213 没有生效);
5. S7 之后 FE 起不来，或者插件加载失败(重启后 `SHOW PLUGINS` 里没有这个插件，或者 9070 不在监听);
6. FE 重启后 15 分钟内没有变成 healthy,或者重启前后 `docker inspect` 的镜像 id、容器 id 不同(说明被重建了)。

P9 不属于 STOP:如果 P9 显示 `od_ghost_sa_zz` 在目录里或者是原生用户，只是不做 W9、S11,其余照常，并在 K0b.md 里记下原因。

第 5、6 条:如果 FE 起不来,`SRQ` 执行不了,R1 就做不了。这时只删能删的文件(R2–R4 在容器还在运行时才能执行),不要自己重建，交主会话处理。

# 8 第 12.1 阶段 SR1(构建名 sr1)

依据：施工说明第 7 节 10 项;平台 spec.md C1(当前版本，已含 K0 结论);K0a.md、K0b.md(F1–F4);notes N34、N35;review-b12-K0-r1。proto 没改(sha256 仍是 `d7f4662c…b1e4`),fe/、be/、gensrc/ 0 改动。没有编译，没有提交。

## 8.1 改了什么

| 文件 | 改动 |
|---|---|
| `OdExecService.java`(新，替代 `OdExecProbeService`) | SR1 正式入口:OpenSession、Execute、Cancel、CloseSession、空闲清理。FE 只经 `FeBackend` 接口访问，所以每条规则都能用假 FE 单测。规则见 8.3 矩阵 |
| `FeBackend.java`(新) | FE 操作接口(open/run/cancel/close/currentQueryId/authorizedUser/outputTypes/feHost/serverVersionText),不属于 C1 |
| `FeInternals.java` | `Session` 实现 `FeBackend.Session`;新增 `BACKEND`(真 FE 实现,类型名写全称，避免被接口里的 Session 遮蔽);`serverVersionText()` 改为反射读 `com.starrocks.common.Version`(它的字段是编译期常量，直接引用会把编译所用 port41 的 "UNKNOWN" 内联进来),交给 `ServerVersion`。D1212/D1213 的目录分支不变 |
| `BatchLimits.java`(新) | 第 4 项，见 8.2 |
| `TypeNames.java`(新) | 第 3 项:没有 analyzed 类型的列(SHOW 等，K0b F4)按 mysql_type/charset 给 StarRocks 类型名，不带宽度;未知码给 `mysql_type_<n>`,保证非空 |
| `ServerVersion.java`(新) | 第 9 项:`版本-提交`;没有提交号时只给版本;FE 是 "UNKNOWN" 或空时给占位 `version unknown (FE built without version information)` |
| `CollectorConfig.java` | 第 1 项:删除 `od.k0.probe.enabled/.samples/.run_as_service_user_for` 和 `k0ProbeEnabled()`、`k0RunsAsServiceUser()` 等，以及只为它们服务的 `bool()`/`optionalUser()`;任何 `od.k0.*` 键都会被拒，带专门的原文 `<key> is a K0 probe key: removed in SR1, the od execution entry has no K0 switches` |
| `OdRuntimeCollectorPlugin.java` | 安装即启动入口(不再看 K0 开关);不收审计事件(SR2 才收);删掉 K0 样本写出;状态行 `od_exec` |
| `OdExecServer.java` | 用 `OdExecService` + `FeInternals.BACKEND`;语句池不变(max_running_statements 个线程，无队列);开会话另用 4 线程的池(队列 = max_sessions),不占 gRPC 线程;日志去掉 "K0 probe" |
| `OdExecProbeService.java`、`K0Samples.java` | **内容清空，只剩注释**(没有类)。原因:`cycle.sh sync` 从不删除 hpdev 树里的文件，旧文件留在 hpdev 会编译失败;提交插件时删除(8.6 Q-SR1-6) |
| `src/main/plugin/od-runtime-collector.conf` | 删掉 `od.k0.*` 三个键 |
| 测试 | 新增 `OdExecServiceTest`(17 例，假 FE 回放 K0a 原包，返回 K0a/K0b 抓到的原文)、`BatchLimitsTest`(5)、`TypeNamesTest`(3,用 K0a 的 SHOW PROCESSLIST / SHOW RUNNING QUERIES 原包)、`ServerVersionTest`(2);`CollectorConfigTest` 删去 2 个 K0 用例、加 `testTheK0KeysAreRefused`;`src/test/resources/k0a/` 加两份 SHOW 原包(README 已登记) |
| `K0Driver.java`(测试，现场驱动) | 默认被模拟用户 `od_ops_user`;拒绝用户默认 **`onedata-ops`(D1214)**;`session` 场景改用 `catalog()`(第 8 项);新增 `sr1-identity`、`sr1-denied`、`sr1-ghost`、`sr1-cancel`、`sr1-batch-limit`;**每个场景都落盘**:`<out>/<场景>.txt`,同样的内容也打到 stdout,另在 `<out>/INDEX.txt` 每个场景追加一行(补 K0b 的证据缺口) |
| `$PLAN/b12/od-runtime-collector-sr1.conf`(新) | 开发环境现场用的配置，即 k0b.conf 去掉 `od.k0.*` |
| `cycle/cycle.sh` | `plugin-k0-pack <name> sr1`:只出 `od-runtime-collector-sr1.zip` 和驱动包，放到 `$PLAN/b12/sr1-pack/`;默认的 k0b 行为不变;`bash -n` 通过 |
| `plan-audit/toggle-fixes-k.py` | K3 的 on 串随代码改为 `} else if (...)`;**删掉 K16**(它撤的 K0 开关已经不存在，编号不复用);新增 K18–K29。本机自检:全部 off → off → on → on,插件目录 sha1 与改前一致,REVERTED 残留 0 |

单测合计 **89** 例(K0Driver 不计)。

## 8.2 第 4 项批大小：选"拒绝",不截断

- 规则:`max_batch_rows`/`max_batch_bytes` 为 0(未填)时用 C1 默认值 1024 / 1 MiB,服务端上限更小就取上限;负数或超过服务端上限(`od.exec.max_batch_rows/bytes`)时，在执行前返回 **INVALID_ARGUMENT**,原文同时写出请求值和上限，例如 `max_batch_rows 1025 is above the server limit 1024`。
- 理由:
  - C1 写的是"不得超过",这是约束客户端的规则;
  - Kyuubi 侧发的默认值和服务端一样，正常路径碰不到上限;
  - 一旦超过，说明两边配置不一致，悄悄截断会把这个不一致藏起来，直到有人去量批大小才发现。
- 被拒的语句不执行，会话照常可用(`testBatchLimitsAboveTheServerAreRefused`)。

## 8.3 C1 条目 × 实现位置 × 测试

| C1 条目 | 实现位置 | 单测(撤改项) | 现场(8.5) |
|---|---|---|---|
| 认证:Bearer 令牌、每次重读令牌文件、轮换时新旧都收 | `OdExecServer.TokenInterceptor`、`Tokens` | `TokensTest`(K13) | badtoken |
| 响应头 `od-exec-version` | `OdExecServer.TokenInterceptor` | `OdExecProtocolContractTest`(K6、K7、K8) | — |
| 身份:以服务账号建上下文，再经 StmtExecutor 执行 `EXECUTE AS EXTERNAL USER`,不直接调 ExecuteAsExecutor | `OdExecService.open`、`OdSql.executeAs`、`FeInternals.run` | `testOpenImpersonatesThroughTheFeStatementPath`;`OdSqlTest`(K14) | sr1-identity |
| 被拒 → PERMISSION_DENIED,带 FE 原文 | `OdExecService.open` | `testAnImpersonationRefusalIsPermissionDeniedWithTheFeText`(K28,用 K0a 的 IMPERSONATE 原文和 K0b 的目录守卫原文) | sr1-denied(D1214 onedata-ops)、sr1-ghost |
| 用户名整串规则 → INVALID_ARGUMENT | `UserNames`、`OdExecService.openSession` | `UserNamesTest`(K5)、`testOpenSessionChecks` | baduser |
| 只在 LDAP 的服务账号(D1212) | `FeInternals.openAsServiceUser` 目录分支 | 只能现场测(依赖 FE 运行态) | K0b 已验证;sr1-identity 复验 |
| D1213 每次 OpenSession 复查目录，三态，不缓存 | `ServiceAccountCheck`、`FeInternals`、`OdExecService.open` | `ServiceAccountCheckTest`(K17)、`testTheServiceAccountOutsideTheDirectoryIsPermissionDenied`(K25,用 K0b S11 原文) | K0b S11 已验证(本次不重测) |
| 令牌即口令:令牌文件 0400 | 部署(W2)、`Tokens` | — | P/W2 核对 |
| 上下文生命周期:ConnectScheduler 登记/注销、setThreadLocalInfo、审计 | `FeInternals.openAsServiceUser/close/run` | 只能现场测 | sr1-identity 的 processlist |
| 会话数上限 → RESOURCE_EXHAUSTED | `OdExecService.reserveSessionSlot` | `testTheSessionLimit`(K22) | — |
| 并发语句上限 → RESOURCE_EXHAUSTED | `OdExecService.execute`(信号量) | `testTheRunningStatementsLimit`(K24) | — |
| 接包:MysqlChannel 子类、列定义、EOF/OK、行、0xFB | `FeInternals.CapturingChannel`、`MysqlPackets` | `MysqlPacketsTest`(K9–K11)、`MysqlPacketsK0aSamplesTest`(K9) | sr1-identity |
| Column.type_name 必填(SHOW 也要有值) | `OdExecService.onColumns`、`TypeNames` | `testShowColumnsGetATypeName`(K20)、`TypeNamesTest` | sr1-identity 的 show processlist |
| Column.precision/scale 取自内部 Type,flags 原样 | `FeInternals.outputTypes`、`OdExecService.onColumns` | `testASelectReplaysTheK0aResult` | — |
| Cell:文本原文、BINARY 原字节、NULL | `OdExecService.sendBatch` | `testASelectReplaysTheK0aResult`、`MysqlPacketsK0aSamplesTest` | — |
| 会话:USE/SET 留在会话上下文;OpenSession 的 session_vars/catalog/database | `OdExecService.open`、`OdSql.setVariable` | `testOpenImpersonatesThroughTheFeStatementPath`(USE)、`OdSqlTest` | session(catalog()) |
| 空闲超时后关闭会话(D1202) | `OdExecService.closeIdleSessions`(服务器定时器每 60 秒) | `testIdleSessionsAreClosed`(K23) | — |
| 一个会话同时只执行一条，第二条 → FAILED_PRECONDITION | `OdExecService.execute` | `testOneStatementAtATime`(K27) | busy |
| `custom_query_id` → Terminal FAILED OD_RESERVED_VARIABLE,不执行 | `OdSql.mentionsReservedVariable`、`StatementStream.run` | `OdSqlTest`(K15)、`testAReservedVariableIsNotRun` | reserved |
| query_id 写进 custom_query_id,结束后清掉(D1193) | `FeInternals.run` | 只能现场测 | K0b audit 已验证 |
| 流控:不 ready 时阻塞执行线程;有界线程池 | `StatementStream.emit`、`OdExecServer` 的池 | 只能现场测 | K0a/K0b big 已验证 |
| 客户端取消或断开流 = Cancel(kill(false)) | `StatementStream.clientGone` | `testADroppedStreamCancelsTheStatement` | — |
| Cancel RPC:found;流以 Terminal CANCELED 结束 | `OdExecService.cancel`、`StatementStream.cancelRequested` | `testCancelStopsTheRunningStatement`(K19) | sr1-cancel |
| 批大小不得超过服务端上限(D1204) | `BatchLimits`、`OdExecService.execute` | `BatchLimitsTest`、`testBatchLimitsAboveTheServerAreRefused`(K21) | sr1-batch-limit |
| ExecuteEvent:Registered 首条,ResultMeta 在第一个 RowBatch 之前,Terminal 最后,seq 递增 | `StatementStream` | `testASelectReplaysTheK0aResult` | sr1-identity |
| Terminal:state、error_code/message 原文、affected_rows、当前 catalog/库、成功时 final_progress 100 | `StatementStream.run` | `testASelectReplaysTheK0aResult` | sr1-identity |
| 错误码:NOT_FOUND(会话不存在) | `OdExecService.execute/cancel` | `testAnUnknownSessionIsNotFound`(K29) | K0b restart 已验证 |
| 错误码:FAILED_PRECONDITION(客户端版本更高) | `OdExecService.openSession` | `testOpenSessionChecks` | — |
| OpenSessionResponse:server_name、server_version_text(K0b F4)、fe_host、idle_timeout_ms、server_version | `OdExecService.open`、`ServerVersion`、`FeInternals.serverVersionText` | `ServerVersionTest`(K26)、`testOpenImpersonatesThroughTheFeStatementPath` | sr1-identity 的 OPEN 行 |
| 插件配置:未知 `od.` 键报错;tls.enabled 只收 false | `CollectorConfig` | `CollectorConfigTest`(K1–K4) | — |
| **第 1 项:K0 开关失效** | `CollectorConfig.unknownKeys`(od.k0.* 一律拒绝);`OdExecService` 里没有绕过 EXECUTE AS 的分支 | `testTheK0KeysAreRefused`(K18) | 8.4 第 5 步：带 K0 配置安装必须失败 |
| 协议登记 sha256 + version | `OdExecProtocol`、`PROTOCOL` | `OdExecProtocolContractTest`(K6–K8) | — |
| Progress、EngineMetrics、GetProfile | **SR2**(GetProfile 目前是 UNIMPLEMENTED) | — | — |
| 多 FE 会话粘滞 | 客户端行为 | — | 单 FE,不适用 |
| 运行中视图(K0b F2)、开会话耗时(K0b F3) | 说明项，插件不另做 | — | — |

**评审核对第 1 项的命令**:`grep -rn "k0\|K0" contrib/od-runtime-collector/src/main` 的命中只能出现在注释里，再加上 `CollectorConfig` 里的 `REMOVED_K0_PREFIX` 和拒绝原文;`grep -rn "run_as_service_user_for\|k0RunsAs" contrib/od-runtime-collector/src/main` 应为空。

## 8.4 实施者清单(sr1,hpdev)

所有命令都在 dev03 的 `$PLAN` 下执行;hpdev 上有别的项目在跑时，命令前加 `ALLOW_BUSY=1`(N13)。不符合期望就贴原文并写 STOP。

1. **sync**

   ```bash
   ./cycle/cycle.sh sync && ./cycle/cycle.sh sync --check
   # 期望:files 69(contrib 50、toggle 9、fe 10),SYNC OK
   ```

   fe 是 10 个，因为 0001–0005 共改了 10 个文件。contrib 50 里包括两个只剩注释的旧文件 `OdExecProbeService.java`、`K0Samples.java`,它们会覆盖 hpdev 上的旧版本。

2. **先红**(K1–K15、K17–K29;K16 已删)

   ```bash
   for x in "CollectorConfigTest:K1" "CollectorConfigTest:K2" "CollectorConfigTest:K3" "CollectorConfigTest:K4" \
            "UserNamesTest,CollectorConfigTest:K5" "OdExecProtocolContractTest:K6" "OdExecProtocolContractTest:K7" \
            "OdExecProtocolContractTest:K8" "MysqlPacketsTest,MysqlPacketsK0aSamplesTest:K9" "MysqlPacketsTest:K10" \
            "MysqlPacketsTest:K11" "RowBatcherTest:K12" "TokensTest:K13" "OdSqlTest:K14" "OdSqlTest:K15" \
            "ServiceAccountCheckTest:K17" "CollectorConfigTest:K18" "OdExecServiceTest:K19" "OdExecServiceTest:K20" \
            "BatchLimitsTest,OdExecServiceTest:K21" "OdExecServiceTest:K22" "OdExecServiceTest:K23" \
            "OdExecServiceTest:K24" "OdExecServiceTest:K25" "ServerVersionTest:K26" "OdExecServiceTest:K27" \
            "OdExecServiceTest:K28" "OdExecServiceTest:K29"; do
       ./cycle/cycle.sh plugin-revert "${x%%:*}" "${x##*:}" || break
   done
   # 期望:28 轮都是 RED 和 PLUGIN-REVERT OK
   ```

   - 变红的用例要和 toggle-fixes-k.py 文件头写的一致;失败原因必须是断言不符，不能是编译错误。
   - K19 撤掉后，被 Cancel 的慢语句要等假 FE 的 20 秒超时才结束，所以这一轮会多花约 20 秒/例。

3. **plugin-ut(绿)**

   ```bash
   ./cycle/cycle.sh plugin-ut "UserNamesTest,CollectorConfigTest,OdExecProtocolContractTest,MysqlPacketsTest,MysqlPacketsK0aSamplesTest,RowBatcherTest,TokensTest,OdSqlTest,ServiceAccountCheckTest,BatchLimitsTest,TypeNamesTest,ServerVersionTest,OdExecServiceTest" sr1-green
   # 期望:BUILD SUCCESS,Tests run 89,Failures 0,Errors 0;没有跑 K0Driver
   ```

   OdExecServiceTest 用真实线程，同一个类连跑 3 遍:`plugin-ut OdExecServiceTest sr1-green-2`、`sr1-green-3`,用来查不稳定。

4. **plugin-build sr1**

   ```bash
   ./cycle/cycle.sh plugin-build sr1
   # 期望同 K.7.4:CONTENTS 3 个文件;unrelocated 0;fe classes 0;打印 zip 的 sha256
   ```

5. **(hpdev 现场，可选，要先有"同意安装 sr1")证明 K0 配置装不上**

   ```bash
   ./cycle/cycle.sh plugin-install sr1 k0
   # 期望:INSTALL PLUGIN 失败,原文含 "od.k0.probe.enabled is a K0 probe key: removed in SR1";最后 plugin od_runtime_collector: not installed
   ```

   - 失败后照常执行 `plugin-uninstall`(清掉容器里的 zip),再执行 `status`。
   - hpdev 上没有 LDAP,SR1 的会话一律会被目录守卫拒绝，所以 SR1 的功能场景不在 hpdev 跑。

6. **打现场包**

   ```bash
   ./cycle/cycle.sh plugin-k0-pack sr1 sr1
   # 期望:k0-driver.tgz、od-runtime-collector-sr1.zip 两份的 sha256 和大小，都不到 50MB;拷回 $PLAN/b12/sr1-pack/,sha256sum -c OK
   ```

7. 写"待现场 sr1",贴出 zip 的 sha256。现场在开发环境做(8.5),要等需求负责人向主会话申请时段，并且人确认之后才能开始。

## 8.5 开发环境现场(沿用 K0b 的 B.1–B.11,差异如下)

- **包和配置**:W1 装的是 `$PLAN/b12/sr1-pack/od-runtime-collector-sr1.zip`,配置是 `b12/od-runtime-collector-sr1.conf`(没有 od.k0.*;服务账号 onedata-sr,监听 127.0.0.1:9070);W5 用 sr1-pack 的驱动包。**不做 W6(重启)和 W9**(重启 K0b 已验证;D1213 K0b 已验证，单测也覆盖)。授权、用户、库照旧不新增。
- **驱动**:`DRV` 与 B.5 相同，只把 `-Dod.k0.denied_user=od_sr_denied` 换成 **`-Dod.k0.denied_user=onedata-ops`(D1214)**。
- **场景**(按顺序跑，每个场景都会写 `/tmp/od-k0-driver/out/<场景>.txt` 和 `INDEX.txt`;S9 收样本放到**全部场景跑完之后**):

| # | 场景 | 期望 |
|---|---|---|
| T1 | `DRV sr1-identity` | OPEN 成功,`server_version_text` 是 FE 的真实版本，或者是占位 `version unknown (FE built without version information)`,原样记下;`current_user()` = `'od_ops_user'@'%'`,`catalog()` = `default_catalog`;`show processlist` 每列 type_name 都有值(varchar/bigint/int) |
| T2 | `DRV sr1-denied` | `GRPC PERMISSION_DENIED Access denied; you need (at least one of) the IMPERSONATE privilege(s) on USER onedata-ops …`;如果出现 `UNEXPECTED: the session was opened` 就 STOP(D1214 的前提不成立) |
| T3 | `DRV sr1-ghost` | `GRPC PERMISSION_DENIED EXECUTE AS EXTERNAL USER refused: user 'od_ghost_zz' was not found …` |
| T4 | `DRV sr1-cancel` | `CANCEL not-… -> found=false`;`CANCEL <q> -> found=true`;`select sleep(20)` 的 TERMINAL 是 `state: CANCELED`;`CANCEL_TO_END_MS` 远小于 18000;之后 `select 1 as after_cancel` SUCCEEDED |
| T5 | `DRV sr1-batch-limit` | 第一条 `STREAM ERROR GRPC INVALID_ARGUMENT max_batch_rows 1000000 is above the server limit 1024`;第二条 SUCCEEDED |
| T6 | `DRV busy`、`DRV reserved`、`DRV baduser`、`DRV badtoken` | 与 K0a 相同(FAILED_PRECONDITION、OD_RESERVED_VARIABLE、INVALID_ARGUMENT、UNAUTHENTICATED) |
| T7 | S9:`docker exec $FE tar -C /tmp/od-k0-driver -czf - out > $K0B/out-sr1.tgz` | out 里有 T1–T6 每个场景的文件和 INDEX.txt |

- **STOP 清单**:沿用 B.11,另加两条：T1 的 OPEN 失败;T4 的 Cancel 之后语句没有以 CANCELED 结束。
- **耗时**:P 约 5 分钟,W 约 5 分钟,T1–T7 约 8 分钟,R+C 约 8 分钟，合计约 26 分钟，申请 60 分钟。仍然需要 root 执行 INSTALL/UNINSTALL PLUGIN。

## 8.6 需要确认(都已按推荐实现，不同意时只改一处)

C1 没有明说下面这几处，我按推荐实现了，请确认:
- **Q-SR1-1 批大小超过上限**:拒绝(INVALID_ARGUMENT),不截断(8.2)。
- **Q-SR1-2 Cancel 的边界**:query_id 必须与正在执行的语句完全一致，空串一律 found=false;会话不存在返回 NOT_FOUND(与 C1 错误码"会话不存在"一致)。
- **Q-SR1-3 CloseSession 关一个不存在的会话**:返回成功(幂等)。理由:engine 在 FE 重启后收到 NOT_FOUND,本来就要关闭 Kyuubi 会话，关闭这一步不该再报错。备选：同样返回 NOT_FOUND。
- **Q-SR1-4 OD_RESERVED_VARIABLE 的流里没有 Registered**:语句没有交给 FE,没有 sr_query_id,所以只发 Terminal。C1 说"Registered 首条",说的是执行了的语句;如果要求一律先发 Registered,就发一个 sr_query_id 为空的。
- **Q-SR1-5 SHOW 列的 type_name 不带宽度**(`varchar`、`bigint`、`int`),precision/scale 为 0;未知类型码给 `mysql_type_<n>`。
- **Q-SR1-6 两个旧文件只剩注释**(8.1)。提交插件时删除，同时在 hpdev 树里手工删掉(需要人或需求负责人准许)。备选：给 cycle.sh 加一个只删插件目录下"本机已不存在的文件"的子命令。
- **Q-SR1-7 插件没有"装了但不开端口"的模式**:C1 的配置表里没有开关，所以 SR1 一装就监听 `od.exec.port`。hpdev 上的默认配置 bind 0.0.0.0,令牌文件路径默认不存在，所有调用都是 UNAUTHENTICATED。

## 8.7 风险

- 没有编译。我按 port41 源码核对了新用到的 FE API(只增加了反射读 `com.starrocks.common.Version` 的两个字段，两边都有);gRPC 1.76 的 `ServerCallStreamObserver` 抽象方法，按本机 m2 里 grpc-stub 1.76.0 的 javap 结果实现。
- `OdExecServiceTest` 用了真实线程和 20 秒超时的等待。Cancel 和开始执行同时发生时，靠 volatile 双检查(先置 fePhase,再看 cancelRequested)保证至少有一边发出 kill;但如果 kill(false) 落在 FE 开始处理语句之前，FE 有可能重置状态，语句照常跑完。这时 Terminal 仍然是 CANCELED(以 cancelRequested 为准),只是语句实际执行完了。现场 T4 只能覆盖"执行中取消"。
- Terminal 发出之前会先释放会话(`release()`),这样客户端收到 Terminal 后马上发下一条也不会撞上 FAILED_PRECONDITION。K0 版没有这样做，这是 SR1 的行为修正。

# 9 SR1 审查 r1 整改 R1-1(构建名 sr1b)

依据:`review-b12-SR1-r1.md` 的 R1-1;平台确认的语义 D1215 ②(Cancel 尽力而为,Terminal 报真实结果，见 spec C1)。proto 没改(`d7f4662c…`);fe/、be/、gensrc/ 0 改动;没有编译，没有提交。

## 9.1 问题与根因(对照 fe-core 源码)

- `ConnectContext.kill(false, msg)`(`ConnectContext.java:1430`):只对当时的 `executor` 调 `cancel`,不置 isKilled,也不留待办标记。
- `StmtExecutor.cancel`(`StmtExecutor.java:1743`):只取消已经存在的 `coord`(DELETE 例外，走 DeleteMgr)。
- `ConnectProcessor` 在解析之后才 `new StmtExecutor` 并 `ctx.setExecutor`(`ConnectProcessor.java:654–655`);coordinator 要到 `execute()` 里规划完成后才有。

所以从语句进入 FE,到 coordinator 出现之前，整段时间里收到的 kill 都会丢失。拦截 `setExecutor`(OdConnectContext 可以覆盖它)也不够：那时 coordinator 还没建，照样落空。插件改不了 fe/,只能在插件这一侧解决。

## 9.2 改法

**a. Cancel 落到语句上**(`OdExecService.StatementStream.cancelRequested/applyCancel`)
- 第一次收到 Cancel 时立刻 kill 一次;只要语句还在 FE 里，之后每 `CANCEL_RETRY_MS`(50 ms)再 kill 一次，直到 `fe.run` 返回为止。重试放在服务器已有的单线程定时器上(`OdExecServer.timer`),不占语句线程。
- **为什么用重试**:"executor 和 coordinator 都已出现"这个时刻没有任何钩子可挂，又不能改 fe/,周期性重放是唯一能保证落到这条语句上的做法。kill(false) 对已经取消的语句、对已经结束的 coordinator 都是空操作，重放没有副作用。代价是每次 kill 都会在 FE 日志里打一行 WARN,这只发生在用户取消之后、语句结束之前的这段时间。
- **不会误伤下一条语句**:`fePhase` 的翻转和每次重试，都在 `cancelLock` 下进行。`fe.run` 一返回就在锁内把 fePhase 置为 false,之后的重试看到 false 就停止。下一条语句要等本语句释放会话后才能开始，所以重试碰不到它。
- 如果在语句进入 FE 之前就收到 Cancel(同样在 `cancelLock` 下判断),语句不执行，直接返回 Terminal CANCELED。这是真实结果。
- 没有 coordinator 的语句(多数 DDL)取消不了，按它实际的结束状态上报。
- **顺带修的一处**:原来 Cancel 一到，流控就会丢弃还没发出的结果行。现在不丢了：取消可能来晚，语句最终 SUCCEEDED,这时结果必须是完整的。只有客户端已经离开流时才停止发送。

**b. Terminal 报真实结果**(`cancelledByTheFe`)
- 只有两种情况报 CANCELED:语句没进 FE 就被取消;FE 确实取消了这条语句。
- 判断"FE 确实取消了":FE 报告 `killed`,或者 FE 的错误原文里带有本语句专属的 kill 文本。
  - 这段文本是 `od statement cancelled by the client (od cancel <8 位随机串>)`。
  - SR1 现场 T4 已经证实,FE 会把 kill 时传入的文本原样放进 Terminal 的 error_message(当时是 `od statement cancelled by the client`)。
  - 因为 kill(false) 不会置 `killed`,所以只能靠这段文本识别。
- 其余情况一律如实上报:SUCCEEDED、FAILED,或者 TIMEOUT。插件自身出异常时报 FAILED / OD_INTERNAL,不再报 CANCELED。

**说明(交给 SR2)**:SR2 写 Kafka 的 QUERY_TERMINAL 和审计时，同样按真实结果写，规则与这里一致(D1215 ②),不能因为收到过 Cancel 就写 CANCELED。

## 9.3 测试与撤改

- **K30**,两处一起撤:撤掉重试(只 kill 一次);恢复"收到过 Cancel 就报 CANCELED"。撤改后下面两个新用例都会变红:
  - `testACancelBeforeTheExecutorExistsStillReachesIt`:假 FE 先"规划"一段时间，这期间 kill(false) 什么也不做;断言 Cancel 被重试了至少 3 次，等 executor 出现后落到它上面;Terminal 为 CANCELED;语句离开 FE 之后不再重试。
  - `testACancelThatCannotTakeEffectReportsTheRealResult`:假 FE 的语句取消不了，并且提交了 2 行;断言 Terminal 为 SUCCEEDED、affected_rows=2;下一条语句照常执行;不再重试。
- 假 FE 按真 FE 的方式回报：被 kill(false) 取消的语句 killed 为假，错误原文就是 kill 时传入的文本。
- K19 的匹配串随调用处的改动更新(`st.cancelRequested("Cancel of the client")`)。本机自检：全部 off → off → on → on,插件目录 sha1 与改前一致,REVERTED 残留 0。
- `FeInternals.openAsServiceUser` 的注释(原来第 224 行)已改：目录分支每次 open 都按 D1213 向目录复查，不做 bind;离线只测 ServiceAccountCheck,运行态由 K0b 和 SR1 现场 T1–T3 验证。

## 9.4 实施者清单(sr1b,hpdev;不去开发环境)

1. **sync**

   ```bash
   ./cycle/cycle.sh sync && ./cycle/cycle.sh sync --check
   # 期望:files 69(contrib 50、toggle 9、fe 10),SYNC OK
   ```

2. **K30 先红**

   ```bash
   ./cycle/cycle.sh plugin-revert "OdExecServiceTest" K30
   # 期望:RED 和 PLUGIN-REVERT OK;变红的是 testACancelBeforeTheExecutorExistsStillReachesIt、testACancelThatCannotTakeEffectReportsTheRealResult
   ```

   - K19 的匹配串改了，所以再跑一次 `plugin-revert "OdExecServiceTest" K19`,期望 RED。
   - 其余各项 sr1 已经红过，这次不重跑。

3. **plugin-ut**

   ```bash
   ./cycle/cycle.sh plugin-ut "UserNamesTest,CollectorConfigTest,OdExecProtocolContractTest,MysqlPacketsTest,MysqlPacketsK0aSamplesTest,RowBatcherTest,TokensTest,OdSqlTest,ServiceAccountCheckTest,BatchLimitsTest,TypeNamesTest,ServerVersionTest,OdExecServiceTest" sr1b-green
   # 期望:BUILD SUCCESS,Tests run 91,Failures 0,Errors 0
   ```

   - 共 91 例，比 sr1 的 89 例多 2 例。r1 审查里估的是 90,以 91 为准。
   - OdExecServiceTest 再单独连跑 2 遍(`sr1b-green-2`、`-3`),期望都是 19/0。

4. **plugin-build sr1b**

   ```bash
   ./cycle/cycle.sh plugin-build sr1b
   # 期望同 8.4 第 4 步
   ```

5. 不去开发环境(r1 审查第 3 条)。现场 T4 当时已经证实,FE 会把 kill 文本放进 error_message。

## 9.5 需要确认

- 没有新的问题需要拍板。D1215 ② 已由平台确认，本次实现与它一致。
- 有一点请知悉：一条长时间解析的语句被取消后，在 coordinator 出现之前,FE 日志里每 50 ms 会多一行 `kill query` WARN。如果嫌太吵，可以把间隔调大，代价是取消的延迟相应变长。

# 10 第 12.2 阶段 SR2(构建名 sr2)

依据：施工说明第 8 节;平台 spec C1(Progress、EngineMetrics、GetProfile、D1215)、C2(Kafka 运行期事件);D1180、D1195;K0b 第 9 项(profile 在审计之后才生成)。proto 没改(sha256 仍是 `d7f4662c…`);fe/、be/、gensrc/ 0 改动;没有编译，没有提交。

## 10.1 改了什么

插件目录 `contrib/od-runtime-collector/`(下面路径都省略 `src/main/java/com/onedata/sr/collector/`):

| 文件 | 行数 | sha1 | 内容 |
|---|---|---|---|
| `RuntimeSample.java`(新) | 98 | `df60a460d1c3` | 一次运行中采样：算子数、percent、扫描行数/字节、CPU、峰值内存、spill;转成 C1 的 Progress / EngineMetrics;"值有变化"的比较(不比 elapsed) |
| `ProfileDigest.java`(新) | 193 | `7e393cc803f2` | 结束后 profile 的算子摘要：按 planNodeId 合并(时间相加、输出行取最大、名字取公共部分),按耗时排序，前 20 进 ProfileSummary,`totalOperators` 是截断前的总数;峰值内存;解析 ExplainAnalyzer 进度 JSON 里的算子数 |
| `Outcomes.java`(新) | 63 | `cb716188f390` | 真实结果的唯一规则(D1215 ②):Terminal、Kafka、审计三处共用 |
| `AuditFacts.java`(新) | 37 | `f076e8b3ec9d` | AFTER_QUERY 事件里用到的字段(C2 字段来源表),在审计线程上拷出 |
| `Redactor.java`(新) | 46 | `7e24f3f03dea` | 错误文本脱敏：先 FE 的 `SqlCredentialRedactor`,再平台 D105 规则;FE 那一遍抛异常时整段替换 |
| `Json.java`(新) | 92 | `844cb91b8bc4` | 极简 JSON 写出(保持字段顺序);插件不引入 JSON 库 |
| `OdStatements.java`(新) | 83 | `8771716dfbc9` | od 语句登记表(Execute 时登记,D1195;上限 10000,D1180)和 od 会话的 FE sessionId 集合 |
| `EventSender.java`(新) | 142 | `1c561cb46057` | 有界队列(10000)+ 后台线程;`offer` 不阻塞，满了丢弃并计数;发送失败计数;计数进 SHOW PLUGINS |
| `KafkaTransport.java`(新) | 66 | `d19ede03bcbb` | 唯一用 Kafka 的类：序列化器传对象、不压缩、acks=1、不开幂等、max.block 5 s |
| `RuntimeEvents.java`(新) | 212 | `c9a2abb240c3` | C2 的 PROGRESS_SNAPSHOT 与 QUERY_TERMINAL:信封字段与顺序照平台样本，取值照 C2 |
| `RuntimeCollector.java`(新) | 182 | `6ece4949b6d7` | AFTER_QUERY 分类(od / OpenSession 的准备语句 / FE 自己的查询 / 直连)、等 profile(每秒一次，最多 5 次,D1180)、发 QUERY_TERMINAL;每 10 s 一个 PROGRESS_SNAPSHOT |
| `OdExecService.java` | 796 | `5fbaa56e04bf` | 运行中采样与 Progress;GetProfile;登记 od 语句;Terminal 改用 Outcomes,带最后一次采样的 metrics 和 final_progress;od 会话的 FE sessionId 在第一条准备语句之前登记，关闭 60 s 后才移除 |
| `FeInternals.java` | 694 | `3e6e59cba12d` | `sample`(QeProcessorImpl 按 custom_query_id 找到语句 → CurrentQueryInfoProvider 统计 → ExplainAnalyzer 算子数 → profile 峰值内存)、`profile`(ProfileManager)、`redactCredentials`、`auditFacts`、`Session.feSessionId` |
| `FeBackend.java` | 61 | `d56b1315174b` | 加 `sample`、`Session.feSessionId`;继承 `RuntimeCollector.Fe`(profile、redactCredentials) |
| `OdExecServer.java` | 145 | `d5ba163a0c96` | 采样线程池(2 个线程，即采样并发上限,D1180) |
| `OdRuntimeCollectorPlugin.java` | 167 | `46152d1a8e6a` | `eventFilter` 只收 AFTER_QUERY;`exec` 只拷字段交给 RuntimeCollector(AuditEventProcessor 只有一个线程，队列满了会挡住查询，所以这里不做任何等待);Kafka 计数进 status() |

测试(`src/test/java/…/collector/`):新增 `RuntimeEventsTest`(7)、`OutcomesTest`(5)、`RedactorTest`(3)、`EventSenderTest`(2)、`ProfileDigestTest`(4)、`RuntimeCollectorTest`(7)、辅助类 `TestJson`(严格 JSON 读取、样本加载);`OdExecServiceTest` 加 3 例(19→22),假 FE 每条语句换一个 query id(和真 FE 一样)。`K0Driver` 加 SR2 场景(10.5)、打印 PROGRESS、`query_timeout_s`、GetProfile。新测试资源:`platform-runtime-events/`(平台的两个样本文件，原样拷贝)、`k0-audit/`(K0a、K0b 的审计原文，原样拷贝),各带 README 记来源和 sha256。

`plan-audit/toggle-fixes-k.py` 加 K31–K48,K30 的第二处改到 Outcomes 上;本机自检 off→off→on→on,插件目录 sha1 与改前一致,REVERTED 残留 0。`cycle/cycle.sh` 加 `plugin-prune`(10.3),`plugin-k0-pack` 接受 `sr2`;`b12/od-runtime-collector-sr2.conf`(新)。

## 10.2 C1/C2 条目 × 实现 × 测试

| 条目 | 实现 | 测试(toggle) |
|---|---|---|
| C1 Progress"值有变化才发,约 2 s 一次" | `StatementStream.sampleOnce`,间隔 `od.exec.progress_interval_ms`(默认 2000);和上次发出的值比较 | `OdExecServiceTest.testRunningSamplesBecomeProgressEvents`(K46) |
| C1 Registered 是首条 | 采样线程也能先发 Registered(`registerOnce` 加锁;采样线程不等锁、不等客户端) | 同上(K47) |
| 只采经 od 入口的查询(D1195) | 采样只在 StatementStream 里开;直连查询没有采样 | `RuntimeCollectorTest.testOdSetupAndDirectQueries`(直连只有 QUERY_TERMINAL) |
| 数据取自 QueryStatisticsInfo 与 RuntimeProfile 的算子计数 | `FeInternals.sample`:CurrentQueryInfoProvider(就是 QueryStatisticsInfo 的数),ExplainAnalyzer 的 total/finished 算子数 | 假 FE 替身(K0 没抓到运行中的 profile);现场 T1 |
| percent:profile 没开或 short-circuit 时不填 | 没有算子数就不填 percent | `ProfileDigestTest.testTheAnalyzerProgress` |
| 不能卡流 | Progress 在客户端没就绪时跳过(下一次更新);Terminal 之后不再发 | `OdExecServiceTest.testRunningSamplesBecomeProgressEvents`(seq 连续、Progress 都在 Terminal 之前) |
| 成功时 percent 收尾到 100 | Terminal.final_progress percent 100,算子数取最后一次采样的总数 | 同上;`testNoSampleNoProgress` |
| Terminal.metrics | 最后一次采样的 EngineMetrics;没采到就不带 | 同上两例 |
| GetProfile 在 Terminal 之后取(K0b 第 9 项) | Terminal 之前、语句未知、别的会话的语句、FE 没有 profile:都回 `profile_available=false`;会话不存在回 NOT_FOUND | `OdExecServiceTest.testGetProfileAfterTheTerminal`(K48) |
| ProfileSummary 前 20、total 是截断前的数 | `ProfileDigest.summary` | `ProfileDigestTest.testTheTopTwentyAndTheTotalBeforeTheCut`(K40)、`testOnePlanNodeIsOneOperator`(K41) |
| C2 eventId `sr:<FE 主机>:<srQueryId>:<eventType>:<sequence>` | `RuntimeEvents.eventId` | `RuntimeEventsTest.testTheEventIdIsTheC2Text`(K31) |
| C2 stream:progress / lifecycle,不是 gateway-lifecycle | `RuntimeEvents.envelope` | `testTheSnapshotIsShapedLikeTheProgressSample`、`RuntimeCollectorTest.testASnapshotEveryTenSeconds`(K32) |
| C2 sourceMode、queryId、Kafka key | od:KYUUBI + `ExecuteRequest.query_id`;直连:DIRECT_STARROCKS + `starrocks:<clusterId>:<srQueryId>`;key = queryId | `testADirectQueryIsDirectStarRocks`(K33)、`testTheTerminalEnvelopeIsShapedLikeTheCapturedCollectorEvent` |
| C2 schemaVersion、sequence、eventTime、clusterId、engine、producerInstance、engineExecutionId、不带 gatewaySessionId | 同上;sequence 在每条查询内跨两个 stream 递增;eventTime 是收到 AFTER_QUERY 的时刻(快照是采样时刻) | `testTheTerminalEnvelopeIsShapedLikeTheCapturedCollectorEvent`(字段名、顺序、取值类型和平台样本第 25 行一致) |
| C2 payload 顶层 normalizedState(真实结果)、errorMessage(已脱敏) | `RuntimeEvents.terminal`;od 语句取它的 Terminal 报的状态，否则按 Outcomes 规则读审计 | `testTheTerminalPayload`、`testAFailedTerminalHasTheErrorAndNoProgress`(K34);`RuntimeCollectorTest.testTheOdTerminalReportsTheStateOfItsTerminal`、`testTheTerminalStateOutranksTheAudit`(K45) |
| D1215 ② 真实结果(Terminal、Kafka、审计同一规则) | `Outcomes.of` | `OutcomesTest`(K35、K36);K30 |
| C2 `payload.starrocks` 字段来源表 | `RuntimeEvents.snapshot/terminal`:user/authorizedUser、state/errorCode/errorMessage、queryTimeMs/pendingTimeMs/returnRows、metrics.*(峰值内存只来自 profile)、progress、totalOperators/topOperators/profileAvailable | `testTheTerminalPayload`、`testTheSnapshotIsShapedLikeTheProgressSample`(取值来自 K0b 审计原文) |
| progress 只在 PROGRESS_SNAPSHOT 和成功的 QUERY_TERMINAL;topOperators 等只在 QUERY_TERMINAL | 同上 | 同上两例 |
| 不带 SQL 原文、不发 QUERY_SUBMITTED | 事件里没有语句字段 | `testTheTerminalPayload`(K0b 原文里的语句不出现在事件里) |
| PROGRESS_SNAPSHOT 每 10 s、只发 od 语句 | `RuntimeCollector.sampled`,间隔 `od.kafka.snapshot_interval_ms`;结束后不再发 | `testASnapshotEveryTenSeconds`(K44) |
| QUERY_TERMINAL:od 与直连都发;OpenSession 的准备语句与 FE 自己的查询不发 | `RuntimeCollector.afterQuery` | `testOdSetupAndDirectQueries`(K42) |
| profile 未到时每秒重试、最多 5 次，仍拿不到只发指标(D1180) | `RuntimeCollector.attempt` | `testTheProfileIsWaitedFor`、`testWithoutAProfileOnlyTheMetricsGoAfterFiveRetries`(K43) |
| 有界队列 + 后台线程，满了丢弃并计数 | `EventSender` | `EventSenderTest`(K39) |
| errorMessage 先脱敏 | `Redactor` | `RedactorTest`(K37、K38),FE 的真实报错原文 |
| kafka-clients relocate | pom 在 12.0 已 relocate 到 `com.onedata.sr.collector.shaded.org.apache.kafka`;plugin-build 检查残留的未 relocate 类(含 `org/apache/kafka`)为 0 | 10.4 第 6 步;现场 T6(R3 冒烟) |
| Kafka 关闭时不发任何事件 | `od.kafka.bootstrap_servers` 为空 → 没有 sender | `testKafkaOffSendsNothing` |

## 10.3 样本来源与 hpdev 旧文件的清理

**样本**
- **平台样本**:onedata-platform `platform-server/perf/src/test/resources/runtime-events/`(e7ddd37c)。我判定它就是平台说的 V1 现成样本:
  - `etlmeta-m3-samples.jsonl` 第 25 行是开发环境里真实采集器写出的事件(平台提交 72830751 "Use a captured collector INSERT event");
  - 第 30 行是 PROGRESS_SNAPSHOT;
  - `runtime-schema-samples.jsonl` 第 5 行是 DIRECT_HIVE(queryId 形如 `hive:<clusterId>:<id>`)。
  - 两个文件原样拷进测试资源;测试先核对 sha256,再拿字段名、字段顺序和取值类型做对照。
  - 样本里没有 StarRocks 的事件。另外样本的 eventId 是 64 位十六进制，与 C2 定的文本格式不同，我按 C2 实现(见 10.6 Q-SR2-1)。
- **StarRocks 的取值**:来自 K0a、K0b 的 `audit.jsonl` 原文，拷进 `k0-audit/`。
  - 它们只抓了 queryId、customQueryId、user、authorizedUser、state、queryTime。
  - sessionId、errorCode、errorMessage 和各项统计没有抓。测试里用到这些字段的地方，都在用例里注明值从哪来(报错原文取自 K0a 的 ERR 包和 SR1 T4 的 Terminal)。
  - 现场 10.5 的 T6 会把真实事件整段存下来。
- **脱敏**:真实报错原文用的是 K0a 三个 ERR 包(未知表、语法错、空值算术)。这三段都不含凭据，用来证明脱敏不误伤。
  - 带口令的报错 K0 没有抓到。这一例是把口令字面量放进 K0a 语法错原文里那个引用输入的位置。
  - 真实样本由现场 T4 采集(Q-SR2-5)。
- **profile**:K0 没有抓到 profile 的计数器树，只有 `SHOW PROFILELIST`。所以 `ProfileDigestTest` 的树是照 port41 `ExplainAnalyzer.parseProfile` 读取的结构搭的。现场 T1 用 GetProfile 和 QUERY_TERMINAL 核对。

**清理**(第 5 项):新增 `cycle.sh plugin-prune [--delete]`。
- 不带参数时只读：对比本机与 hpdev 插件模块的 `src/`,列出 hpdev 上有、本机已经没有的文件，再打印"清单号"(清单内容 sha256 的前 12 位)。
- `--delete` 有三道限制:
  - notes-b12 里要先出现"同意清理 <清单号>";
  - 只删这份清单里的文件，路径只能在 `src/` 下，并且不含 `..`;
  - 删完再列一次。
- 清单变了，清单号也跟着变，所以旧的同意不能沿用。
- 预期 hpdev 上正好是这两个文件:`src/main/java/com/onedata/sr/collector/K0Samples.java`、`OdExecProbeService.java`,清单号 `427d7610e2ec`。
- 这两个文件现在只有注释，留着也能编译，所以清理不挡 sr2 的单测。但要在 `plugin-build sr2` 之前做完，否则 zip 里会多出两个空类。

## 10.4 实施者清单(sr2,hpdev)

都在 dev03 的 `$PLAN` 下执行;hpdev 上有别的项目在跑时加 `ALLOW_BUSY=1`。不符合期望就贴原文并写 STOP。

1. **sync**

   ```bash
   ./cycle/cycle.sh sync && ./cycle/cycle.sh sync --check
   # 期望:files 91(contrib 72、toggle 9、fe 10),SYNC OK
   ```

   contrib 72 = SR1 提交的 48 + 新增 main 11 个 + test 7 个 + 测试资源 6 个(两组样本各 2 个 jsonl 和 1 个 README)。

2. **核对 hpdev 旧文件(只读)**

   ```bash
   ./cycle/cycle.sh plugin-prune
   # 期望:两行 STALE(K0Samples.java、OdExecProbeService.java),"PRUNE LIST 2 个文件，清单号 427d7610e2ec"
   ```

   - 清单不同，或者号不是 `427d7610e2ec`,就 STOP 并贴出清单。
   - 号对的话写"待同意清理 427d7610e2ec"。需求负责人在 notes-b12 里写"同意清理 427d7610e2ec"之后，执行 `./cycle/cycle.sh plugin-prune --delete`。
   - 期望:两行 `removed …`,最后一行是 `PRUNE OK`。

3. **先红**(K31–K48;K30 的第二处改了位置，一起重跑)

   ```bash
   for x in "OdExecServiceTest:K30" "RuntimeEventsTest:K31" "RuntimeEventsTest,RuntimeCollectorTest:K32" \
            "RuntimeEventsTest,RuntimeCollectorTest:K33" "RuntimeEventsTest,RuntimeCollectorTest:K34" \
            "OutcomesTest:K35" "OutcomesTest:K36" "RedactorTest:K37" "RedactorTest:K38" "EventSenderTest:K39" \
            "ProfileDigestTest,RuntimeEventsTest:K40" "ProfileDigestTest:K41" "RuntimeCollectorTest:K42" \
            "RuntimeCollectorTest:K43" "RuntimeCollectorTest:K44" "RuntimeCollectorTest:K45" \
            "OdExecServiceTest:K46" "OdExecServiceTest:K47" "OdExecServiceTest:K48"; do
       ./cycle/cycle.sh plugin-revert "${x%%:*}" "${x##*:}" || break
   done
   # 期望:19 轮都是 RED 和 PLUGIN-REVERT OK
   ```

   - 变红的用例要和 toggle-fixes-k.py 文件头写的一致，失败原因必须是断言不符。
   - K39 变红的原因是 `IllegalStateException: Queue full`:撤改后 `add` 在队列满时抛异常，这正是"会挡住或打断调用方"的表现，算断言不符。
   - K30 一轮要多等约 20 秒(同 8.4)。

4. **plugin-ut(绿)**

   ```bash
   ./cycle/cycle.sh plugin-ut "UserNamesTest,CollectorConfigTest,OdExecProtocolContractTest,MysqlPacketsTest,MysqlPacketsK0aSamplesTest,RowBatcherTest,TokensTest,OdSqlTest,ServiceAccountCheckTest,BatchLimitsTest,TypeNamesTest,ServerVersionTest,OdExecServiceTest,RuntimeEventsTest,OutcomesTest,RedactorTest,EventSenderTest,ProfileDigestTest,RuntimeCollectorTest" sr2-green
   # 期望:BUILD SUCCESS,Tests run 122,Failures 0,Errors 0;没有跑 K0Driver
   ```

   - 122 = sr1b 的 91 + 31(OdExecServiceTest +3,RuntimeEventsTest 7、OutcomesTest 5、RedactorTest 3、EventSenderTest 2、ProfileDigestTest 4、RuntimeCollectorTest 7)。
   - 用真实线程的三个类再连跑 2 遍查不稳定:`plugin-ut "OdExecServiceTest,RuntimeCollectorTest,EventSenderTest" sr2-green-2`、`-3`,期望 31/0。

5. 第 2 步的清理没做完，就不往下走。

6. **plugin-build sr2**

   ```bash
   ./cycle/cycle.sh plugin-build sr2
   # 期望同 8.4 第 4 步:CONTENTS 3 个文件;unrelocated 0(含 org/apache/kafka);fe classes 0;打印 zip 的 sha256
   ```

7. **打现场包**

   ```bash
   ./cycle/cycle.sh plugin-k0-pack sr2 sr2
   # 期望:k0-driver.tgz、od-runtime-collector-sr2.zip 两份的 sha256 和大小，都不到 50MB;拷回 $PLAN/b12/sr2-pack/,sha256sum -c OK
   ```

8. 写"待现场 sr2",贴出 zip 的 sha256。现场在开发环境做(10.5),要等需求负责人申请时段，并且人确认之后才能开始。

## 10.5 开发环境现场(沿用 K0b 的 B.1–B.11 和 8.5,差异如下)

- **包和配置**:W1 装 `$PLAN/b12/sr2-pack/od-runtime-collector-sr2.zip`,配置 `b12/od-runtime-collector-sr2.conf`。它和 sr1 的配置相比有两处不同:
  - `od.cluster_id=onedata-dev`(C2);
  - `od.kafka.bootstrap_servers=od-kafka.ws.com:9092`(compose 里 od-kafka 的 INTERNAL 监听)。
  - W5 用 sr2-pack 的驱动包;`DRV` 照 8.5(`-Dod.k0.denied_user=onedata-ops`)。不做 W6、W9。授权、用户、库照旧不新增。
- **记号**:`KC=$(docker ps -a --filter label=com.docker.compose.project=onedata-dev --filter label=com.docker.compose.service=od-kafka --format '{{.Names}}')`,`ZC` 同样取 `od-zookeeper`。

**前置(加在 B.3 之后，只读;P10 的 docker start 除外)**

| # | 命令 | 期望 |
|---|---|---|
| P10 | `docker ps -a --filter name=$ZC --filter name=$KC --format '{{.Names}} {{.Status}}' \| tee $K0B/sr2-kafka-before.txt` | 记下两者原来的状态(R8 据此恢复)。od-zookeeper 必须是 Up;它不是 Up 就 STOP(Q-SR2-6)。od-kafka 是 Exited 时执行 `docker start $KC`(人已放开),然后每 10 s 查一次 `docker inspect -f '{{.State.Health.Status}}' $KC`,最多 5 分钟，到 healthy 为止。**只 start 这一个容器**,不用 `compose up`,也不碰 `od-kafka-init`(它会建 topic) |
| P11 | `docker exec $KC kafka-topics --bootstrap-server od-kafka.ws.com:9092 --describe --topic etlmeta_runtime_events` | 有这个 topic(compose 里是 3 个分区)。**不存在就 STOP,不建 topic**(broker 可能开着自动建 topic,所以必须在装插件之前查) |
| P12 | `docker exec $FE bash -c '(echo > /dev/tcp/od-kafka.ws.com/9092) && echo open'` | `open`(FE 容器和 Kafka 在同一个 od 网络) |
| P13 | `docker exec $KC kafka-run-class kafka.tools.GetOffsetShell --broker-list od-kafka.ws.com:9092 --topic etlmeta_runtime_events --time -1 > $K0B/sr2-offsets-before.txt` | 三行 `etlmeta_runtime_events:<分区>:<offset>`,只用来记录 |

**场景**(每个场景都写 `/tmp/od-k0-driver/out/<场景>.txt` 和 `INDEX.txt`;驱动输出的 od query id 在 T6 里用来找事件)

| # | 场景 | 期望,原样记录 |
|---|---|---|
| T1 | `DRV sr2-progress` | 两条语句都是 REGISTERED → 若干 PROGRESS → TERMINAL SUCCEEDED。<br>· PROGRESS 至少 1 条，带 `metrics {scan_rows …}`;相邻两条的值不同;seq 连续。<br>· `percent` 出现与否原样记下：要等 FE 收到运行中的 profile 才有，没有也不算失败。<br>· TERMINAL 的 `final_progress` 是 `percent: 100.0`。<br>· 每条语句后面有 `PROFILE … try=n`:记下第几次拿到 `profile_available: true`,以及 top_operators 的前几项(name、plan_node_id、time_ns、output_rows)。5 次都拿不到也原样记下(Q-SR2-4) |
| T2 | `DRV sr2-ends` | 第一条 `TERMINAL state: FAILED`,错误原文是"未知库";第二条(query_timeout_s=1)`state: TIMEOUT`。如果第二条是 FAILED,原样记下 error_code 和原文(说明 FE 的超时不是 EXEC_TIME_OUT,要回来改 Outcomes) |
| T3 | `DRV sr1-cancel` | 同 8.5 T4:`select sleep(20)` 的 TERMINAL 是 `state: CANCELED` |
| T4 | `DRV sr2-secret` | 两条都是 FAILED;原样记下两段错误原文(看 FE 会不会把 `K0secret` 写进报错)。两条语句都不会建出任何对象(表不存在、语法错误) |
| T5 | 直连:`SRQ "select 1 as sr2_direct"`,再执行一次 `SRQ "select @@version_comment"` | 两条都成功(root 的只读语句,B.1 允许) |
| T6 | 等 20 s(等 profile 的重试最多 5 s,再加上发送延迟),然后执行 `docker exec $KC kafka-console-consumer --bootstrap-server od-kafka.ws.com:9092 --topic etlmeta_runtime_events --from-beginning --property print.key=true --timeout-ms 20000 2>/dev/null \| grep '"engine":"STARROCKS"' > $K0B/sr2-kafka.txt; wc -l $K0B/sr2-kafka.txt` | 逐条核对(下表下面的列表) |
| T7 | `SRQ "SHOW PLUGINS"` | od_runtime_collector 的状态里 `od_kafka_sent` > 0,`od_kafka_dropped=0`,`od_kafka_failed=0`,`od_events_waiting_for_profile=0` |
| T8 | S9:`docker exec $FE tar -C /tmp/od-k0-driver -czf - out > $K0B/out-sr2.tgz` | out 里有 T1–T4 每个场景的文件和 INDEX.txt |

T6 逐条核对(`sr2-kafka.txt` 每行是"key TAB JSON"):
1. T1–T4 每条 od 语句都正好有 1 条 QUERY_TERMINAL:
   - key 和 `queryId` 都等于驱动打出的 od query id;
   - `sourceMode` 是 KYUUBI,`stream` 是 lifecycle,`clusterId` 是 onedata-dev;
   - `eventId` 形如 `sr:<FE 主机>:<engineExecutionId>:QUERY_TERMINAL:<sequence>`;
   - `payload.normalizedState` 等于这条语句 TERMINAL 的 state(SUCCEEDED / FAILED / TIMEOUT / CANCELED);
   - `payload.starrocks.user` 是 onedata-sr,`authorizedUser` 是 `'od_ops_user'@'%'`。
2. T1 的两条 QUERY_TERMINAL:
   - `profileAvailable` 和 GetProfile 的结果一致;
   - 拿到 profile 时，`topOperators` 不为空，并且带 `metrics.peakMemoryBytes`;
   - `progress.percent` 是 100.0。
   - `select sleep(15)` 至少有 1 条 PROGRESS_SNAPSHOT,`stream` 是 progress;
   - 同一条查询内 `sequence` 递增，快照在 QUERY_TERMINAL 之前。
3. FAILED、TIMEOUT 的事件里有顶层 `errorMessage`,并且与 `payload.starrocks.errorMessage` 相同;SUCCEEDED 的没有。
4. T5 的两条直连查询:`sourceMode` 是 DIRECT_STARROCKS,`queryId` 是 `starrocks:onedata-dev:<engineExecutionId>`,`user` 是 root,没有 `progress` 快照。
5. `grep -c 'EXECUTE AS' $K0B/sr2-kafka.txt` 为 0。另外，没有 `user` 为 onedata-sr 的 DIRECT_STARROCKS 事件(OpenSession 的准备语句不发)。
6. `grep -c K0secret $K0B/sr2-kafka.txt` 为 0。不为 0 就是脱敏漏了：原样贴出那一行，并按 STOP 处理。
7. `grep -cE 'sleep\(|generate_series|no_such_table' $K0B/sr2-kafka.txt` 为 0(不带 SQL 原文;错误原文里的库名、表名除外，按实际情况判断)。
8. 用一条 QUERY_TERMINAL 和平台样本第 25 行比较顶层键的顺序:`head -1 … | cut -f2 | python3 -c 'import json,sys; print(list(json.load(sys.stdin)))'`,两边一致。

**回滚**:R1–R4 照 B.6。另加两条:
- **R8**:od-kafka 在 P10 时是 Exited 的话，执行 `docker stop $KC` 恢复原状;原来就是 Up 的话不动。
- 写进 topic 的事件撤不回(见 10.7)。

**结束核对**:C1–C5 照 B.7。另加 C6:`docker ps -a --filter name=$KC --format '{{.Names}} {{.Status}}'`,和 `sr2-kafka-before.txt` 里的状态一致。

**STOP 清单**:沿用 B.11,另加:
- P10 时 od-zookeeper 不是 Up,或者 od-kafka 5 分钟内没变成 healthy;
- P11 没有 topic;
- INSTALL PLUGIN 失败，或者 fe.log 里有 `com.onedata.sr.collector.shaded` 相关的 NoClassDefFoundError / ClassNotFoundException(relocate 问题，即 R3);
- T6 里 od 语句的 QUERY_TERMINAL 一条都没有，并且 T7 显示 `od_kafka_sent=0`;
- T6 第 6 条不为 0。

**耗时**:P 约 8 分钟(含 Kafka 启动),W 约 5 分钟,T1 约 3 分钟(长查询的时长要实测),T2–T8 约 6 分钟,R+C 约 10 分钟，合计约 32 分钟。按 2 倍申请 70 分钟。INSTALL/UNINSTALL 照旧要 root。

## 10.6 需要确认(C1/C2 没写明的，都已按推荐实现，不同意时只改一处)

- **Q-SR2-1 eventId 的格式**:按 C2 写成 `sr:<FE 主机>:<srQueryId>:<eventType>:<sequence>`。平台样本(包括第 25 行的真实采集事件)用的是 64 位十六进制。perf 只读 eventId 文本、不解析格式，所以按 C2 实现。如果平台要求统一成哈希，只改 `RuntimeEvents.eventId` 一处。
- **Q-SR2-2 C2 没提到的四个信封字段**:按第 25 行真实事件的写法处理:
  - `ingestTime` 写构建事件的时刻;
  - `gatewaySessionId` 写 null(C2"不带");
  - `gatewayOperationId`:od 语句写 query_id(第 25 行就是这么写的),直连写 null;
  - `engineSessionId` 写 null。
  - 备选：把这四个键去掉。
- **Q-SR2-3 errorMessage**:跟样本一样，只在有错误时出现。C2 写的是"顶层必须有";成功的事件里写空串还是不写？我选了不写，因为样本成功时就没有这个键。
- **Q-SR2-4 GetProfile 的等待**:插件不等。Terminal 之后 profile 还没生成，就立即回 `profile_available=false`,由 engine 决定是否重试(驱动的写法是 1 s 一次、最多 5 次)。备选：插件内部最多等 1 s 再回。另外，会话不存在时回 NOT_FOUND;会话存在但语句不是这个会话的，回 available=false。
- **Q-SR2-5 脱敏规则**:先用 FE 自带的 `SqlCredentialRedactor`,再用平台 D105 的开发环境规则 `(?i)(?<=password=')[^']*`(kyuubi-defaults.conf:129),替换文本与 perf 的相同。
  - 规则写死在插件里，没有加配置键(C1 的配置表里没有这一项)。生产环境如果 Kyuubi 用别的正则，需要加一个 `od.redaction.regex`。
  - 另外,FE 的审计在语句本身带凭据时，会把 errorMessage 置空(`ConnectProcessor.auditedErrorMessage`)。
  - 带凭据的真实报错原文由 T4 采集;如果 FE 根本不会把字面量写进报错，这一例就用 T4 的原文换掉单测里那句拼出来的。
- **Q-SR2-6 od-zookeeper**:od-kafka 依赖它(compose `depends_on`)。人放开的是 `docker start` od-kafka。如果 zookeeper 也停着，要不要一并 `docker start`?推荐一并 start(同样是现有容器，不重建);没得到同意之前，10.5 按 STOP 处理。
- **Q-SR2-7 直连查询的 CANCELED 和 TIMEOUT**:
  - 审计里没有"killed"标志，所以 KILL QUERY 是靠 FE 的文本 `killed manually: `(StmtExecutor:1814)识别的;
  - 超时靠 errorCode `EXEC_TIME_OUT` 或 `TIMEOUT` 识别。
  - 现场 T2 核对超时。KILL QUERY 是一次写操作(杀掉 root 自己的查询),B.1 没有放开，所以这次不测，只在单测里覆盖。要测就请放开 root 执行一条 KILL QUERY。
  - od 语句被管理员 KILL QUERY,同样按 CANCELED 上报(FE 确实取消了它),Terminal 与 Kafka 一致。
- **Q-SR2-8 哪些审计事件不发**:三类不发:
  - OpenSession 的准备语句(EXECUTE AS、SET、USE、SET CATALOG):按 od 会话的 FE sessionId 识别;
  - FE 自己的查询(querySource 是 INTERNAL、MV、TASK);
  - queryId 为空或 `NaN` 的事件。
  - 直连客户端自己设了 custom_query_id 的查询，按直连处理(不在 od 登记表里)。
- **Q-SR2-9 没有进 FE 的 od 语句**:不发 QUERY_TERMINAL。这包括两种语句：执行前就被取消的，和因为 OD_RESERVED_VARIABLE 被拒的。理由：它们没有审计事件，也没有 srQueryId(eventId 拼不出来);网关事件里已经有这一行。
- **Q-SR2-10 进度和 topOperators 的口径**:
  - 运行中的算子数取 `ExplainAnalyzer.analyze(plan, profile)` 输出里的 total/finished_operator_num,也就是 FE 自己的计数。C2 说的是"直接遍历 RuntimeProfile",这里改用了 FE 现成的计数，避免重写它判定算子完成的逻辑。
  - topOperators 按 planNodeId 合并，名字取各算子名的公共部分;结束后的峰值内存，port41 和 4.1.7 的计数器名都是 `QueryPeakMemoryUsagePerNode`(C2 写的 `QueryPeakMemoryUsage` 只出现在实例级 profile 上，合并时被移走了);两个名字都认。
  - QUERY_TERMINAL 的 topOperators 也取前 20。
- **Q-SR2-11 Terminal.metrics**:取运行中最后一次采样。审计里的统计在 Terminal 之后才异步到达，所以没有用它;短语句采不到样本，Terminal 就不带 metrics。

## 10.7 风险

- **没有编译**。新用到的 FE API 我在 port41 和 exec-as-external(4.1.7)两边都对过源码，签名相同:
  - `QeProcessorImpl.INSTANCE.getQueryStatistics()`、`QueryStatisticsItem.getCustomQueryId/getQueryId`;
  - `CurrentQueryInfoProvider.getQueryStatistics(Collection)` 和 `QueryStatistics` 的 getter;
  - `ExplainAnalyzer.analyze(ProfilingExecPlan, RuntimeProfile)`;
  - `ProfileManager.ProfileElement.getRuntimeProfile/plan`、`RuntimeProfile.getChild/getChildList/getCounter/getName`、`Counter.getValue`;
  - `SqlCredentialRedactor.redact`;
  - `AuditEvent` 的 15 个字段;
  - `ConnectContext.getSessionId`。
- **Kafka 的 relocate**:12.0 的 R3 还没做过冒烟。字符串形式的类名(比如 metric.reporters 的 JmxReporter)能不能在插件类加载器里找到，只有现场 T6/T7 能证明。失败时按 STOP 清单处理。
- **事件进的是共享 topic**:现场的事件会写进开发环境共用的 `etlmeta_runtime_events`,撤不回。
  - perf、lineage-analyzer 如果在跑，会读到这些事件。
  - C2 说"先于网关到达的事件被 perf 丢弃并计数",直连的 DIRECT_STARROCKS 是 perf 还不认识的新枚举值;perf 二期之前这些事件预计会被跳过。
  - 开始前请主会话确认可以接受;不接受的话，就要换一个专用 topic(要建 topic,超出这次的授权)。
- **采样每 2 s 对每条运行中的 od 语句做一次 BE RPC**(`CurrentQueryInfoProvider` 只问这条查询所在的 BE),最多 2 个线程同时采。并发语句多的时候，采样间隔会被拉长，但不会影响语句本身。
- **长查询的 percent**:要等 FE 收到运行中的 profile(enable_profile,并且 BE 按 report 间隔上报)才会有，T1 未必能在 10 s 内看到。没有就只发 metrics,这符合 C1"profile 未开时不填"。
- **od 会话的 FE sessionId**:关闭后再保留 60 s,用来认出迟到的审计事件。AuditEventProcessor 的队列如果积压超过 60 s,准备语句有可能被当成直连查询发出去。

## 10.8 SR2 整改(D1216,构建名 sr2b;第 1 项停在核对这一步)

D1216 把 Q-SR2-1 到 Q-SR2-11 都定为按推荐，只改两处。第 2 项已经改完;第 1 项卡在第 25 行反算核对，按指示停下，代码没有动。

**1. eventId 改用平台算法：停下，等确认**

- 源码找到了:`etlmeta_v2/collect/runtime-schema/src/main/java/com/etlmeta/runtime/schema/RuntimeIds.java`(sha1 `40b6ba36598c`,与 onedata-worktrees 下 5 份副本一致)。
  - 算法:`sha256(UTF-8(queryId + "\0" + stream + "\0" + nativeEventId + "\0" + attempt + "\0" + eventType))`,输出小写十六进制;5 个参数都不能为空。
  - Spark 采集器(`RuntimeEventFactory.java:442`)调用时传的是 `eventId(queryId, stream, String.valueOf(sequence), "0", type.name())`。
- 拿平台样本反算(`etlmeta-m3-samples.jsonl`):
  - 30 行里有 23 行按"nativeEventId = sequence、attempt = 0"逐字节对上，所以算法本身没有问题。
  - **第 25 行(真实采集事件)对不上**,同一次采集的第 24 行也对不上，第 28–30 行同样对不上。
  - queryId 换成 `spark:<clusterId>:<app>:<executionId>` 的几种写法，nativeEventId 试 0–39、`98`、app id,分隔符试 `\0`、`:`、`|`、空串，都没有对上。
  - 我的推测：这几行要么是旧版采集器写的，要么采样时改过 queryId(拿网关的 id 换掉了引擎侧的 id),而 eventId 还是按原来的 id 算的。这一点我无法从仓库里证实。
- 按指示停在这里，没有改 `RuntimeEvents.eventId`,也没有加 K49(编号留着)。
- 已经确认的一点：按平台算法和 D1216 的参数(nativeEventId = `<FE主机>:<srQueryId>:<sequence>`,attempt = "0"),eventType 和 stream 都参与哈希;同一条查询内 sequence 又是单调递增的，所以不同事件的 id 不会冲突。
- 等确认之后有两种做法:
  - (a) 用对得上的样本行做测试样本，比如第 18 行(KYUUBI、lifecycle、QUERY_TERMINAL),同时注明第 25 行对不上;
  - (b) 平台先说明第 25 行是怎么算出来的。

**2. gRPC 服务端 keepalive(已改)**

- `CollectorConfig` 加了两个键，键名和默认值按平台定的来:
  - `od.exec.permit_keepalive_s`,默认 60,范围 1–3600;
  - `od.exec.permit_keepalive_without_calls`,默认 true,接受 true/false(不分大小写),其他值报错。
- `OdExecServer.start` 在 NettyServerBuilder 上显式设 `permitKeepAliveTime(…, SECONDS)` 和 `permitKeepAliveWithoutCalls(…)`。
- 插件自带的配置文件和 `b12/od-runtime-collector-sr2.conf` 都写上了这两个键。
- 测试:`CollectorConfigTest.testDefaults` 加了两条断言;新增 `testTheKeepAlivePolicy`。
- **K50**:撤改后这两个键不再读取，值退回 grpc-java 的默认(300 s、false),`testDefaults`、`testTheKeepAlivePolicy` 变红。
  - 局限:builder 那两行接线没有单测能观察到，靠代码审查。真实 server 加 client 的 ping 测试要等几十秒，所以没写。
- 顺带改了一处:`bool()` 改用 switch 写法，因为 if 写法会让 K4 的匹配串出现两次。本机自检 off/on 两轮,sha1 不变,REVERTED 残留 0。

| 文件 | 行数 | sha1 |
|---|---|---|
| `CollectorConfig.java` | 347 | `2d86fd0da667` |
| `OdExecServer.java` | 148 | `4c9fa45b9558` |

**sr2b 的预期**(第 1 项还没改，按现状算):
- sync files 91,不变(没有新文件);
- plugin-ut **123 例**(122 + `testTheKeepAlivePolicy`);
- 先红：只多 `plugin-revert "CollectorConfigTest" K50` 一轮，其余照 10.4。
- 第 1 项定下来之后，会再加 K49 和对应用例，预期数到时一起更新。

### 10.8.1 第 1 项已改(需求负责人选 (a))

- **算法**:`RuntimeEvents.eventId(queryId, stream, nativeEventId, attempt, eventType)` 逐字节照 RuntimeIds 实现：五段用 NUL 连接，UTF-8 编码，取 SHA-256,输出小写十六进制;任何一段为空就报错。
- **参数**:nativeEventId 是 `<FE主机>:<srQueryId>:<sequence>`(`RuntimeEvents.nativeEventId`),attempt 是 "0";queryId 和 stream 取信封里的值。
- **替代关系**:这一改推翻了 10.2 和 10.6 Q-SR2-1 里的文本格式。原来的 K31 删掉，编号不再使用。
- **测试**:`RuntimeEventsTest.testTheEventIdIsTheAlgorithmOfRuntimeIds`(K49),替换了原来的 `testTheEventIdIsTheC2Text`。
  - 用平台样本反算，两行都逐字节一致:`etlmeta-m3-samples.jsonl` 第 18 行(QUERY_TERMINAL、lifecycle、KYUUBI)和 `contract-d108-samples.jsonl` 第 5 行(PROGRESS_SNAPSHOT、progress、KYUUBI)。etlmeta-m3 第 30 行是 PROGRESS_SNAPSHOT,但它对不上，所以换用 d108 的这一行。
  - 同一条查询内，同一个 sequence 落在两个 stream 上，算出的是两个不同的 id。
  - 输出是 64 位十六进制，形式和样本一样。
  - 有一段为空时会报错。
- **新资源**:`contract-d108-samples.jsonl` 原样拷进 `platform-runtime-events/`(sha256 `8e0bdfa6…`,平台提交 ec5609df),README 已补;测试会核对它的 sha256。
- **K32 匹配串**:stream 改成了局部变量，K32 的匹配串跟着更新。
- **自检**:toggle 本机 off/on 两轮,sha1 不变,REVERTED 残留 0。

| 文件 | 行数 | sha1 |
|---|---|---|
| `RuntimeEvents.java` | 245 | `307e2aca975d` |
| `RuntimeEventsTest.java` | 223 | `79ca9e3a7cb8` |

**对不上的行(转平台查，不是 SR 侧的缺陷)**
- `etlmeta-m3-samples.jsonl` 的第 24、25、28、29、30 行，用同一算法都算不出样本里的 eventId,原因不明，已经由需求负责人转给平台。
- 我们没有为了凑上第 25 行去改算法;测试也不用这几行。

### 10.8.2 sr2b 实施者清单(替换 10.4 的第 1、3、4 步，其余照 10.4)

1. **sync**:期望 files 92(contrib 73、toggle 9、fe 10)。contrib 比 10.4 多 1 个文件,`contract-d108-samples.jsonl`。
2. **plugin-prune**:照 10.4 第 2 步，清单号仍然是 `427d7610e2ec`。
3. **先红**(20 轮;K31 已删):

   ```bash
   for x in "OdExecServiceTest:K30" "RuntimeEventsTest,RuntimeCollectorTest:K32" \
            "RuntimeEventsTest,RuntimeCollectorTest:K33" "RuntimeEventsTest,RuntimeCollectorTest:K34" \
            "OutcomesTest:K35" "OutcomesTest:K36" "RedactorTest:K37" "RedactorTest:K38" "EventSenderTest:K39" \
            "ProfileDigestTest,RuntimeEventsTest:K40" "ProfileDigestTest:K41" "RuntimeCollectorTest:K42" \
            "RuntimeCollectorTest:K43" "RuntimeCollectorTest:K44" "RuntimeCollectorTest:K45" \
            "OdExecServiceTest:K46" "OdExecServiceTest:K47" "OdExecServiceTest:K48" \
            "RuntimeEventsTest:K49" "CollectorConfigTest:K50"; do
       ./cycle/cycle.sh plugin-revert "${x%%:*}" "${x##*:}" || break
   done
   # 期望:20 轮都是 RED 和 PLUGIN-REVERT OK
   ```

   - K49 变红的用例是 `testTheEventIdIsTheAlgorithmOfRuntimeIds`,原因是第 18 行的 eventId 对不上。
   - K50 变红的用例是 `CollectorConfigTest.testDefaults` 和 `testTheKeepAlivePolicy`。
4. **plugin-ut**:类列表同 10.4 第 4 步。期望 **Tests run 123**,即 sr2 的 122 加上 `testTheKeepAlivePolicy`;K49 的新用例替换了一个旧用例，总数不变。连跑那三个类，期望仍是 31/0。
5. `plugin-build sr2b`、`plugin-k0-pack sr2b sr2`:期望同 10.4 第 6、7 步。包会拷回 `$PLAN/b12/sr2-pack/`,这个目录要是空的。
6. 现场照 10.5,只改一处:T6 第 1 条里 eventId 的期望改为"64 位十六进制;按 `queryId`、`stream`、`<FE主机>:<engineExecutionId>:<sequence>`、`0`、`eventType` 反算一致"。反算可以用 `python3 -c` 和 hashlib,写法同本节的测试。

## 10.9 SR2 审查 r1 整改 R2-1、R2-2(构建名 sr2c)

依据:`review-b12-SR2-r1.md`;现场原始文件在 onedata-platform `.scratch/engine-run-metrics/k0/k0b-sr2/`。proto 没改;fe/、be/、gensrc/ 0 改动;没有编译，没有提交。

### 10.9.1 F1 的原因(代码和现场证据)

**结论：这条语句的 AFTER_QUERY 根本没有交到插件手里，插件内部没有出错，也没有丢弃它。**

1. **FE 的代码**:`AuditEventProcessor` 只把审计事件发给它手里缓存的插件列表(`AuditEventProcessor.java:86–90`、`:104–108`)。这份列表每 `UPDATE_PLUGIN_INTERVAL_MS = 60 s` 才刷新一次(`:39`;port41 与 4.1.7 相同)。
   - 所以 INSTALL PLUGIN 之后、列表下一次刷新之前，最长 60 s 内审计到的语句，事件只会发给原来的插件(内置的 AuditLogBuilder)。
   - 这就是为什么 FE 审计日志里有这条记录，Kafka 里却没有。
2. **现场证据**:
   - topic 里 17 条 STARROCKS 事件，除了 `438e4291` 的 PROGRESS_SNAPSHOT(01:39:23.9),其余 eventTime 全都 ≥ 01:39:46.98。PROGRESS_SNAPSHOT 来自采样，不经过审计。
   - `438e4291` 在 01:39:31.9 结束;下一条语句 `sleep(15)` 在 01:39:46.98 结束，它的 QUERY_TERMINAL 正常发出。
   - INSTALL(W3)之后 root 经 SRQ 执行过 `SHOW PLUGINS` 等直连查询，这些查询每条都会被审计;可是 01:39:47 之前没有任何一条 DIRECT_STARROCKS 事件。offset 前后的差值是 17,也和看到的事件数一致。
   - 因此插件是在 01:39:31.9 到 01:39:46.98 之间才进入 FE 的列表的。
3. **排除了别的原因**:
   - `438e4291` 在 od 登记表里(它的快照就是从登记表发出的);
   - 过滤条件、等 profile、构建事件这几条路径上，任何 RuntimeException 都会写 WARN。fe.log 里没有这类 WARN;
   - 大 profile 不是原因：同一个 profile,驱动的 GetProfile 第 1 次就拿到并成功算出了 digest。
4. **顺带查出的静默路径**(不是 F1 的原因，一并修了):
   - 等 profile 和构建事件这两步跑在定时器上，抛 `Error` 时 ScheduledExecutor 会把它吞掉，不写日志，等 profile 的计数也不会减;
   - EventSender 的发送线程碰到 `Error` 会直接退出;
   - 等 profile 时读取失败只写了 debug。

### 10.9.2 改法

**R2-1**
- **od 语句一定有 QUERY_TERMINAL**:
  - Execute 流发出 Terminal 之后调用 `RuntimeCollector.ended`。如果 `AUDIT_WAIT_MS` = 30 s 之后 AFTER_QUERY 还没到，就用入口自己知道的信息补发一条 QUERY_TERMINAL:
    - Terminal 的真实状态和报错;
    - 耗时 = 结束时刻 − 开始时刻;
    - 最后一次采样的 scanRows、scanBytes、cpuNanos、spillBytes;
    - user 填服务账号,authorizedUser 照常;
    - profile 照样按每秒一次、最多 5 次去取。
  - 审计里才有的数(pendingTimeMs、returnRows、memCostBytes)不填。
  - 从来没进过 FE 的语句没有 srQueryId,照 Q-SR2-9 不发。
- **每条 od 语句只发一条**:登记表里每条 od 语句有一个 `terminalClaimed`,审计事件和补发谁先到就由谁发。补发之后迟到的审计事件不再发，计数并写 WARN。
- **拿不到 profile 不丢整条**:读 profile 时抛任何 Throwable,都改成"不带 topOperators、profileAvailable=false 照发"(计数并写 WARN),并且不再重试。构建事件时抛 Throwable 也计数并写 WARN。EventSender 的发送线程对任何 Throwable 都计数并继续。
- **所有丢弃、失败、放弃的路径都计数并写 WARN**(第 1 次和每第 100 次写一行):
  - 等 profile 的语句超过上限，或者定时器已经停了;
  - 审计事件没有 query id;
  - 迟到的审计;
  - profile 读取失败;
  - 构建失败;
  - 补发;
  - 发送队列满(EventSender 原有);
  - 发送失败(EventSender 原有)。
- **故意不发的不算丢弃**(只按设计跳过):OpenSession 的准备语句、FE 自己的查询、Kafka 关闭。

**R2-2**
- 新增 `RuntimeCollector.logCountersIfChanged()`。插件每 60 s 调一次;计数和上次不同才写一行 INFO:`od-runtime-collector counters {...}`。
- 这一行包括 od_kafka_sent/dropped/failed/queued、od_events_waiting_for_profile、od_events_terminal_without_audit 和其余各项计数。
- 原来的 status() 计数照旧保留，只是多了几项。

| 文件 | 行数 | sha1 |
|---|---|---|
| `RuntimeCollector.java` | 294 | `7c3449c60c11` |
| `OdStatements.java` | 89 | `401ec7ce020b` |
| `EventSender.java` | 142 | `663331772543` |
| `OdExecService.java` | 799 | `22bea529363a` |
| `OdRuntimeCollectorPlugin.java` | 170 | `21415948498d` |
| `RuntimeCollectorTest.java` | 344 | `f22d4142b0fb` |
| `OdExecServiceTest.java` | 910 | `65cdd57ee830` |

**一处没法在插件里补(交平台知悉)**:插件进入列表之前的那一分钟里，直连查询的 QUERY_TERMINAL 补不了，因为入口只知道 od 语句。
- 这只发生在 INSTALL PLUGIN 之后的第一分钟。
- FE 重启时，插件随 FE 启动加载，处理器第一次就会把它读进列表，所以按代码看不受影响;这一点没有实测。

### 10.9.3 测试与 toggle(K51–K55,先红)

| K | 撤掉什么 | 变红的用例 |
|---|---|---|
| K51 | 不补发 | `RuntimeCollectorTest.testAnOdStatementWithoutAuditIsStillSent`(用 F1 的 od/StarRocks id 和现场最后一次采样的数复现：语句结束了，却一条审计事件都没有);`OdExecServiceTest.testAnOdStatementWhoseAuditNeverComesIsStillSent` |
| K52 | 审计事件不认领语句(会发两条) | `testTheAuditFirstMeansOneEvent`、`testAnOdStatementWithoutAuditIsStillSent`(迟到的审计不再发) |
| K53 | 读 profile 只接 RuntimeException | `testAProfileThatFailsStillSendsTheTerminal`(假 FE 抛 NoClassDefFoundError;撤改后事件丢失) |
| K54 | 计数不变也写日志 | `testTheCountersAreLoggedWhenTheyChange` |
| K55 | OdExecService 不把流的结束交给 collector | `OdExecServiceTest.testAnOdStatementWhoseAuditNeverComesIsStillSent`(假 FE 本来就不写审计，相当于入口层的 F1) |

- 本机自检 off/on 两轮,sha1 不变,REVERTED 残留 0。
- K43 的匹配串随 `giveUp` 更新，需要重跑。

### 10.9.4 实施者清单(sr2c,hpdev)

1. **sync**:期望 files 92(没有新增文件),SYNC OK。
2. **先红**(6 轮):

   ```bash
   for x in "RuntimeCollectorTest:K43" "RuntimeCollectorTest,OdExecServiceTest:K51" "RuntimeCollectorTest:K52" \
            "RuntimeCollectorTest:K53" "RuntimeCollectorTest:K54" "OdExecServiceTest:K55"; do
       ./cycle/cycle.sh plugin-revert "${x%%:*}" "${x##*:}" || break
   done
   # 期望:6 轮都是 RED 和 PLUGIN-REVERT OK
   ```

3. **plugin-ut**:类列表同 10.4 第 4 步。期望 **Tests run 128**:sr2b 的 123,加上 RuntimeCollectorTest 4 例(7→11)、OdExecServiceTest 1 例(22→23)。
   - 连跑 `plugin-ut "OdExecServiceTest,RuntimeCollectorTest,EventSenderTest" sr2c-green-2`、`-3`,期望 36/0。
4. `plugin-build sr2c`、`plugin-k0-pack sr2c sr2`:期望同 10.4 第 6、7 步。
   - 包会拷回 `$PLAN/b12/sr2-pack/`,要先把 sr2b 的包移走(这个目录必须是空的)。
5. 写"待现场 sr2c",贴出 zip 的 sha256。

### 10.9.5 开发环境现场：只验证 F1 和计数日志(约 15 分钟)

沿用 10.5 的记号、前置 P1–P13、写入 W1–W5(W1 改装 `sr2-pack/od-runtime-collector-sr2.zip`,即 sr2c 的包)、回滚 R1–R4 与 R8、结束核对 C1–C6。od-kafka 照旧按需 `docker start`。

| # | 步骤 | 期望,原样记录 |
|---|---|---|
| F1a | W3 的 INSTALL PLUGIN 一完成，就记下时刻 `T0`,并立刻做 W4、W5,接着 `DRV sr2-progress` | 两条语句都 SUCCEEDED,同 10.5 T1。第一条(count)多半会落在列表刷新之前 |
| F1b | 等到 `T0 + 120 s` 之后，再跑一次 `DRV sr2-progress` | 同 F1a。这时插件已经在列表里，走的是审计路径 |
| F1c | 再等 40 s(覆盖 30 s 的补发等待和 5 s 的 profile 重试),然后按 10.5 T6 消费到 `$K0B/sr2c-kafka.txt` | F1a、F1b 的 4 条 od 语句**各正好 1 条** QUERY_TERMINAL,normalizedState 是 SUCCEEDED,两次 count 的 `queryId` 都在。F1a 的 count 如果走的是补发，它的 `payload.starrocks` 里没有 pendingTimeMs、returnRows、memCostBytes,有 queryTimeMs(≈18000),原样记下 |
| F1d | `docker exec $FE bash -c 'grep -h "od-runtime-collector" /opt/starrocks/fe/log/fe.log /opt/starrocks/fe/log/fe.warn.log \| tail -20'`(日志目录以容器里的实际位置为准) | 至少有一行 `od-runtime-collector counters {…}`,里面有 od_kafka_sent、od_kafka_dropped=0、od_kafka_failed=0、od_events_waiting_for_profile=0。F1a 的 count 如果走的是补发，还会有一行 WARN `no AFTER_QUERY for the od statement …`,计数 `od_events_terminal_without_audit=1`。除此之外，没有别的 `dropped`/`not built`/`not read` 类 WARN |
| F1e | 回滚、核对，照 10.5 | 同 10.5 |

**判定**
- **通过**:F1c 的 4 条都在，并且 F1d 有计数行。
- **STOP**:任何一条 od 语句没有 QUERY_TERMINAL,或者有重复的 QUERY_TERMINAL;或者 F1d 没有计数行。

如果 F1a 的 count 恰好在列表刷新之后才结束，那就不会触发补发，`terminal_without_audit=0`,两次都走审计路径。原样记下即可，不算失败，补发这条路径由 K51、K55 的单测覆盖。

**耗时**:P+W 约 8 分钟(INSTALL 上次用了 4 分钟),F1a–F1d 约 4 分钟，回滚和核对约 5 分钟，合计约 17 分钟。按 2 倍申请 35 分钟。

### 10.9.6 需要确认

- **Q-SR2c-1 补发前的等待时间是 30 s**(常量，没有加配置键):
  - 等得太短，审计队列积压时会先补发，迟到的审计带来的 returnRows 等数就丢了(只计数，不会重复发);
  - 等得太长，插件在这段时间里卸载，就一条都发不出去(计数并写 WARN)。
  - 要做成配置键，就加 `od.kafka.audit_wait_ms`(要补进 C1 的配置表)。
- **Q-SR2c-2 补发的事件不标来源**:C2 里没有"来源"字段，所以我没有加。现在要区分是补发还是审计路径，只能看日志里的计数，或者看 payload 里是否缺 pendingTimeMs 和 returnRows。如果平台需要，可以在 `payload.starrocks` 里加 `terminalSource`。

### 10.9.7 sr2c 补充(平台的三点要求;构建名仍是 sr2c,这一节替换 10.9.4 和 10.9.5)

**1. 补发路径的 `payload.errorMessage`**
- 代码本来就符合：补发时把 Terminal 的错误原文放进 `AuditFacts.errorMessage`,`RuntimeEvents.terminal` 再从那里同时写出 `payload.errorMessage` 和 `payload.starrocks.errorMessage`,两者都已脱敏;成功时两个都不写。
- 新增 `RuntimeCollectorTest.testTheTerminalFromTheEndCarriesTheError`(**K56**):
  - 覆盖 FAILED、TIMEOUT、CANCELED,用的是 SR2 现场 T2、T3 的 Terminal 原文;断言两处 errorMessage 都在，并且内容相同;
  - SUCCEEDED 的事件不带 errorMessage。
  - K56 撤掉的是"补发时带上错误原文"这一步，撤掉后这个用例变红。

**2. 两条路径的 eventId 相同**
- **原来不一致的地方**:
  - 两条路径各自调用 `sequence.getAndIncrement()`,如果都发出去，就会拿到两个不同的 sequence,eventId 也就不同;
  - 审计路径的 nativeEventId 用的是审计里的 queryId,FE 重试过的语句，这个值是 executionId,和登记时的 srQueryId 不一样。
- **对齐的做法**:
  - 新增 `OdStatements.Entry.terminalSequence()`,每条语句只取一次 sequence,之后两条路径拿到的都是同一个值;
  - `RuntimeEvents.terminal` 对 od 语句一律用登记时的 srQueryId,它同时用于 nativeEventId 和 engineExecutionId;
  - 两条路径共用 `RuntimeCollector.terminalEvent`。
  - 这样 queryId、stream、nativeEventId(`<FE主机>:<srQueryId>:<sequence>`)、attempt "0"、eventType 五项完全一致。
- 新增 `RuntimeCollectorTest.testBothPathsGiveTheSameEventId`(**K57**):
  - 断言两条路径生成的 sequence、eventId、engineExecutionId 都相同，并且 eventId 等于按 RuntimeIds 反算的值;
  - 审计里的 queryId 换成另一个值(模拟 FE 重试过的语句)之后,eventId 仍然不变。
  - K57 撤掉的是"只取一次 sequence",撤掉后这个用例变红。

**3. 竞态的单测(已有，并补了计数)**
- **补发先到、审计迟到**:`testAnOdStatementWithoutAuditIsStillSent`。
  - 只发一条;迟到的审计计入 `od_events_late_audit`,并写 WARN。
  - 撤掉 K52 后这个用例会变红。
- **审计先到、补发后到**:`testTheAuditFirstMeansOneEvent`(K52)。
  - 只发一条;这次补上了计数 `od_events_end_after_audit`,用例里有断言。
  - **这条路径只计数，不写 WARN**。正常情况下，审计事件都会在 30 s 内先到，所以每条 od 语句都会走一次"补发后到"。写 WARN 的话，每条语句都会有一行，就淹没了真正的异常(见 Q-SR2c-3)。
  - 真正异常的是"补发之后审计才到"(late_audit),这一条写 WARN。

| 文件 | 行数 | sha1 |
|---|---|---|
| `RuntimeCollector.java` | 307 | `cbb1521f0746` |
| `OdStatements.java` | 101 | `6b3bb0ab05ca` |
| `RuntimeEvents.java` | 247 | `8cda7456bace` |
| `RuntimeCollectorTest.java` | 412 | `7864633f0914` |
| `K0Driver.java` | 629 | `a78e0c6d84be` |

K45 的匹配串随代码移位做了更新;toggle 本机自检 off/on 两轮,sha1 不变,REVERTED 残留 0。

**sr2c 实施者清单(替换 10.9.4)**
1. **sync**:期望 files 92(没有新增文件),SYNC OK。
2. **先红**(9 轮):

   ```bash
   for x in "RuntimeCollectorTest:K43" "RuntimeCollectorTest:K45" "RuntimeCollectorTest,OdExecServiceTest:K51" \
            "RuntimeCollectorTest:K52" "RuntimeCollectorTest:K53" "RuntimeCollectorTest:K54" "OdExecServiceTest:K55" \
            "RuntimeCollectorTest:K56" "RuntimeCollectorTest:K57"; do
       ./cycle/cycle.sh plugin-revert "${x%%:*}" "${x##*:}" || break
   done
   # 期望:9 轮都是 RED 和 PLUGIN-REVERT OK
   ```

3. **plugin-ut**:类列表同 10.4 第 4 步。期望 **Tests run 130**:sr2b 的 123,加上 RuntimeCollectorTest 6 例(7→13)、OdExecServiceTest 1 例(22→23)。
   - 连跑 `plugin-ut "OdExecServiceTest,RuntimeCollectorTest,EventSenderTest" sr2c-green-2`、`-3`,期望 38/0。
4. `plugin-build sr2c`、`plugin-k0-pack sr2c sr2`(先把 sr2b 的包移出 `b12/sr2-pack/`)。
5. 写"待现场 sr2c",贴出 zip 的 sha256。

**现场：只验证 F1(替换 10.9.5 的表;前置、写入、回滚、核对仍照 10.9.5)**

| # | 步骤 | 期望,原样记录 |
|---|---|---|
| F1a | W3 的 INSTALL 一完成，就记下时刻 `T0`,做 W4、W5,然后立刻执行 `DRV sr2c-first`,接着执行 `DRV sr2-progress` | sr2c-first 的两条语句：第一条 SUCCEEDED,第二条 FAILED(未知库)。sr2-progress 同 10.5 T1。这几条多半落在 FE 插件列表刷新之前，会走补发 |
| F1b | 等到 `T0 + 120 s` 之后，再执行一次 `DRV sr2c-first` 和 `DRV sr2-progress` | 同 F1a。这时插件已经在列表里，走的是审计路径 |
| F1c | 再等 40 s,然后照 10.5 T6 消费到 `$K0B/sr2c-kafka.txt` | 见下面"F1c 的核对" |
| F1d | 在 fe.log 和 fe.warn.log 里 grep `od-runtime-collector` | 至少有一行 `counters {…}`,其中 od_kafka_dropped=0、od_kafka_failed=0、od_events_waiting_for_profile=0;记下 od_events_terminal_without_audit、od_events_end_after_audit、od_events_late_audit 的值。只允许出现补发的 WARN(`no AFTER_QUERY …`),出现别的 WARN 就记下来 |
| F1e | 回滚和核对，照 10.5 | 同 10.5 |

F1c 的核对:
1. F1a、F1b 共 8 条 od 语句，每条**正好 1 条** QUERY_TERMINAL。
2. 两条失败的语句：`payload.errorMessage` 和 `payload.starrocks.errorMessage` 都在，内容相同(未知库的原文);成功的语句没有 `payload.errorMessage`。
3. 同一个 queryId 不能有两条 QUERY_TERMINAL;每条的 eventId 都能按 RuntimeIds 反算一致，nativeEventId 是 `<FE主机>:<engineExecutionId>:<sequence>`。
4. F1a 里走补发的那几条，记下它们没有 pendingTimeMs、returnRows、memCostBytes。

**判定**
- **通过**:F1c 的 4 条核对都符合，并且 F1d 有计数行。
- **STOP**:有 od 语句没有 QUERY_TERMINAL、有重复的 QUERY_TERMINAL、失败语句缺 `payload.errorMessage`,或者 F1d 没有计数行。
- 如果 F1a 恰好全部落在列表刷新之后(terminal_without_audit 为 0),原样记下即可，不算失败;补发这条路径由 K51、K55、K56 的单测覆盖。

**耗时**:约 18 分钟，按 2 倍申请 35 分钟。

**新增的需要确认**
- **Q-SR2c-3**:"审计先到、补发后到"这条路径只计数(`od_events_end_after_audit`),不写 WARN。理由：这是正常路径，每条 od 语句都会走一次，写 WARN 会淹没真正的异常。如果仍然要求写，可以改成写 INFO,或者每第 N 次写一行。

## 10.10 部署交付：取回基础 zip(`cycle.sh plugin-fetch`)

只改了 `cycle/cycle.sh`(`bash -n` 通过);contrib/、fe/、be/、gensrc/ 都没动，没有提交。

**用法**:`cycle.sh plugin-fetch <stage 名> <本机目标目录> [sha256 前缀]`

- **取的是哪份 zip**:hpdev 上 `plugin-stage/<stage 名>/od-runtime-collector.zip`,也就是 plugin-build 打出来的基础 zip。plugin-k0-pack 换过配置的副本不碰。
- **前置检查**(任一不过就 STOP,不传):
  - stage 名只能是小写字母、数字、`-`;目标目录要写绝对路径;
  - stage 里有这个 zip;
  - `sync --check` 通过，证明这个 zip 对应本机现在的源码;
  - zip 不超过 50MB;
  - 给了第三个参数时，zip 的 sha256 要以它开头。
- **只读核对**:在 hpdev 上用 python zipfile 读 zip 里唯一的那份 `plugin.properties`,打印 `name`、`version`、`classname`。不解压到盘上。
- **传回**:
  - 目标目录不存在就建;目录里已有 `od-runtime-collector.zip` 或 `.part` 时 STOP,不覆盖;
  - 先 scp 成 `.part`,本机算出的 sha256 和字节数都与 hpdev 一致，才改名成 `od-runtime-collector.zip`(`mv -n`);
  - 不一致就 STOP,并留下 `.part` 待查。
- **输出**:打印 hpdev 上和本机的 sha256、字节数;最后一行是 `PLUGIN-FETCH OK: …`。
- **目标目录**:平台仓库的 `deploy/dev/starrocks/od-runtime-collector/` 已被同目录的 `.gitignore` 忽略(第 3–4 行),zip 不会进 git。

**实施者清单**(dev03 的 `$PLAN` 下;hpdev 上有别的项目在跑时加 `ALLOW_BUSY=1`;不符合期望就贴原文并写 STOP)

```bash
./cycle/cycle.sh plugin-fetch sr2c /home/app/workspaces/onedata-platform/deploy/dev/starrocks/od-runtime-collector \
    e27bde2f36b7529827921d8aa051bea9723f76f848b07fe1dd510048dfea0cc5
```

期望输出(依次):
1. `files 92, total …MB`,接着 `SYNC OK: 92 个文件两边 sha256 一致`(sync --check 的输出);
2. `hpdev /usr/local/devstack/tpcds-ab/plugin-stage/sr2c/od-runtime-collector.zip: <字节数> bytes, sha256 e27bde2f36b7…`(字节数小于 50MB);
3. 三行 properties:
   - `plugin.properties name=od_runtime_collector`
   - `plugin.properties version=1.0.0`
   - `plugin.properties classname=com.onedata.sr.collector.OdRuntimeCollectorPlugin`
4. `PLUGIN-FETCH OK: /home/app/workspaces/onedata-platform/deploy/dev/starrocks/od-runtime-collector/od-runtime-collector.zip <字节数> bytes, sha256 e27bde2f36b7…(与 hpdev 一致)`。

之后贴出 `ls -l <目标目录>` 和 `git -C /home/app/workspaces/onedata-platform status --porcelain deploy/dev/starrocks/`。后者期望为空，因为这个目录被忽略了。

**STOP 时怎么办**:
- 报"已经存在，不覆盖":先确认目录里那份 zip 的来历，交需求负责人决定是否移走，不要自己删。
- 报"sha256 不是期望的":说明 stage 里的 sr2c 被重新构建过，贴出实际的 sha256 交需求负责人。

## 10.11 V1 实跑：长查询 profileAvailable=true 但 topOperators=[](构建名建议 sr2d)

基线是 SR2 的提交 `a3cf30b8e3d`。proto 没改;fe/、be/、gensrc/ 0 改动;没有编译，没有提交。真实 profile 原文还没有拿到，所以正则那一支(ii)这次不动。

### 10.11.1 平台的诊断：和代码对得上

- **attempt 只在拿不到时重试**:`RuntimeCollector.attempt` 只在 `profile == null` 时重试(原第 218 行),最多 5 次，每次隔 1 s。
- **空摘要会被当成已就绪**:`FeInternals.profile`(第 534–541 行)只要 ProfileManager 里有这个元素、能解析出 RuntimeProfile,就返回 `ProfileDigest.walk(...)`。树里一个算子都认不出来时，返回的是一个算子列表为空的非 null 摘要，于是不会再重试。
- **事件就自相矛盾了**:`RuntimeEvents.terminal` 第 223 行写的是 `profileAvailable = profile != null`,所以会出现 `true` 配上 `topOperators=[]`、`totalOperators=0`。GetProfile 也一样：原 `OdExecService.profileSummary` 拿到非 null 就回 `available=true`。
- **原因 (i) 和 (ii) 现在都排除不了**。还要补一点:SR2 现场的 438e4291 在运行中就已经有 profile 元素(第 7 次 PROGRESS 起带 percent)。所以对长查询来说，审计到达时第一次取到的，可能还是运行中的那份 profile。在 BE 的最终报告合并之前，那份树里有可能一个算子都没有，这属于 (i)。

### 10.11.2 改动

- `ProfileDigest.usable(d)`:摘要为 null 或者算子数为 0,都返回 null,即"未就绪"。
- `RuntimeCollector.attempt`:
  - 就绪的条件改为 `found != null && found.totalOperators() > 0`;
  - 不就绪就照旧重试，每次 1 s、最多 5 次;重试期间算子出现了，就按有算子发;
  - 重试用完仍然是 0 个算子，就按 `profileAvailable=false` 发(D1216 第 4 条),这时 totalOperators 是 0,topOperators 是 [],也不带 peakMemoryBytes;
  - 新增计数 `od_events_profile_empty`,同时写 WARN(第 1 次和每第 100 次写一行)。
- `OdExecService.profileSummary`(GetProfile):用 `usable`。算子数为 0 回 `profile_available=false`,和没有 profile 一样;engine 照常可以重试。
- 正则 `^(.*?) \(.*?plan_node_id=([-0-9]+)\).*$` 没有改。真实原文到了以后，如果属于 (ii),就按原文修 `walk`,测试样本也用原文。

| 文件 | 行数 | sha1 |
|---|---|---|
| `RuntimeCollector.java` | 318 | `ab6699f95103` |
| `ProfileDigest.java` | 202 | `c4722896522b` |
| `OdExecService.java` | 800 | `4376c6c8fa5d` |
| `RuntimeCollectorTest.java` | 469 | `0dfe5334994f` |
| `OdExecServiceTest.java` | 927 | `73eded0aeb45` |

### 10.11.3 测试与 toggle(K58–K60,先红)

测试里的空摘要是替身，因为还没有抓到真实的 profile 原文。

| K | 撤掉什么 | 变红的用例 |
|---|---|---|
| K58 | 0 个算子也当成已就绪，不再重试 | `RuntimeCollectorTest.testAnEmptyProfileIsLookedUpAgain`(断言重试了 5 次);`testOperatorsThatComeDuringTheRetriesAreSent`(前两次取到空摘要，第 3 次有算子，断言按有算子发出) |
| K59 | 重试用完仍是 0 个算子，照样按 available 发 | `testAProfileThatStaysEmptyIsNotAvailable`(断言 profileAvailable=false、totalOperators=0、topOperators=[],计数为 1) |
| K60 | GetProfile 对 0 个算子回 available=true | `OdExecServiceTest.testGetProfileWithoutOperatorsIsNotAvailable` |

- K43 的匹配串跟着改成了 `!ready`,所以 K43 也要重跑。
- toggle 本机自检 off/on 两轮,sha1 不变,REVERTED 残留 0。

### 10.11.4 实施者清单

1. **sync**:期望 files 92(没有新增文件),SYNC OK。
2. **先红**(4 轮):

   ```bash
   for x in "RuntimeCollectorTest:K43" "RuntimeCollectorTest:K58" "RuntimeCollectorTest:K59" "OdExecServiceTest:K60"; do
       ./cycle/cycle.sh plugin-revert "${x%%:*}" "${x##*:}" || break
   done
   # 期望:4 轮都是 RED 和 PLUGIN-REVERT OK
   ```

3. **plugin-ut**:类列表同 10.4 第 4 步。期望 **Tests run 134**:sr2c 的 130,加上 RuntimeCollectorTest 3 例(13→16)、OdExecServiceTest 1 例(23→24)。
   - 连跑 `plugin-ut "OdExecServiceTest,RuntimeCollectorTest,EventSenderTest" <tag>-2`、`-3`,期望 42/0。
4. `plugin-build <构建名>`:期望同 10.4 第 6 步。构建名我建议用 sr2d,由需求负责人定。
5. 真实 profile 原文到了以后，判断属于 (i) 还是 (ii)。如果是 (ii),修 `walk`,样本用原文，另加 K 编号，这份清单再更新。

### 10.11.5 真实 profile 原文的测试(构建名定为 sr2d)

**样本**
- 三份原样拷进 `src/test/resources/profile-samples/`,README 里记了来源和 sha256,测试会逐个核对:
  - `01a201c2-…-t0.txt`:20 亿行查询，结束后立刻取到的那份;t5、t15 与它逐字节相同，所以没有重复拷贝。
  - V1 的 `01a201aa-…txt`。
  - select 1 的 `01a201c3-…-short.txt`。
- 没有手工构造任何树。

**新测试 `ProfileDigestRealSamplesTest`**(4 例)
- **读原文**:测试里写了一个很小的缩进解析器，把 FE prettyPrint 的文本读回成 `ProfileDigest.Node` 树：
  - `Name:` 是节点，名字就是 RuntimeProfile 的 name,冒号是 prettyPrint 加的;
  - `- Key: value` 是计数器，归属于它上方缩进更小的最近一个节点;
  - 值按 FE 的写法换算：`(2000000000)` 取精确值，`10s534ms`、`75.006us` 换成纳秒，`359.898 KB` 换成字节。
- **t0**:原文里有 8 行带 `plan_node_id=` 的算子，算出 **6 个 plan node**,按耗时排序依次是：
  1. 4 AGGREGATE_BLOCKING,10 534 075 006 ns,输出 1 行;
  2. 2 TABLE_FUNCTION,3.366 s,输出 2e9 行;
  3. 3 PROJECT,1.081 s,输出 2e9 行;
  4. -1 RESULT_SINK,181 642 ns;
  5. 0 UNION_CONST_SOURCE,31 690 ns;
  6. 1 PROJECT,18 969 ns。
  - 峰值内存 368 536 B,即 `QueryPeakMemoryUsagePerNode: 359.898 KB`。
  - 这份摘要是就绪的(usable)。
- **V1**:7 行算子，算出 **5 个 plan node**,id 依次是 2、3、-1、0、1;AGGREGATE_BLOCKING 的耗时是 512 304 467 ns,峰值内存 269 056 B。
- **为什么是 6 个和 5 个，不是 8 个和 7 个**:walk 按 planNodeId 合并算子，这是 C2 定的(nodeId = planNodeId,totalOperators 是截断前的 plan node 数)。和 SR2 现场 GetProfile 拿到的 6 个一致，也和 ExplainAnalyzer 的 total_operator_num 一致。
  - 合并的是：node 4 的 SINK 和 SOURCE;node -1 的 RESULT_SINK 和 CHUNK_ACCUMULATE。
  - 如果平台要的是"算子行"的数目，那是另一种口径，需要改 C2(Q-V1-1)。
- **空 profile**(select 1,原文只有一个换行):文本里没有树。在 FE 上，这时 ProfileElement 没有内容，`FeInternals.profile` 返回 null。只有 `Query:` 而没有算子的树也一样，`usable` 返回 null。
  - 现在的处理：两种都算"未就绪",collector 每秒重试一次、共 5 次，然后按 `profileAvailable=false` 发;GetProfile 回 `profile_available=false`。
  - 用例里写明了这一点，并指向已有的 `testWithoutAProfileOnlyTheMetricsGoAfterFiveRetries` 和 `testAProfileThatStaysEmptyIsNotAvailable`。
- **K61**:把算子正则改成只认非负的 plan_node_id。撤改后丢掉 -1 那个节点，下面这些用例变红：`testTheFinalProfileOfTheLongQuery`、`testTheV1LongQuery`、`ProfileDigestTest.testOnePlanNodeIsOneOperator`。
  - 这个 toggle 不是修缺陷，是用来证明真实样本的用例能拦住以后对正则的改动。
  - K40、K41 撤改后，真实样本的用例也会变红。

**重试窗口够不够**(读 port41 源码，只给建议，没有改)
- **最终 profile 是异步写入的**:
  - `StmtExecutor` 在语句结束后调用 `tryProcessProfileAsync`(`StmtExecutor.java:1127`)。
  - 只要 `enable_async_profile` 开着，就在 `QueryRuntimeProfile` 上挂一个监听(`DefaultCoordinator.java:1399–1423`)。
  - 等 BE 的最终报告都到齐，才 `pushProfile` 最终版(`StmtExecutor.java:1640`)。
  - 最长等待时间是会话变量 `profile_timeout`,默认 **10 s**(`SessionVariable.java:1661–1662`);等待期间这条查询挂在 `monitorQuery` 上(`StmtExecutor.java:1145–1148`)。
  - 样本里的 `IsProfileAsync: true` 也证实了这一点。
- **审计在这之前就发出了**:审计发生在 `processOnce` 之内。所以 AFTER_QUERY 到达时,ProfileManager 里可能还是运行中的那份 profile——`saveRunningProfile` 每 `runtime_profile_report_interval` 推一次(`QueryRuntimeProfile.java:340–357`),也可能什么都还没有。
  - 实施者取样时，结束后立刻取到的已经是最终版。说明通常很快;但最坏情况下要等到 `profile_timeout`。
- **结论**:现在的窗口约 5 s(1 s × 5),**不够覆盖最坏情况**。建议：
  1. **窗口加长到 12 次 × 1 s**(大于默认 profile_timeout 10 s,再留 2 s 余量)。如果会话改过 profile_timeout,也只能按默认值估;
  2. **就绪判定再加一条：`Summary` 里的 `Query State` 不是 `Running`**(ExplainAnalyzer 也是这样区分运行中和最终 profile 的，见 `ExplainAnalyzer.java:243–245`)。
     - 只看算子数还有一个漏洞：运行中的那份 profile 也有算子(438e4291 在运行中就报出 total_operators 6),拿它去发，topOperators 的耗时就是不完整的。
     - 这一条要在 `FeInternals` 里多读一个 info string,`ProfileDigest` 加一个字段。
  - 两条都等你定，这次没有改。

### 10.11.6 sr2d 实施者清单(只在 hpdev 上做，不进开发环境)

1. **sync**:期望 **files 97**(contrib 78、toggle 9、fe 10)。比上次多的 5 个文件是 3 份 profile 样本、样本 README、`ProfileDigestRealSamplesTest.java`。
2. **先红**(5 轮):

   ```bash
   for x in "RuntimeCollectorTest:K43" "RuntimeCollectorTest:K58" "RuntimeCollectorTest:K59" "OdExecServiceTest:K60" \
            "ProfileDigestRealSamplesTest,ProfileDigestTest:K61"; do
       ./cycle/cycle.sh plugin-revert "${x%%:*}" "${x##*:}" || break
   done
   # 期望:5 轮都是 RED 和 PLUGIN-REVERT OK
   ```

3. **plugin-ut**:类列表是 10.4 第 4 步的那些，再加上 `ProfileDigestRealSamplesTest`。期望 **Tests run 138**,即 10.11.4 的 134 加上新类的 4 例。连跑 `OdExecServiceTest,RuntimeCollectorTest,EventSenderTest` 两遍，期望都是 42/0。
4. `plugin-build sr2d`:期望同 10.4 第 6 步，打印 zip 的 sha256。
5. 写"待审查 sr2d"。不装插件，不进开发环境。

**需要确认**
- **Q-V1-1**:totalOperators 和 topOperators 按 plan node 合并(真实样本里分别是 6 个和 5 个),这是 C2 的口径。确认维持。
- **Q-V1-2**:重试窗口要不要加长到 12 次，就绪判定要不要加上 Query State(见上)。

### 10.11.7 Q-V1-1、Q-V1-2 的答复与改动(构建名仍是 sr2d;这一节替换 10.11.6 的清单)

**答复**:Q-V1-1 维持 C2 口径(按 planNodeId 合并,totalOperators 不改)。Q-V1-2 两条都采纳。

**FE 里 `Query State` 的取值**(只读核对源码):
- 查询：`StmtExecutor.java:431` `summaryProfile.addInfoString(ProfileManager.QUERY_STATE, context.getState().toProfileString())`;`QueryState.toProfileString()`(215–223):ERR → `Error`,已结束 → `Finished`,其余 → `Running`。4.1.7 与当前 fe/ 一致。运行中由 `QueryRuntimeProfile.saveRunningProfile`(340–357)按上报间隔推送的那份是 `Running`;最终那份由 `tryProcessProfileAsync`(1127/1579)异步写入，最长等 `profile_timeout`(默认 10 s,SessionVariable 1661–1662)。
- 导入类 profile:`LoadLoadingTask` 写 `Finished`/`Running`,`StreamLoadTask` 写 `Aborted`/`Finished`,`MergeCommitTask` 写 `taskState.name()`,`ExportExportingTask` 写作业状态。
- 判定：**只有 `Running` 算未就绪**,其他任何值(`Finished`、`Error`、`Aborted`、任务状态)都算最终。值做 trim 后比较，区分大小写(FE 只写这几种固定拼写)。
- **缺这个字段时**:退回只看算子数(有算子就算就绪)。理由:(1) 4.1.7 对查询总会写这一行，缺字段只会出现在不写它的旧版 FE 或其他种类的 profile;(2) 把"缺字段"当未就绪，这类 profile 会永远等满 12 次，再按 available=false 发，等于把以前能用的结果丢掉;(3) 运行中的 profile 缺字段的情况在现有 FE 里不会出现，因此这条退路不会把 Running 的 profile 放出去。

**改动**(只在 contrib/od-runtime-collector;proto、fe/、be/、gensrc/ 0 改动):
- `ProfileDigest`:新增 `queryState`(walk 从 `Summary` 节点读 `Query State`);新增 `ready(d)`:非 null、算子数 > 0、`queryState` 为 null 或不是 `Running`;`usable(d)` 改为 `ready(d) ? d : null`。`Node` 新增 `default String info(String key)`。
- `FeInternals.node`:`info(key)` → `RuntimeProfile.getInfoString(key)`(RuntimeProfile:635)。
- `RuntimeCollector`:`PROFILE_RETRIES` 由 5 改为 **12**(常量,1 s 一次;12 s 覆盖 profile_timeout 默认 10 s,留 2 s 余量);重试条件改用 `ProfileDigest.ready(found)`;重试用完仍不就绪 → `profileAvailable=false` 发，计 `od_events_profile_empty`,WARN 文本由 `notFinal()` 生成，写明重试次数、间隔、最后一次看到的算子数和 Query State,例如 `profile not final after 12 retries 1000 ms apart (operators 6, Query State Running), QUERY_TERMINAL with profileAvailable false`。
- `OdExecService.GetProfile`:仍是 `ProfileDigest.usable(...)`,因此 Running 的 profile 回 `profile_available=false`;GetProfile 本身不等待，不变。
- **engine 端重试不变**:GetProfile 只在 Terminal 之后调用，这时 FE 可能还只有 Running 那份;engine 1 s 一次、最多 5 次的约定不用改。**最坏情况下 engine 的 5 秒可能不够(最终 profile 最长约 10 s 后才写入),由 Kyuubi 侧决定是否加长。**插件这边不改。

**样本**:Running 的那份**不是抓到的原文**。测试里由真实样本 t0 改一个字段得到：第 8 行 `     - Query State: Finished` 换成 `Running`,其余原样(`ProfileDigestRealSamplesTest.running()`,断言这一行恰好出现一次且在第 8 行)。样本 README 已如实写明;三份原文和 sha256 不变。

**新测试与 toggle(K62–K64,先红)**;K58 的撤改点随判定移到 `ProfileDigest.ready` 的算子数检查:

| K | 撤改 | 变红的测试 |
|---|---|---|
| K62 | `ready` 里 Running 也算最终 | ProfileDigestRealSamplesTest.testARunningProfileIsNotReady;ProfileDigestTest.testWithoutAQueryStateTheOperatorsDecide;RuntimeCollectorTest.testARunningProfileIsWaitedForTheFinishedOne(Running 两次后变 Finished,按 Finished 那份发,lookups=3)、.testAProfileThatStaysRunningIsNotAvailable;OdExecServiceTest.testGetProfileOfARunningProfileIsNotAvailable |
| K63 | 重试回到 5 次 | RuntimeCollectorTest.testAProfileThatStaysRunningIsNotAvailable(lookups 字面值 13,available=false,profileEmpty=1)、.testTheWarnNamesTheRetriesAndTheState |
| K64 | 缺 Query State 永不就绪 | ProfileDigestTest.testWithoutAQueryStateTheOperatorsDecide |
| K58(移位) | `ready` 不查算子数 | RuntimeCollectorTest.testAnEmptyProfileIsLookedUpAgain 等;ProfileDigestRealSamplesTest.testAProfileWithoutContent;ProfileDigestTest.testWithoutAQueryStateTheOperatorsDecide |

另：`testWithoutAProfileOnlyTheMetricsGoAfterFiveRetries` 改名为 `...AfterTheRetries`(断言仍是 `1 + PROFILE_RETRIES`)。toggle 自检已做:全 off 两遍、全 on 两遍，插件目录 sha1 前后一致,REVERTED 残留 0;K58、K62、K63、K64 单项 off/on 也各做一遍。

**sr2d 实施者清单(hpdev;替换 10.11.6)**

1. **sync**:期望 **files 97**(contrib 78、toggle 9、fe 10)。这次没有新增文件，只改了已有文件。
2. **先红**(8 轮):

   ```bash
   for x in "RuntimeCollectorTest:K43" \
            "RuntimeCollectorTest,ProfileDigestRealSamplesTest,ProfileDigestTest:K58" \
            "RuntimeCollectorTest:K59" "OdExecServiceTest:K60" \
            "ProfileDigestRealSamplesTest,ProfileDigestTest:K61" \
            "ProfileDigestRealSamplesTest,ProfileDigestTest,RuntimeCollectorTest,OdExecServiceTest:K62" \
            "RuntimeCollectorTest:K63" "ProfileDigestTest:K64"; do
       ./cycle/cycle.sh plugin-revert "${x%%:*}" "${x##*:}" || break
   done
   # 期望:8 轮都是 RED 和 PLUGIN-REVERT OK
   ```

3. **plugin-ut**:类列表同 10.11.6(10.4 第 4 步的类加 `ProfileDigestRealSamplesTest`)。期望 **Tests run 144**(138 + 6:ProfileDigestRealSamplesTest +1、ProfileDigestTest +1、RuntimeCollectorTest +3、OdExecServiceTest +1),Failures 0。连跑 `OdExecServiceTest,RuntimeCollectorTest,EventSenderTest` 两遍，期望都是 **46/0**(25 + 19 + 2)。
4. `plugin-build sr2d`:期望同 10.4 第 6 步，打印 zip 的 sha256。
5. 写"待审查 sr2d"。不装插件，不进开发环境。

**需要确认**
- 缺 `Query State` 时退回只看算子数(理由见上)。
- `Running` 以外的值一律算最终(含导入类的 `Aborted` 和任务状态名);只认精确拼写 `Running`。
- 现场若出现 `od_events_profile_empty` 的 WARN 且 `Query State Running`,说明 12 s 仍不够(profile_timeout 被调大或 BE 上报慢),届时再定是否把次数和 profile_timeout 挂钩;这次按常量 12。

### 10.11.8 sr2d 单测 2 例失败的修复(测试自身问题;构建名仍是 sr2d,这一节替换 10.11.7 的清单)

**现象**:hpdev 上 sr2d 的 plugin-ut 跑出 142/144,失败的是 `RuntimeCollectorTest.testAProfileThatStaysRunningIsNotAvailable` 和 `.testARunningProfileIsWaitedForTheFinishedOne`,报错为 `no audit capture 01a201c2-74c3-7c00-bf91-7c5b7bd5e867 in audit-k0b.jsonl`。

**原因(审计的疏漏)**:`withARunningProfile` 把 srQueryId 写成了 profile 样本那条查询的 id(01a201c2),再拿这个 id 去 `k0-audit/audit-k0b.jsonl` 找审计行。可审计样本是 K0b 时期抓的，里面没有这个 id(`audit-k0a.jsonl` 里也没有),也就是引用了一行从来没有采集过的审计样本。本机没有跑测试，所以没有发现。

**改法(只改测试,main 代码 0 改动)**:
- `withARunningProfile` 改用 `audit-k0b.jsonl` **第 9 行**,这是一条真实的成功 od 语句：srQueryId `01a1fecd-dc9e-7421-a09e-980a717927c2`,customQueryId `cb497c72-…`,state `EOF`。`withAnEmptyProfile` 和其他测试用的也是这一行，而且 `od(c, "cb497c72-…", sr)` 登记的 od 语句正对应它的 customQueryId。没选你举例的 565f2e17(第 8 行 `select current_user()`):第 9 行同样是成功的 od 语句，又和已有的 od 登记一致。如果坚持要 565f2e17,只需换 id 和 od 登记两处，其余不受影响。
- profile 仍用真实样本 t0,Running 那份仍是 t0 改第 8 行一个字段得到的。测试注释如实写明:审计行和 profile 是两份独立的真实样本拼起来的，不是同一条查询。fake FE 按审计行的 srQueryId 交出 profile;测试不依赖两者 queryId 相同，也不依赖耗时、行数等数值一致。
- 断言核对：两个测试只断言 lookups 次数、profileAvailable、totalOperators(6,来自 profile 样本)、top 的算子名(来自 profile 样本)、profileEmpty 计数和 pending,都不依赖审计行和 profile 同源。`testTheWarnNamesTheRetriesAndTheState` 只用 profile 样本。`OdExecServiceTest.testGetProfileOfARunningProfileIsNotAvailable` 不读审计样本(语句走 fake FE)。`ProfileDigestRealSamplesTest.finalDigest/runningDigest` 只读 profile 样本，不涉及审计 id。

**全部样本引用的核对**(用脚本逐条解析测试源码里的样本引用，到样本文件中查找;字面量和常量、变量都解析到实际值):

| 测试文件:行 | 样本文件 | 引用 | 结果 |
|---|---|---|---|
| RuntimeEventsTest:44 | audit-k0b.jsonl | OD_SR_ID 01a1fecd-dc2a-… | 第 8 行 |
| RuntimeEventsTest:161 | audit-k0b.jsonl | DIRECT_SR_ID 01a1fece-2132-… | 第 10 行 |
| OutcomesTest:35 / 37 | audit-k0b.jsonl | 01a1fecd-dc2a-… / 01a1fecd-dba7-… | 第 8 / 7 行 |
| OutcomesTest:45 | audit-k0a.jsonl | 01a1fe6d-d30e-… | 第 23 行 |
| RuntimeCollectorTest:149 | audit-k0b.jsonl | setupStatements 01a1fecd-da1a-… / 01a1fecd-dba7-… | 第 6 / 7 行 |
| RuntimeCollectorTest:153 | audit-k0b.jsonl | 01a1fecd-dc2a-… | 第 8 行 |
| RuntimeCollectorTest:156, 261, 349 | audit-k0b.jsonl | 01a1fece-2132-… | 第 10 行 |
| RuntimeCollectorTest:157 | audit-k0b.jsonl | 01a1fece-2151-… | 第 11 行 |
| RuntimeCollectorTest:179 | audit-k0b.jsonl | 01a1fece-4e51-… | 第 18 行 |
| RuntimeCollectorTest:183, 202 | audit-k0b.jsonl | 01a1fecf-03c5-… | 第 46 行 |
| RuntimeCollectorTest:217, 304, 319, 334, 406, 439, **493** | audit-k0b.jsonl | 01a1fecd-dc9e-… | 第 9 行(493 是这次改的) |
| RuntimeCollectorTest:229 | audit-k0b.jsonl | 01a1fece-3ceb-… | 第 17 行 |
| RuntimeEventsTest:65 / 106 / 132 | etlmeta-m3-samples.jsonl(30 行) | 第 25 / 18 / 30 行 | 存在，是合法 JSON |
| RuntimeEventsTest:110 | contract-d108-samples.jsonl(10 行) | 第 5 行 | 存在，是合法 JSON |
| RuntimeEventsTest:159 | runtime-schema-samples.jsonl(9 行) | 第 5 行 | 存在，是合法 JSON |
| ProfileDigestRealSamplesTest:27–29 | profile-samples/ 下三份 | t0、V1、short | 存在;t0 第 8 行即 `Query State: Finished`,且只出现一次 |
| MysqlPacketsK0aSamplesTest:122–255 | k0a/*.packets | select、null、types-table、types-cast、error-unknown-table、error-syntax、error-null-arith、dml-insert | 都存在 |

测试里写死的 sha256 也逐个对过:profile 三份、platform 三份都和文件一致;k0-audit 两份与其 README 一致。

**K 编号与撤改点**:都没变(main 代码这次 0 改动)。但 K59、K62、K63 的变红清单里有这两个测试，之前在 hpdev 上它们是因为找不到审计行才红，红的原因不对，所以这三项要重跑。其余 K 不用重跑。

**sr2d 实施者清单(hpdev;替换 10.11.7)**

1. **sync**:期望 **files 97**(contrib 78、toggle 9、fe 10)。只改了 `RuntimeCollectorTest.java`,没有新文件。
2. **只重跑 3 轮先红**(K59、K62、K63):

   ```bash
   for x in "RuntimeCollectorTest:K59" \
            "ProfileDigestRealSamplesTest,ProfileDigestTest,RuntimeCollectorTest,OdExecServiceTest:K62" \
            "RuntimeCollectorTest:K63"; do
       ./cycle/cycle.sh plugin-revert "${x%%:*}" "${x##*:}" || break
   done
   # 期望:3 轮都是 RED 和 PLUGIN-REVERT OK;RED 里不能出现 "no audit capture"
   ```

3. **plugin-ut**:类列表同 10.11.6。期望 **Tests run 144**,Failures 0。`OdExecServiceTest,RuntimeCollectorTest,EventSenderTest` 连跑两遍，期望都是 **46/0**。
4. `plugin-build sr2d`,打印 zip 的 sha256。
5. 写"待审查 sr2d"。不装插件，不进开发环境。

## 10.12 V1 TC-282:长查询进度虚高到 100%(取证 + 方案 B,构建名 sr2e)

### 10.12.1 现象与代码事实(只读核对 fe/ 与插件源码)

- 现象：`SELECT count(*) FROM TABLE(generate_series(1,20000000000))` 约 59 s,从 15 s 起 Progress 一直是 5/5 = 100%。SR2 现场另外两条长查询(t0 那类:`count(*), sum(generate_series % 7)`,6 个 plan node)从 0/6 直接到终态 6/6。
- 插件取数：`FeInternals.sample`(478–531)在 518 行调用 `ExplainAnalyzer.analyze(element.plan, profile)`。这个两参重载(ExplainAnalyzer 114–118)返回的是 **`getQueryProgress()`**(212–238)的 JSON:`{"query_id":…, "state":<Summary 的 Query State>, "progress_info":{"total_operator_num", "finished_operator_num", "progress_percent"}}`,和 FE 的 `GET /api/query/progress` 是同一个函数(QueryProgressUtils 62–71)。插件只用正则取了两个数(`ProfileDigest.operatorCounts`,218–241),**没有读 `state`**。
- FE 怎么判定"算子完成":
  - `QueryRuntimeProfile.setOperatorStatus`(701–720):只有算子的 CommonMetrics 里**有** `CloseTime`(或 `__MIN_OF_CloseTime`)计数器、并且值为 0 时，才加 info `IsRunning`。
  - `ExplainAnalyzer.NodeInfo.initState`(1483–1499):没有 operator profile → INIT;有 operator profile 时，fragment 若不是 integrated(fragment 带 `NotIdentical`,1594 行)→ RUNNING;否则只要有一个算子带 `IsRunning` → RUNNING,**都没有就是 FINISHED**。
  - 结论：运行中的算子如果还没有上报 `CloseTime` 计数器，就不会带 `IsRunning`,于是被算成 FINISHED。这和诊断者的推断一致：计数器缺失，而不是值为 0。BE 为什么不报这个计数器(1 ms 显示阈值的说法)fe/ 里看不到，需要取证。
  - 0/6 的另一种可能:fragment 带 `NotIdentical`(多实例合并不同构,RuntimeProfile 900 行)→ 整个 fragment 都算 RUNNING → 0。两种情况要靠取证区分。
- **运行中 profile 有 `Query State`,值是 `Running`**:运行中 profile 由 `saveRunningProfile`(QueryRuntimeProfile 340–357)推送，顶层由 `topProfileSupplier.get()` 生成，对查询来说就是 `StmtExecutor::buildTopLevelProfile`(2019、3500 行设置),431 行写 `QueryState.toProfileString()`。语句执行期间 `isFinished=false`(QueryState 105 行 reset;只有 setEof/setOk/setError 才置 true),所以值是 `Running`。FE 自己也依赖这一点:`parseProfile`(243–244)读到 `Running` 就按运行中 profile 处理。这一点在取证里还要用真实 JSON 的 `state` 字段直接确认(见 10.12.2 判定 c)。
- **采样路径里的 percent**:一次 `fe.sample()` 产出一个 `RuntimeSample`(percent = `percentOf(finished,total)`),同一个对象同时走两条路:
  - gRPC Progress:`OdExecService` 684–690 行，经 `s.progress()`;
  - Kafka PROGRESS_SNAPSHOT:`collector.sampled` → `RuntimeEvents.snapshot` 151–152 行。

  终态的 100 不来自采样:gRPC `final_progress` 在 OdExecService 579–585 行固定写 100,Kafka 的 SUCCEEDED QUERY_TERMINAL 在 RuntimeEvents 201–205 行固定写 100。所以只要在 `sample()` 里夹住，两条路一起修好，终态仍是 100。

### 10.12.2 一、取证(开发环境：只读加写少量事件，走主会话时段)

**性质(申请时段请如实写)**:只读查询加 HTTP 读取。**会向共用 topic `etlmeta_runtime_events` 写少量事件**:插件给 root 的两条长查询各发一条 QUERY_TERMINAL。HTTP 读取不经过审计，不产生事件。这在 D1216 A 已接受。不改配置，不重启，不装卸插件。只设 root 自己会话的 `enable_profile=true`(会话变量，会话结束即失效)。od-kafka 在运行(常驻)。预计 15 分钟以内。

**两条查询**(各 20–40 s):
- A(count(*) 那类，复现 5/5):`SELECT count(*) FROM TABLE(generate_series(1, 10000000000))`。按 59 s / 2e10 估算约 30 s。
- B(SR2 现场 0/6 那类，和 t0 同形):`SELECT count(*), sum(generate_series % 7) FROM TABLE(generate_series(1, 4000000000))`。t0 是 2e9 行 16.7 s,这里约 33 s。
- 实际超过 40 s 就照常让它跑完，不取消，在结论里记下用时。

**口令**:照 N63 的现场做法。mysql 用 `MYSQL_PWD` 环境变量(只在当前 shell);curl 用 `printf 'user = "root:%s"\n' "$P" | curl -K - …`,从 stdin 读，不进命令行、不进文件、不打印。

**实施者清单**(需求负责人从主会话拿到时段后执行;`<FE>` 是 N63 用过的 FE 容器名;样本目录 `S=$D/b12/profile-samples/running-$(date +%Y%m%d)`):

| 步 | 命令 / 动作 | 耗时 | 撤销 |
|---|---|---|---|
| 0 | `docker ps`:FE、CN、od-kyuubi、od-kafka 都是 Up;`SHOW PLUGINS` 里 od_runtime_collector 是 INSTALLED;没有 V1、run-all、playwright 在跑 | 1 min | — |
| 1 | 记 topic 起点 offset:`docker exec od-kafka kafka-get-offsets.sh --bootstrap-server localhost:9092 --topic etlmeta_runtime_events`(脚本不存在就用 `kafka-run-class.sh kafka.tools.GetOffsetShell --broker-list localhost:9092 --topic etlmeta_runtime_events --time -1`);两个都没有就 STOP。存 `$S/offsets-before.txt` | 1 min | — |
| 2 | `mkdir -p $S`;后台起 A:`docker exec -e MYSQL_PWD="$P" <FE> mysql -h127.0.0.1 -P9030 -uroot -e "set enable_profile=true; <查询 A>" > $S/A-result.txt 2>&1 &`,记下开始时间 | — | 查询结束即无残留 |
| 3 | 2–3 s 后取 query id:HTTP `GET http://127.0.0.1:8030/api/show_proc?path=/current_queries`,找到语句是查询 A 的那行的 QueryId,存 `$S/A-current_queries.json`。没找到就再取一次，最多 3 次，仍没有就 STOP | 10 s | — |
| 4 | 从开始后约 10 s 起，每 3 s 取一次，直到查询结束(大约 7–10 轮):`/api/query/progress?query_id=<id>` 存 `$S/A-tNN-progress.json`;`/query_profile?query_id=<id>` 存 `$S/A-tNN-profile.html`(NN 是距开始的秒数)。两个请求挨着发。运行中 profile 约每 10 s(`runtime_profile_report_interval` 默认值)才更新一次，相邻几份相同是正常的 | 30–40 s | — |
| 5 | A 结束后立刻各取一份，5 s 后再取一份:`A-final-progress.json`、`A-final-profile.html`、`A-final5-*` | 10 s | — |
| 6 | B 重复第 2–5 步(文件前缀 `B-`) | 1 min | — |
| 7 | 记 topic 终点 offset,存 `$S/offsets-after.txt`;算差值。期望约 2 条(A、B 的 QUERY_TERMINAL),多出来的照实记录 | 1 min | — |
| 8 | 每份 html 去掉 `<pre id='profile'>` 外壳，另存同名 `.txt`(html 原件也保留);写 `$S/README.txt`:每个文件的 sha256、字节数、取得时刻、距开始秒数 | 5 min | — |

**区分 "CloseTime 不上报" 和 "NotIdentical"**(对每份运行中 profile 的 `.txt`,按 fragment → pipeline → 算子 列一张表):
- a) fragment 那一层(`Fragment N:` 下面紧接的 info 行)有 `- NotIdentical:` → 该 fragment 所有算子都按 RUNNING 计，这是 0/x 的来源。
- b) fragment 没有 NotIdentical 时，看每个算子的 `CommonMetrics:`:
  - 有 `- IsRunning:` → RUNNING;
  - 没有 IsRunning、也没有 `CloseTime`/`__MIN_OF_CloseTime` 计数器 → FE 会算成 FINISHED。如果此时查询仍在跑，就是"**CloseTime 不上报**";
  - 没有 IsRunning、但有 `CloseTime` 且大于 0 → 该算子确实已关闭。
  - 如果文本里根本看不到 IsRunning 行(prettyPrint 不印空值的 info),就只按 CloseTime 判断，并把这一点记下。
- c) 把同一时刻的 progress JSON(`state`、`finished_operator_num`、`total_operator_num`)和上面的表对一下：按表推算的完成数应等于 `finished_operator_num`。同时记录 `state` 在运行中是不是 `Running`、终态后是不是 `Finished`。这是 10.12.3 判定的依据，**必须在原文里看到**。

**STOP**:
- 任何容器不是 Up;
- 插件不是 INSTALLED;
- 需要改配置、重启、装卸插件或建对象;
- 口令出现在输出、命令行或文件里;
- topic offset 读不到;
- 查询报错;
- 找不到 query id;
- 单条查询超过 90 s(这时只记录，不取消，并停下报告)。

**交回**:结论写"运行中 profile 已取",贴出以下内容。样本先放在 `$D/b12/profile-samples/running-…/`,审计挑选后再复制进插件测试资源，原样不改，校验 sha256。
- 两条查询的 id 和用时;
- 每轮的 state、finished/total;
- a/b/c 三项判定的表;
- 前后两次 offset 及差值;
- 每份原文的头几行和算子行;
- 样本路径。

### 10.12.3 二、修复(方案 B,构建名 sr2e;等样本到了再写测试和代码)

**规则**:运行中的采样不给 100%,100% 只由终态事件给出(终态的现有逻辑不变)。

- 纯函数，放在 `RuntimeSample` 上，可单测:

  ```java
  /** Q-TC282: a running sample never reaches 100%; only the terminal does. */
  static long clampRunning(long finished, long total, String queryState) {
      if (total <= 0 || "Finished".equals(queryState)) {
          return finished;
      }
      return Math.min(finished, total - 1);
  }
  ```

- 再加一个同样是纯函数的 `RuntimeSample.progressOf(String analyzerJson)`:从 FE 的 analyzer JSON 里取 finished、total 和 `state`(`"state"\s*:\s*"([^"]*)"`,没有这个字段就是 null),返回夹过的 finished 和 total。`FeInternals.sample` 的 518–522 行改为调用它，再用 `percentOf(夹后的 finished, total)` 算 percent。FE 类不进单测，所以逻辑都放进这两个纯函数，`FeInternals` 只剩一行委托。
- 各种 `state` 的处理:
  - `Running` → 夹;
  - `Finished` → 不夹(Finished 的 profile 仍是 100%);
  - total = 0 → 不夹,percent 仍为 null;
  - total = 1 → 夹到 0,即 0%。
  - **缺少 `state`** → 也夹。理由:`sample()` 只在 `QeProcessorImpl` 里还登记着这条查询时才返回样本(487–490 行，查不到就返回 null),"还登记着"本身就是"该语句仍在运行"的信号，不需要再查 current_queries 或 od 语句是否已 terminal。
  - `Error` → 也夹:报错的语句不该显示 100%,它的终态是 FAILED,本来就不给 100。

**先红的测试**(K65 起，写进 toggle-fixes-k.py;等取证样本到了才写，不用手写的替身文本):

| 场景 | 输入 | 期望 | K |
|---|---|---|---|
| Running,finished = total(复现 TC-282) | A 的真实运行中 progress JSON(例如 5/5,state Running) | finished = total−1,percent < 100 | K65 |
| Running,finished < total | B 的真实运行中 JSON(例如 0/6) | 不变,percent = 0 | 回归 |
| Finished 仍是 100 | A 结束后的真实 JSON(state Finished,5/5) | 5/5,percent 100 | K66 |
| total = 1 | 纯函数 `clampRunning(1, 1, "Running")` | 0 | K65 |
| total = 0 | `clampRunning(0, 0, "Running")`,`progressOf` 的 percent | 0;percent null | 回归 |
| 缺少 state | 纯函数 `clampRunning(5, 5, null)` | 4 | K67 |
| 两条真实样本端到端 | A、B 每轮的 JSON 依次喂给 `progressOf` | 运行中每一轮的 percent 都小于 100;终态那份是 100 | K65 |
| 两条采样路径 | 一个运行中样本经 `RuntimeEvents.snapshot` 和 `progress()` 发出 | 两边的 percent 一样，都小于 100;SUCCEEDED 终态是 100 | K65 |

- 纯函数的数字场景(total = 1、缺少 state)不是外部文本，可以直接写数字;凡是解析 FE 输出的测试，都只用取证拿到的 JSON 原文。
- toggle:
  - K65:`clampRunning` 直接 `return finished`;
  - K66:`Finished` 也夹;
  - K67:缺少 state 时不夹。
- 运行中 profile 原文(`.txt`)作为测试资源附在旁边，只用来在测试注释里核对 a/b 判定，不作为断言输入。

**sr2e 实施者清单**(到时候写进 10.12.5 并给出准确期望数，这里先列框架):sync → 先红 K65、K66、K67 三轮 → plugin-ut(144 加新增例数) → 三连跑 → `plugin-build sr2e` → 写"待审查 sr2e"。

### 10.12.4 spec 的订正句子和已知限制(给 spec 负责人的草稿;审计不改别人的文件;按 running-20261123 的 FINDINGS 更新)

onedata-platform `.scratch/engine-run-metrics/` 下 `spec.md:239`、`spec-sr.md:249`、`spec-v1.md:145` 的 `progress.*` 一行(C2/C3 字段来源表)现在写的是"适配类直接遍历 `RuntimeProfile` 数已完成算子与总算子……"。建议改为:

> `progress.*` | 适配类委托 FE 的 `ExplainAnalyzer.analyze(plan, profile)`(即 `getQueryProgress`,与 `GET /api/query/progress` 同一函数)取 `finished_operator_num` / `total_operator_num`(按 plan node 计);profile 的 Query State 不是 `Finished` 时(运行中是 `Running`,FE 的 JSON 自带 `state`),完成数夹到 `total−1`,100% 只由终态事件给出;依赖 profile 开着(`enable_profile`,或运行超过 `big_query_profile_threshold`)且 `pipeline_profile_level=1`。

**已知限制**(建议写进 spec 同一节和 V1 场景说明;事实来自 2026-11-22 开发环境取证:A=`count(*)` 1e10 行 30 s,B=`count(*), sum(…)` 4e9 行 73 s):
1. **CloseTime 不上报**:运行中的算子在 profile 里既没有 `IsRunning` 也没有 `CloseTime`/`__MIN_OF_CloseTime`,FE 把它们算成已完成，所以 FE 自己在 `state=Running` 时就报 N/N = 100%(A 从 t23 起，提前约 7 s;B 从 t23 起一直到 t69,提前约 50 s)。插件把它夹在 `(N−1)/N`(A 80%,B 约 83.3%),直到终态才给 100%。这期间进度不反映真实完成度。
2. **开头的 0/N 空窗**:查询开始后约 20 s 内(取证 t10–t17),运行中 profile 里只有 `Fragment 0` 和 Backend 信息，还没有 Pipeline/算子节点，进度是 0/N。运行中 profile 约每 10 s(`runtime_profile_report_interval`)才更新一次，所以前约 20 s 的 0 不代表没在跑。
3. **count(*) 类尾段不动**:进度按 plan node 计，不按数据量计。像 `count(*)` 这类计划会是"0/N(空窗) → 跳到上限 (N−1)/N → 一直不动 → 终态 100"。长时间停在同一个百分比不代表卡住。

**需要确认**
- 缺少 `state` 和 `Error` 也夹(理由见 10.12.3)。
- 先按 FE 现有的判定(包括 CloseTime 不上报这个缺陷)夹到 total−1,不在插件里自己重做算子完成的判定。插件里重写判定的方案请另行决定，这次不做。
- 取证的两条查询规模(1e10、4e9 行)是按已知用时估的;实际用时偏离 20–40 s 时只记录，不重跑。

### 10.12.5 sr2e:代码、测试与实施者清单(hpdev;不进开发环境，不安装)

**样本**:从 `b12/profile-samples/running-20261123/` 原样复制 9 个文件到 `contrib/od-runtime-collector/src/test/resources/profile-samples/running/`:
- 8 份 progress JSON:A-t20、A-t23、A-t27、A-final、B-t20、B-t23、B-t69、B-final;
- 1 份运行中 profile:A-t20-profile.txt。

sha256 与取证 README 逐个对过，一致;`profile-samples/README.txt` 已追加清单，并写明来源。用脚本核对了全部样本引用(含新测试的 9 个文件名、复用的 audit-k0b 第 8 行),没有缺失。

**代码**(只改 contrib/od-runtime-collector;proto、fe/、be/、gensrc/ 0 改动):
- `RuntimeSample` 新增四项，均为纯函数或常量:
  - `clampRunning(finished, total, queryState)`:total≤0 不夹;state 为 null 时夹(样本只在 QeProcessorImpl 还登记着这条查询时才产生);`Finished` 不夹;其余(`Running`、`Error`)夹到 `total−1`;
  - `stateOf(json)`:读 analyzer JSON 里的 `state`;
  - `progressOf(json)`:取 finished 和 total,finished 经 `clampRunning` 夹过;
  - 常量 `FINISHED`。
- `FeInternals.sample` 只把 `ProfileDigest.operatorCounts(...)` 换成 `RuntimeSample.progressOf(...)`。percent 仍由 `percentOf` 算，gRPC Progress 和 Kafka PROGRESS_SNAPSHOT 用的是同一个样本;两条路的终态 100 不变。

**测试**:
- 新类 `RuntimeProgressSamplesTest`,7 例:
  - 样本 sha256;
  - Running 且 N/N 的被夹到 N−1(K65);
  - Running 且小于 N 的不变;
  - Finished 仍是 100(K66);
  - 夹取的边界:total=1 夹到 0、total=0 时 percent 为空、缺 state 也夹(K67)、Error 也夹;
  - 两条查询按时间顺序：A 是 0/80/80/100,B 是 0/83.3/83.3/100;
  - 两条采样路径的 percent 一致且小于 100,SUCCEEDED 终态是 100。这一例里 od 语句和审计行(audit-k0b 第 8 行)与 progress JSON 是两份独立的真实样本，注释里已写明，测试不依赖它们相同。
- `ProfileDigestRealSamplesTest` 加 1 例 `testARealRunningProfile`:A-t20 原文经 `ProfileDigest` 解析得到 `queryState=Running`、5 个 plan node,判为未就绪。
- toggle K65、K66、K67 已写进 `toggle-fixes-k.py`。自检：全 off、全 on 各两遍，插件目录 sha1 前后一致,REVERTED 残留 0;三项单独 off/on 也都做了。

**实施者清单(构建名 sr2e)**
1. **sync**:期望 **files 107**(contrib 88、toggle 9、fe 10)。比 sr2d 多 10 个文件:9 个样本和 `RuntimeProgressSamplesTest.java`。
2. **先红 3 轮**:

   ```bash
   for x in "RuntimeProgressSamplesTest:K65" "RuntimeProgressSamplesTest:K66" "RuntimeProgressSamplesTest:K67"; do
       ./cycle/cycle.sh plugin-revert "${x%%:*}" "${x##*:}" || break
   done
   # 期望:3 轮都是 RED 和 PLUGIN-REVERT OK
   #   K65 红:testARunningFullCountStaysBelowTheTotal、testTheEdgesOfTheClamp、testTheTwoQueriesInTheirOrder、
   #          testBothPathsGiveTheSamePercentAndTheTerminal100
   #   K66 红:testAFinishedProfileIsStill100、testTheEdgesOfTheClamp、testTheTwoQueriesInTheirOrder
   #   K67 红:testTheEdgesOfTheClamp
   #   RED 的原因必须是断言不符;出现 "test resource"、"no audit capture" 或编译错误就 STOP
   ```

   K43–K64 不用重跑：这次没有改它们的撤改点和对应的测试。
3. **plugin-ut**:类列表是 10.11.6 的那些，加上 `RuntimeProgressSamplesTest`。期望 **Tests run 152,Failures 0,Errors 0**(144 + 新类 7 + `ProfileDigestRealSamplesTest` 1)。`OdExecServiceTest,RuntimeCollectorTest,EventSenderTest` 连跑两遍，期望都是 **46/0**。
4. `plugin-build sr2e`:期望同 10.4 第 6 步，打印 zip 的 sha256。
5. 写"待审查 sr2e"。不装插件，不进开发环境。
