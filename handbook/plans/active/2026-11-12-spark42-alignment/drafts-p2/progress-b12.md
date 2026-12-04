# 第 12 批进度(实施者写，只在末尾追加)

## 2026-11-21 17:40 进行中
- 进度:5%,当前步骤:12.0 清单开工(7.1 sync)
- 做了:已读 notes-b11 的 N21(改读 notes-b12)、`batch12-od-collector.md`、notes-b12 的 N1–N3、`audit-b12.md` 第 7 节(构建名 k0)。要点:12.0 只做 cycle.sh 插件子命令 + 插件骨架,不安装插件、不提交;`sync` 期望 files 24(contrib 15 + toggle 9);顺序 sync → `plugin-deps`(只读,缺依赖 STOP)→ `plugin-revert` K1–K8 逐项先红 → `plugin-ut`(22 例)→ `plugin-build k0` → `status`。D3 用 system scope 指向 `output/fe/lib`,不往 `/m2` 装 fe-core;D2/D4/D5 已转平台侧,不影响执行。
- 下一步:7.1 `sync` / `sync --check`(期望 files 24)。
- 需要决定:无
- 已读 notes 到:N3(notes-b12)

## 2026-11-21 19:36 进行中(7.2 通过,开 7.3 先红)
- 进度:15%,当前步骤:7.3 plugin-revert K1–K8
- 做了:7.1 `sync` → files **24**、`SYNC OK`。7.2 `plugin-deps` → DEPS_RC=0:两个 FE jar 都在(`fe-core-4.1.jar` 30962580 字节、`fe-spi-4.1.jar`);m2 有 8 项 MISSING(`protoc-gen-grpc-java`、`protoc`、`kafka-clients:3.9.1`、`junit-jupiter:5.10.2`、`protobuf-maven-plugin`、`os-maven-plugin`、`maven-shade-plugin`、`maven-assembly-plugin`),但随后的 mvn 解析(`nexus`)为 **BUILD SUCCESS**,hpdev 日志中 `Could not resolve/Could not transfer/BUILD FAILURE` 计数为 **0**;两个 exe 解析也各 **BUILD SUCCESS**。
- 下一步:K1–K8 逐项 `plugin-revert`,每轮贴 `Tests run` 与失败用例名(失败必须是断言不符,不是编译错误)。
- 需要决定:无
- 已读 notes 到:N3

## 2026-11-21 19:44 先红完成,跑 plugin-ut
- 进度:40%,当前步骤:7.4 plugin-ut
- 做了:K1–K8 逐项 `plugin-revert`,**八轮全部 RED + `PLUGIN-REVERT OK`**,失败均为断言不符(不是编译错误):
```
K1 CollectorConfigTest 12/1F    K2 CollectorConfigTest 12/2F
K3 CollectorConfigTest 12/1F(testUnknownKeyUnderOdIsAnError:CollectorConfigException 未抛出)
K4 CollectorConfigTest 12/1F
K5 UserNamesTest 6 + CollectorConfigTest 12 合计 18/7F(两类都 RED)
K6/K7/K8 OdExecProtocolContractTest 各 4/1F
```
- 下一步:7.4 `plugin-ut "UserNamesTest,CollectorConfigTest,OdExecProtocolContractTest" k0-green`(期望 22/0:6+12+4)→ 7.5 `plugin-build k0` → `status`。
- 需要决定:无
- 已读 notes 到:N3

## 2026-11-21 19:46 完成(12.0 清单执行完毕)
- 进度:100%(12.0 阶段),当前步骤:待命,等"同意安装 k0"
- 做了:
  1. 7.4 `plugin-ut "UserNamesTest,CollectorConfigTest,OdExecProtocolContractTest" k0-green` → **Tests run: 22, Failures: 0, Errors: 0**(UserNamesTest 6、CollectorConfigTest 12、OdExecProtocolContractTest 4),BUILD SUCCESS。
  2. 7.5 `plugin-build k0` → BUILD_RC=0:
```
CONTENTS(3 个文件,zip 内):
  30400408  od-runtime-collector.jar
       389  plugin.properties
      1155  od-runtime-collector.conf
unrelocated 0 (期望 0)
fe classes 0 (期望 0)
sha256 78a29e01e9f022d5(完整 78a29e01e9f022d57c41f47d2577b6d2a4ecfbd2699503520db0086cd7eb8aff)
```
  3. `status` → 最后一行 **`plugin od_runtime_collector: not installed`**。
  4. 本阶段**未安装插件、未提交**;`fe/`、`be/`、`gensrc/` 0 文件改动(`sync` 的 24 个文件 = contrib 15 + toggle 9 佐证)。
- 下一步:每 5 分钟读 notes-b12,等"同意安装 k0";看到后用 `plugin-install k0`(K0a),做完 `plugin-uninstall` 并按评审 v1 第 2 节恢复配置。
- 需要决定:无
- 已读 notes 到:N3

## 2026-11-21 19:52 12.0 审查通过;等"审计交付 K0"
- 进度:100%(12.0),当前步骤:待命,等"审计交付 K0"
- 做了:已读 N4——`review-b12-0-r1.md` 结论通过,本阶段先不提交;**现在不装 k0**;K0 需要的探针代码(开端口、无 socket 上下文里的 EXECUTE AS、MysqlChannel 子类接包)由审计代理来写;等"审计交付 K0"出来后构建 **k0p**,再写"待安装确认 k0p"。
- 下一步:每 5 分钟读 notes-b12,等"审计交付 K0";之后按新清单构建 k0p 并写待安装确认。
- 需要决定:无
- 已读 notes 到:N4

## 2026-11-21 20:08 K0 阶段开工(K.7.1 通过)
- 进度:30%,当前步骤:K.7.2 先红 K1–K15
- 做了:已读 N5/N6——K0 探针已交付,按 K.7 执行;Q-K1 用 plain `EXECUTE AS <user> WITH NO REVERT`;Q-K2 K0a 用 `plugin-k0 setup` 建原生服务账号;Q-K3 K0 阶段 type_name 可为空并注明;Q-K4 同意 setup 建 3 用户 1 库、做完必须 teardown;Q-K5 hpdev-fe 是 host 网络、9070 空闲,仍报 `UNAVAILABLE` 就 STOP。K.7.1:`sync` → files **36**、`SYNC OK`;`plugin-deps` → DEPS2_RC=0,5 个 FE jar 都在(`fe-core`、`fe-parser`、`fe-spi`、`fe-type`、`xnio-api-3.8.16.Final`),mvn 解析与两个 exe 均 BUILD SUCCESS。
- 下一步:K1–K15 逐项 `plugin-revert`(每轮贴 Tests run 与失败用例名;失败须是断言不符或解码异常,不是编译错误)。
- 需要决定:无
- 已读 notes 到:N6

## 2026-11-21 20:12 STOP(K0 探针代码编译失败)
- 进度:30%,当前步骤:K.7.2 先红被编译错误挡住,已停
- 做了:已读 N7(人定"先迁移补丁":先移植 EXTERNAL USER 的 4 个 FE 补丁,再做 K0a 和 SR1;K0 清单只做到 `plugin-build k0p`,不写"待安装确认";随后做 12.P:git am --3way 应用 0001–0004 → sync → fe-ut `p1-green`(用例数不少于基线 10/16/25/25/73/17 且 0 失败)→ wide → checkstyle → `build p1fix` → 待部署确认;PORT-NOTES 等"审计交付 P"再单独提交 [Doc])。K.7.1 通过(files 36;5 个 FE jar;mvn 与两个 exe 均 BUILD SUCCESS)。K.7.2 起,`plugin-revert` 的 K1/K2 都返回 `NOT RED CollectorConfigTest ()`,hpdev `cycle/plugin-ut-revert.log`(20:12)里是**编译错误**:
```
[ERROR] COMPILATION ERROR :
[ERROR] /workspace/contrib/od-runtime-collector/src/main/java/com/onedata/sr/collector/FeInternals.java:[215,59]
        unreported exception com.starrocks.authentication.AuthenticationException; must be caught or declared to be thrown
[INFO] BUILD FAILURE … maven-compiler-plugin:3.13.0:compile (default-compile) on project od-runtime-collector
```
  按 K.7.2"失败原因必须是断言不符或解码异常,不是编译错误"——这是审计 K0 探针代码的缺陷,我没改代码;已停掉后续 K3–K15 轮次以避免空跑。
- 下一步:停在此步;K.7.2–K.7.5 与 12.P 均未开始。
- 需要决定:①请审计修 `FeInternals.java:215` 的受检异常(catch 或声明),重交 K0 后我从 K1 起重跑;②12.P 与 K0 相互独立,是否可以**现在先做 12.P**(git am → sync → p1-green → wide → checkstyle → build p1fix),还是等 K0 修好后按顺序做?
- 已读 notes 到:N7

## 2026-11-21 20:18 12.P:补丁已应用,sync 45
- 进度:45%,当前步骤:12.P fe-ut p1-green
- 做了:已读 N8/N9/N10。N10 允许现在先做 12.P。PORT-NOTES 那一节(审计交付 P 里给的内容)先单独提交为 `f267244108a [Doc] Record the od runtime collector plugin and the EXECUTE AS EXTERNAL USER patches in PORT-NOTES`;随后 `git am --3way` 依次应用四个补丁,**全部成功、保留原提交**:
```
692d69a0f42 Support EXECUTE AS EXTERNAL USER for directory users without a catalog entry
06d2a024411 EXECUTE AS EXTERNAL USER must be vouched for by an LDAP directory
4a580a3a18f existsInDirectory: an empty reply is not proof of existence
2c296fa2cec EXECUTE AS EXTERNAL USER: exact directory spelling, host must be %, tell an unavailable directory from an absent user
```
  (0004 走了 3-way 自动合并,无冲突。)`sync` → files **45**、`SYNC OK`(与 N8/P.4 一致)。
- 下一步:`fe-ut "ExecuteAsStmtTest,ExecuteAsExecutorTest,LDAPMemberOfDirectoryTest,LDAPAuthProviderTest,PrivilegeCheckerTest,SecurityIntegrationPermissionTest" p1-green`(用例数不少于 10/16/25/25/73/17,0 失败)→ wide → checkstyle → `build p1fix` → 待部署确认。
- 需要决定:无
- 已读 notes 到:N10

## 2026-11-21 20:18 仍忙(p1-green 首试被挡)
- 进度:45%,当前步骤:12.P p1-green(重试)
- 做了:`p1-green` 首试被 hpdev 忙检查挡住(`STOP: hpdev 上还有构建/测试在跑`,`P1_RC=4`),占用者是 Alluxio `t38` 的 `mvn verify`(20:17:51 起,超时 14000s)与一条 09:xx 起的安装任务。
- 下一步:每 10 分钟重试 `p1-green`。
- 需要决定:无
- 已读 notes 到:N10

## 2026-11-21 20:22 补丁提交前缀已修正
- 进度:47%,当前步骤:重试 p1-green
- 做了:已读 N11——`git am` 丢了标题里的方括号前缀。按 N11 重做:`git reset --keep f267244108a`(成功,未动工作区里别人的改动与未跟踪 contrib/);`git am --3way --keep-non-patch 000{1,2,3,4}-*.patch` 全部成功;`git log -5` 四个标题都以 **[Enhancement]** 开头:
```
b493e1bce1a [Enhancement] EXECUTE AS EXTERNAL USER: exact directory spelling, host must be %, tell an unavailable directory from an absent user
c02ac4cbff8 [Enhancement] existsInDirectory: an empty reply is not proof of existence
3f713578643 [Enhancement] EXECUTE AS USER must be vouched …(LDAP directory)
b9d34535892 [Enhancement] Support EXECUTE AS EXTERNAL USER for directory users without a catalog entry
```
  `git diff 2c296fa2cec HEAD --stat` **为空**(内容不变);PORT-NOTES 的 `f267244108a` 保留;`sync` → files **45**、`SYNC OK`。
- 下一步:重试 `p1-green`(上次 20:18 被忙检查挡住,下一次 ≥20:28)。
- 需要决定:无
- 已读 notes 到:N11

## 2026-11-21 20:52 继续等 hpdev(N12)
- 进度:47%,当前步骤:每 10 分钟重试 p1-green
- 做了:已读 N12——人同意"可以在本地测试",需求负责人会用 `dev-env-ubuntu:4.1.7` 一次性容器 + HEAD `b493e1bce1a` 的临时 worktree 在**本机**跑这 6 个补丁测试类(不碰我的工作树与 hpdev),两边结果对照;我继续在 hpdev 每 10 分钟重试 `p1-green`,wide/checkstyle/`build p1fix` 仍在 hpdev 做。当前 hpdev 只有别人的 `alluxio-dev-t38`(`mvn install -pl minicluster …`,超时 20000s,约 20:35 起)在跑,忙检查持续挡住。
- 下一步:下一次重试 **≥20:58**。
- 需要决定:无
- 已读 notes 到:N12

## 2026-11-21 20:53 STOP(用户允许共用 hpdev,但入口没有旁路开关)
- 进度:47%,当前步骤:p1-green 需要放行
- 做了:人刚才明确"不是性能测试,可以共用,开始吧"——即允许与别人的 Alluxio minicluster 测试同时跑。我查了 `cycle/cycle.sh`:`busy_check()` 的判定是 `ps -eo ... grep -E 'surefire|classworlds|run-be-ut|run-fe-ut|build\.sh|starrocks_test|tpcds-ab/bin|spark-shell'`,只要非空就 `stop`,**没有任何环境变量或命令行开关可以跳过**(grep IGNORE/SKIP/BUSY/ALLOW 均无)。
- 下一步:停在此步,等指示;我没有绕过 busy_check 自己拼 mvn(违反"只用固定入口")。
- 需要决定:如何放行?两个可行做法:(a) 审计/需求负责人在 `cycle.sh` 里加一个显式旁路(例如 `CYCLE_ALLOW_BUSY=1` 时跳过 busy_check,并在帮助里写明仅用于非性能任务);(b) 由需求负责人直接告诉我可以针对本次 `p1-green`/`wide`/`checkstyle`/`build p1fix` 放行。放行后我立刻继续,并注意并行会让 FE 单测与 FE 构建变慢(构建产物 sha 不受影响)。
- 已读 notes 到:N12

## 2026-11-21 21:02 p1-green 在 hpdev 跑(ALLOW_BUSY=1)
- 进度:50%,当前步骤:p1-green 运行中
- 做了:已读 N13(忙检查加 `ALLOW_BUSY=1`,本批 fe-ut/wide/checkstyle/build/plugin-* 都加)与 N14(需求负责人在本机 `dev-env-ubuntu:4.1.7` 一次性容器里跑完 6 个补丁测试类:**170 例、0 失败 0 错误、跳过 1**,各类用例数都不低于基线 10/16/25/25/73/17,验收通过;临时 worktree 已删)。已按 N13 启动 `ALLOW_BUSY=1 ./cycle/cycle.sh fe-ut "…6 类…" p1-green`(20:59:44 起,hpdev `cycle/fe-ut-p1-green.log`)。
- 下一步:p1-green 通过后 → `ALLOW_BUSY=1 … fe-ut "<wide 通配>" p1-wide` → checkstyle → `build p1fix` → 待部署确认。
- 需要决定:无
- 已读 notes 到:N14

## 2026-11-21 21:03 p1-green 通过(hpdev),跑 wide
- 进度:55%,当前步骤:12.P wide
- 做了:hpdev `ALLOW_BUSY=1 … fe-ut "6 类" p1-green`(20:59:44 起)→ **BUILD SUCCESS**,各类 `Tests run` 与 N14 本机完全一致:`ExecuteAsStmtTest` 10/0、`ExecuteAsExecutorTest` 20/0、`LDAPMemberOfDirectoryTest` 25/0、`LDAPAuthProviderTest` 25/0、`PrivilegeCheckerTest` 73/0(跳过 1)、`SecurityIntegrationPermissionTest` 17/0,合计 **170 例、0 失败 0 错误**。
- 下一步:`ALLOW_BUSY=1 … fe-ut "<wide 通配>" p1-wide` → checkstyle → Spark 方言 test/sql 回归 → `build p1fix` → 待部署确认。
- 需要决定:无
- 已读 notes 到:N14

## 2026-11-21 21:14 STOP(wide 里 VariablePriorityTest 需要本机 MySQL)
- 进度:60%,当前步骤:12.P wide,1 个 error 停下
- 做了:`ALLOW_BUSY=1 … fe-ut "**/authentication/**/*Test,**/sql/analyzer/**/*Test,**/sql/ast/**/*Test,**/sql/parser/**/*Test,**/qe/*Test,**/connector/parser/spark/**/*Test" p1-wide`(21:03:14 起)→ **288 个类、3147 条测试、0 failures、1 error、2 skipped**,BUILD FAILURE。唯一失败:
```
Tests run: 7, Failures: 0, Errors: 1, Skipped: 0 -- in com.starrocks.qe.VariablePriorityTest
VariablePriorityTest.testForward:336 » PoolInitialization Failed to initialize pool:
  Socket fail to connect to host:address=(host=127.0.0.1)(port=3306)(type=primary). Connection refused
  (HikariCP → JDBCMetadata → JDBCConnector,创建 jdbc0 外部目录)
```
  该用例需要本机 3306 上的 MySQL,UT 容器里没有;与前几批的 wide 不同,这次我把 `**/qe/*Test` 加进了通配(补丁改了 `qe/ExecuteAsExecutor`),所以第一次纳入这个需要外部数据库的用例。其余 287 个类全绿(`ConnectProcessorTest` 44/0、`AdaptiveChooseNodesTest` 8/0 等)。
- 下一步:停在此步;checkstyle、Spark test/sql 回归、`build p1fix` 未执行。
- 需要决定:这条是否按**环境缺失**处理(在该 wide 里排除 `VariablePriorityTest`,或把 `**/qe/*Test` 换成不含它的子集),还是需要先确认它在无补丁基线上也同样失败?
- 已读 notes 到:N14

## 2026-11-21 21:17 wide 收下(排除环境用例),跑 checkstyle
- 进度:65%,当前步骤:12.P checkstyle
- 做了:已读 N15——`VariablePriorityTest` 定为**环境缺失**(`testForward` 经 JDBC 外部目录连 127.0.0.1:3306 的 MySQL,UT 容器里没有;与补丁改动文件无交集,不用基線对照);wide 按"**287 个类全绿,VariablePriorityTest 因环境缺失排除**"记录;不用重跑 wide,下一批起 wide 通配固定排除该类。
- 下一步:`ALLOW_BUSY=1 … checkstyle` → Spark 方言 test/sql 回归(b9 两个、b11、view_freeze 等)→ `ALLOW_BUSY=1 … build p1fix` → 待部署确认 p1fix。
- 需要决定:无
- 已读 notes 到:N15

## 2026-11-21 21:27 STOP(单跑 VariablePriorityTest 也失败,与补丁时间点重合)
- 进度:80%,当前步骤:12.P 构建完成;VariablePriorityTest 结论待定
- 做了:
  1. `checkstyle`(ALLOW_BUSY=1)→ **0 violations**、BUILD SUCCESS;Spark 方言 test/sql 回归四个 **全 OK**(`test_b9_agg_pushdown`、`test_b9_rounding`、`test_b11_temp_table`、`ansi_view_freeze`)。
  2. `ALLOW_BUSY=1 … build p1fix`(21:21:48 起)→ `BUILD_RC=0`:`fe-core` **a7d5c5f0235211e3**、`fe-grammar-spark` **8a2915f1388d2675**、`fe-parser` **fc973c5e12a5163**、`starrocks_be` 不变(**5cea415e01ec93b0**)。
  3. 为回答"为什么以前没报过":查了 hpdev 历史日志——`VariablePriorityTest` 在第 9 批 `h2-wide`、第 11 批 `j1-wide2` 里**都跑过且 7/0 通过**;第 9 批的 wide 通配不含 `qe` 包,第 11 批才加;本次是**打完四个补丁后第一次 wide**。随后**单跑** `ALLOW_BUSY=1 … fe-ut "VariablePriorityTest" p1-var` → 仍然 **7 条 1 error**(同一条 `testForward:336` Hikari 连 `127.0.0.1:3306` 被拒),说明与类间顺序无关。四个补丁的 diff 里没有任何 `Catalog/Connector/JDBC/MetaUtils` 的改动(只有测试方法名里出现 Catalog 字样),hpdev 宿主机上 3306 也没有监听。
- 下一步:停在此步,不部署 p1fix;"为什么打完补丁后必现"需审计解释。
- 需要决定:N15 判定的"环境缺失、与补丁无关"与"补丁前通过、补丁后必现、单跑仍现"的证据冲突,请裁:①接受 N15(按环境缺失排除,继续部署 p1fix),还是②让审计先定位这条为何在补丁后必现。
- 已读 notes 到:N15

## 2026-11-21 21:44 已部署 p1fix,开 K0(重建 k0p)
- 进度:85%,当前步骤:K0 先红 K1–K16
- 做了:已读 N16——更正 N15:失败根因是 **`testExecuteAsWithEphemeralUser:272` 报 `EXECUTE AS EXTERNAL USER refused: user 'external_user' was not found in any LDAP security integration`**,与补丁 0002 的目录守卫(D1152)本就要的行为冲突(不是环境);wide 里 `testForward` 的 MySQL/NPE 是同类的残留状态;补丁源分支 `exec-as-external` 也带这个失败,补丁的 6 类基线不含它。处理:测试在补丁源分支改(交平台侧),改好后出 0005 或更新 0002 再重放;12.P 待修好后才算完成。**同意部署 p1fix**。
  部署:
```
on p1fix (p1fix): FE_CORE a7d5c5f0235211e3 BE 5cea415e01ec93b0 BE_ALIVE true
PROC Sat Nov 21 21:42:57 2026 /opt/sr/be/lib/starrocks_be
PROC Sat Nov 21 21:43:08 2026 /usr/java/jdk-17.0.17/bin/java -Dlo
```
  `status` → `cluster fe-core a7d5c5f0235211e3 be 5cea415e01ec93b0`,末行 `plugin od_runtime_collector: not installed`。
- 下一步:按 P.5 → `sync`(45)→ K1–K16 逐项先红 → `plugin-ut`(49)→ `plugin-build k0p`;安装已在 N9 同意,之后按 K0 清单:install → 15 场景 → collect → teardown → uninstall。
- 需要决定:无
- 已读 notes 到:N16

## 2026-11-21 21:52 继续 K0(N17:0005 待出)
- 进度:88%,当前步骤:K1–K16 先红(进行中)
- 做了:已读 N17——D1210:补丁源分支将出新补丁 **0005** 修 `VariablePriorityTest` 的冲突;出来后给我路径,我重放它,再把基线扩到 **7 个类**(原 6 个 + `VariablePriorityTest`);在此之前按 N16 继续(已部署 p1fix、正在做 K0)。K1–K16 先红已到第 7 项,暂无 `NOT RED`/`STOP`。
- 下一步:完成 K1–K16 → `plugin-ut`(49)→ `plugin-build k0p` → 安装 → 15 场景 → collect → teardown → uninstall。
- 需要决定:无
- 已读 notes 到:N17

## 2026-11-21 22:01 K1–K16 先红完成,跑 plugin-ut
- 进度:90%,当前步骤:plugin-ut(49)
- 做了:K1–K16 逐项 `plugin-revert`(均 `ALLOW_BUSY=1`),**十六轮全部 RED + `PLUGIN-REVERT OK`**:
```
K1–K4 CollectorConfigTest 12/1F~2F   K5 UserNamesTest+CollectorConfigTest 合计 RED
K6–K8 OdExecProtocolContractTest 4/1F  K9 MysqlPacketsTest 11/0F+1E  K10/K11 MysqlPacketsTest 11/1F
K12 RowBatcherTest 5/1F  K13 TokensTest 4/2F  K14 OdSqlTest 5/1F  K15 OdSqlTest 5/2F
K16 CollectorConfigTest 14/1F(testK0RunAsServiceUserOnlyForTheNamedUser)
```
- 下一步:`ALLOW_BUSY=1 … plugin-ut "UserNamesTest,CollectorConfigTest,OdExecProtocolContractTest,MysqlPacketsTest,RowBatcherTest,TokensTest,OdSqlTest" k0p-green`(期望 49/0)→ `plugin-build k0p`。
- 需要决定:无
- 已读 notes 到:N17

## 2026-11-21 22:03 待安装确认 k0p(已获 N9/N16 同意,执行安装)
- 进度:92%,当前步骤:安装 k0p
- 做了:`plugin-ut`(7 类)→ **Tests run: 49, Failures: 0, Errors: 0**,BUILD SUCCESS;`plugin-build k0p` → BUILD2_RC=0:
```
CONTENTS(3 个文件): od-runtime-collector.jar 30451108、plugin.properties 389、od-runtime-collector.conf 1637
unrelocated 0 (期望 0)
fe classes 0 (期望 0)
sha256 5b6dd05b7ea657f7(完整 5b6dd05b7ea657f7f2bcf4a87e818fd5b09251d294377d8a49b9312b217cdb22)
```
  安装会:装插件、在 9070 开端口;`plugin-k0 setup` 建 `onedata-sr`、`k0_user`、`k0_denied` 三个用户与库 `k0db` 并授权;做完 teardown。N9 已同意安装 k0p(前置:先做 12.P,已完成并部署 p1fix)、N16 再次确认"安装已经在 N9 同意过"。
- 下一步:`ALLOW_BUSY=1 … plugin-install k0p k0` → `plugin-k0 setup` → 15 个场景 → collect → teardown → uninstall → status。
- 需要决定:无
- 已读 notes 到:N17

## 2026-11-21 22:04 已安装 + setup OK,跑 15 个场景
- 进度:94%,当前步骤:K.7.7 15 个场景
- 做了:`plugin-install k0p k0` → 集群上 k0 zip 副本 sha256 **af8f1fdfd1168f0a**,`show plugins` 显示 `od_runtime_collector … INSTALLED`(AUDIT、1.0.0、17.0.0、`com.onedata.sr.collector.OdRuntimeCollectorPlugin`,`/tmp/od-runtime-collector-k0p.zip`);`plugin-k0 setup` → `K0 setup OK`,令牌文件 `-r-------- root root 65 od-exec.token`,FE 进程用户也是 root(一致)。
- 下一步:15 个场景(select ddl dml error null types session running audit big denied baduser badtoken reserved busy)→ `plugin-k0 collect` → teardown → uninstall → status。
- 需要决定:无
- 已读 notes 到:N17

## 2026-11-21 22:15 K0a 跑完(15 场景 + collect + teardown + uninstall)
- 进度:100%(K0a),当前步骤:等需求负责人判定两处不符
- 做了:15 个场景(逐条报告在 hpdev `contrib/od-runtime-collector/target/k0-out/`),按 P.6 对照:
  | 场景 | 结果 |
  |---|---|
  | select | ✅ `select 1,'x',1.5` SUCCEEDED,ROWS=1,ROW 内容正确 |
  | ddl | ✅ `create table k0db.k0_ddl …` SUCCEEDED |
  | dml | ✅ create+insert SUCCEEDED,ROWS=1 |
  | error | ✅ `select * from k0db.no_such_table` FAILED `ERR_BAD_TABLE_ERROR`;`selec 1` FAILED 语法错 |
  | null | ✅ SUCCEEDED,ROWS=1 |
  | types | ✅ create+insert SUCCEEDED(含 decimal(38,9)、datetime、binary 等) |
  | **session** | ⚠️ `select @@query_timeout, database(), current_user()` **SUCCEEDED**;但 `select @@query_mem_limit, database(), current_catalog()` **FAILED**:`No matching function with signature: current_catalog()`(StarRocks 无此函数) |
  | running | ✅ `show running queries` SUCCEEDED |
  | audit | ✅ `select count(*) from k0db.k0_types` SUCCEEDED |
  | big | ✅ `generate_series(1,200000)` SUCCEEDED:**ROWS=200000**、ROW_BATCH=196;samples 里 `"backpressureWaits":28`(>0) |
  | **denied** | ⚠️ `GRPC PERMISSION_DENIED Access denied; you need (at least one of) the IMPERSONATE privilege(s) on USER k0_denied …`——错误类是 PERMISSION_DENIED 且带原文,但**文本是 IMPERSONATE 权限**,与 P.6 期望的"补丁 0002 目录守卫原文"不同(setup 已按 D1208 不再建 k0_denied) |
  | baduser | ✅ `GRPC INVALID_ARGUMENT user is not a valid user name: …` |
  | badtoken | ✅ `GRPC UNAUTHENTICATED missing or wrong bearer token` |
  | reserved | ✅ `OD_RESERVED_VARIABLE`(set custom_query_id) |
  | busy | ✅ 第二条 `select 2` → `STREAM ERROR GRPC FAILED_PRECONDITION the od session is executing a statement` |
  `plugin-k0 collect` → 样本拷回 `$PLAN/b12/k0-samples/{samples,out}-20261121-221430.tgz`(samples 教材 17,501 字节、out 6,241 字节,均远小于 50MB);`plugin-k0 teardown` → `teardown done`;`plugin-uninstall` → 插件目录已删;`status` 末两行 `v2`、`plugin od_runtime_collector: not installed`。
- 下一步:等需求负责人对上面两处不符(session 的 `current_catalog()`、denied 的文本)做判定;12.P 待补丁 0005 重放后完成。
- 需要决定:①`current_catalog()` 在 port41 不存在——是探针写错(SR 用 `select current_catalog` 还是别的写法),还是应当记为已知差异?②denied 的实际拒绝原因是 IMPERSONATE 权限,而非 P.6 期望的目录守卫原文;P.6 是否按实际更新?
- 已读 notes 到:N17

## 2026-11-21 22:22 K0a 判定通过,待命
- 进度:100%(K0a),当前步骤:待命(K0b 等环境时段)
- 做了:已读 N18——需求负责人核对了 `b12/k0-samples/out-20261121-221430.tgz`(与我的表一致:big ROWS=200000、ROW_BATCH=196;denied 返回 PERMISSION_DENIED 带原文;集群 `show plugins` 已无该插件,teardown/uninstall 生效)。两处不符的答复:①`current_catalog()` 是探针写错,StarRocks 取当前 catalog 用 `select catalog()`,不算差异;SR1 驱动改用 `catalog()`;②denied 观察到的是对的:FE 先在分析阶段做 IMPERSONATE 鉴权(AuthorizerStmtVisitor),再走 ExecuteAsExecutor 的目录守卫,setup 未授 IMPERSONATE 所以先被拒;P.6 按实际更新(K0a 验证"IMPERSONATE 拒绝",目录守卫原文挪到 K0b)。**K0a 判定通过**;结论由审计写进 onedata-platform `.scratch/engine-run-metrics/k0/`;K0b 等需求负责人申请环境时段。
- 下一步:待命;等补丁 0005(12.P 收尾)或 K0b 的通知。
- 需要决定:无
- 已读 notes 到:N18

## 2026-11-21 22:32 待命(K0b 交主会话核对)
- 进度:100%(K0a),当前步骤:待命,等 K0b 批准与补丁 0005
- 做了:已读 N19——审计交付 K0a 结论(`onedata-platform .scratch/engine-run-metrics/k0/K0a.md`,按 spec-sr 第 0 节第 2 项逐项标注并附证据;样本在 `k0/samples-k0a/`)与 K0b 步骤(`audit-b12.md` 的 K0b 节 B.1–B.10:只用现有 FE 容器、逐项列出环境写入与撤销、不新增授权、约 40 分钟/申请 90 分钟、开始前需确认 V1 复跑已完成)。补测试 `MysqlPacketsK0aSamplesTest`(8 例,用真实样本;K9 撤改会让其中 3 例变红),插件单测将达 **57 例**;**sync 文件数将变为 55**(contrib 37、toggle 9、fe 9)。两处待决定:**Q-K0b-1**(LDAP-only 服务账号的建上下文方式,A.3/FeInternals,确认前不构建)、**Q-K0b-2**(`cycle.sh` 新增 `plugin-k0-pack`)。API 差异已按 `exec-as-external` 逐个核对无差异。
- 下一步:待命;K0b 步骤先交主会话核对,批准后再按 B.1–B.10 执行(sync 期望 55)。
- 需要决定:无(由主会话核对 Q-K0b-1/2)
- 已读 notes 到:N19

## 2026-11-21 22:42 按 N20/N22 只构建不安装
- 进度:60%(K0b 准备),当前步骤:K1–K16 先红(进行中,已完成 5 项)
- 做了:已读 N21(审计按主会话意见修订 K0b 步骤:令牌属主取 FE 进程用户、W6 重启命令与 healthy 轮询、root 口令出处、B.11 STOP 清单、K4 端口提醒)与 N22(Q-K0b-1 人定"按推荐":LDAP-only 服务账号按 FE 的 LDAP 登录路径建临时身份,组由 group provider 解析、不校验口令、插件令牌代替口令,`FeInternals` sha1 `76a64251556f`;ADR 0023 由平台侧写明"令牌等同于该 LDAP 账号的口令";Q-K0b-2 同意新增 `plugin-k0-pack`,>50MB STOP)。按 N22 顺序执行:`sync` → **files 55**、`SYNC OK`;K1–K16 进行中。
- 下一步:K1–K16 完成 → `plugin-ut`(8 类,57 例)→ `plugin-build k0p2` → `plugin-k0-pack`。**只构建,不安装,不动开发环境**;K0b 时段等人亲口确认后由主会话通知。
- 需要决定:无
- 已读 notes 到:N22

## 2026-11-21 22:47 收到 N23(0005 到、K0b 时段已批)
- 进度:60%,当前步骤:K1–K16 接近完成,随后应用 0005
- 做了:已读 N23:①12.P 收尾现在做——补丁 `/home/app/workspaces/onedata-worktrees/issue-037/deploy/dev/starrocks/patches/0005-Enhancement-VariablePriorityTest-stub-the-directory-.patch`(sha256 `a01002d5…2171b7`,已核对可干净应用),用 `git am --3way --keep-non-patch` 应用、标题保留 `[Enhancement]`;之后 `sync`(期望 **56**)与 `ALLOW_BUSY=1 … fe-ut "ExecuteAsStmtTest,ExecuteAsExecutorTest,LDAPMemberOfDirectoryTest,LDAPAuthProviderTest,PrivilegeCheckerTest,SecurityIntegrationPermissionTest,VariablePriorityTest" p1b-green`(7 类全部 0 失败,`VariablePriorityTest` 7/0);0005 只改测试源码,**不用重新构建/部署 p1fix**。②继续 N22 的 `plugin-build k0p2` 与 `plugin-k0-pack`。③K0b 时段人已批准(开发环境 4.1.7、装/卸插件并重启 FE 一次、最长 90 分钟、root 仅只读与 SHOW/INSTALL/UNINSTALL PLUGIN、时段独占),第 2 步做完后按 `audit-b12` B.1–B.11 执行,开始前用 `docker ps` 确认无 verify/e2e 类容器,STOP 命中的按 B.11 回滚不重试。
- 下一步:等 K1–K16 收尾(避免与 `git am`/sync 交叉)→ 应用 0005 → sync 56 → p1b-green → plugin-ut(57)→ `plugin-build k0p2` → `plugin-k0-pack` → K0b。
- 需要决定:无
- 已读 notes 到:N23

## 2026-11-21 22:58 12.P 收尾完成(p1b-green 7 类全绿);sync 文件数与预期不符
- 进度:62%,当前步骤:等 N24(审计交付 D1213)再定 k0p2/k0-pack
- 做了:
  1. 补丁 0005:sha256 核对 **a01002d537f9d253e3314c6c3254781c24e969877b243f45df4f63f3bc2171b7**(与 N23 一致);`git am --3way --keep-non-patch` 成功,提交 **910457dd2bd `[Enhancement] VariablePriorityTest: stub the directory lookup for the ephemeral external user test`**。
  2. `p1b-green`(7 类,`ALLOW_BUSY=1`)→ **BUILD SUCCESS,全部 0 失败**:`ExecuteAsStmtTest` 10/0、`ExecuteAsExecutorTest` 20/0、`LDAPMemberOfDirectoryTest` 25/0、`LDAPAuthProviderTest` 25/0、`PrivilegeCheckerTest` 73/0(跳过 1)、`SecurityIntegrationPermissionTest` 17/0、**`VariablePriorityTest` 7/0**。**12.P 验收达成**(不用重建/重部署 p1fix)。
  3. **sync 实际 58,与 N23 预期的 56 不符**:多出的文件是审计正在写的 D1213 部分——`contrib/.../OdExecProbeService.java`、`ServiceAccountCheck.java`、`ServiceAccountCheckTest.java` 以及 `src/test/resources/k0a/*`(9 个 packets + README);同因,之前 K1–K13 循环里 K12、K13 报 `STOP: 两边不一致 / toggle on 之后 hpdev 树和本机不一致`(K1–K11 都是 RED + `PLUGIN-REVERT OK`)。我已停掉该循环(K14 未跑、K15/K16 未跑)。
- 下一步:等 notes 的"N24 审计交付 D1213"(构建名 k0p3);届时重新 sync、重跑 K1–K16、`plugin-ut`、再 `plugin-build k0p3`,然后 `plugin-k0-pack` 与 K0b。
- 需要决定:审计仍在写 contrib 时,是否要我按 N22 先出一次 `plugin-build k0p2`(会带上半成品),还是直接等 N24 的 k0p3?我倾向等待。
- 已读 notes 到:N24a

## 2026-11-21 23:00 sync 58 已解释;开 K1–K17 先红
- 进度:65%,当前步骤:K1–K17 先红
- 做了:已读 N24/N25/N26——D1213 探针交付(`OdExecProbeService`、`ServiceAccountCheck`、`ServiceAccountCheckTest` 6 例、k0a 真实样本、S10/S11、W9、构建名 **k0p3**、插件单测 **63 例**);N25 顺序:0005 → 7 基线类(已做)→ sync → K1–K17 → plugin-ut 63 → `plugin-build k0p3` → `plugin-k0-pack`(k0b 与 sa-absent 两份 zip),`ALLOW_BUSY=1`,k0p2 不再单独构建;N26 主会话同意 K0b(含 W9),开始条件为 k0p3 与 pack 完成且 `docker ps` 无他人,时长上限 90 分钟,并新增两条规则(W9 后 R1 的 UNINSTALL 报找不到不算 STOP,以 C1 为准;S11 若 UNAVAILABLE 不算通过,按 B.11 回滚并报告)。
  `sync` 实际 **58**:拆分为 contrib **39** + toggle **9** + fe **10**;与 N24 的 57 差 1,原因是 N24 的 fe 计 9 未含 0005 新改的 `VariablePriorityTest.java`(0005 是第 10 个 fe 文件),故 58 合理。
- 下一步:K1–K17 逐项先红 → `plugin-ut`(9 类,63 例)→ `plugin-build k0p3` → `plugin-k0-pack`。
- 需要决定:无
- 已读 notes 到:N26

## 2026-11-21 23:02 N27 确认 58 正确,K1–K17 进行中
- 进度:66%,当前步骤:K1–K17 先红(2/17)
- 做了:已读 N27——12.P 验收通过(7 类全绿、`VariablePriorityTest` 7/0,审查稍后单独写);不构建 k0p2;sync 预期更正为 **58**(contrib 39、toggle 9、fe 10),我看到的 58 是对的;之前 K12/K13"两边不一致"是审计当时仍在写文件所致,那一轮作废;按 N25 从头来:sync(58)→ K1–K17 → plugin-ut(63)→ `plugin-build k0p3` → `plugin-k0-pack`(两份 zip)→ K0b(N26)。
- 下一步:K1–K17 完成后继续。
- 需要决定:无
- 已读 notes 到:N27

## 2026-11-21 23:18 K1–K17 先红完成,跑 plugin-ut
- 进度:70%,当前步骤:plugin-ut(63)
- 做了:K1–K17 逐项 `plugin-revert`(`ALLOW_BUSY=1`),**十七轮全部 RED + `PLUGIN-REVERT OK`**;新增的 K17(`ServiceAccountCheckTest`)6 条 2 失败,符合 N24 所述。
- 下一步:`ALLOW_BUSY=1 … plugin-ut "UserNamesTest,CollectorConfigTest,OdExecProtocolContractTest,MysqlPacketsTest,RowBatcherTest,TokensTest,OdSqlTest,MysqlPacketsK0aSamplesTest,ServiceAccountCheckTest" k0p3-green`(期望 63/0)→ `plugin-build k0p3` → `plugin-k0-pack`。
- 需要决定:无
- 已读 notes 到:N27

## 2026-11-21 23:20 STOP(plugin-k0-pack 尚未实现)
- 进度:75%,当前步骤:`plugin-k0-pack` 无法执行
- 做了:8.x 绿与构建全部通过:
  1. `plugin-ut`(9 类)→ **Tests run: 63, Failures: 0, Errors: 0**,BUILD SUCCESS;
  2. `plugin-build k0p3` → `BUILD3_RC=0`:CONTENTS 3 个文件(jar 30,459,399、properties 389、conf 1637)、`unrelocated 0`、`fe classes 0`,sha256 **70b4367a9866318d**(完整 `70b4367a9866318dd183871be5b5e5f3a30a542df64ed65b08513ee7f30fc7ca`);
  3. `ALLOW_BUSY=1 ./cycle/cycle.sh plugin-k0-pack` → **打印的是帮助文本**(rc=0),`grep plugin-k0-pack cycle/cycle.sh` **无任何匹配**;`cycle.sh` 的 mtime 是 **20:58**,早于 N20 同意新增该子命令的时间。即该子命令**尚未写进 cycle.sh**。
- 下一步:停在此步;K0b 开始条件(`k0p3` 与 `plugin-k0-pack` 都完成)未满足,不动开发环境。
- 需要决定:请审计按 N20/N22 把 `plugin-k0-pack` 加进 `cycle.sh`(产出 k0b 与 sa-absent 两份 zip,>50MB STOP),交付后我重新 sync 再执行;其余步骤(K1–K17、plugin-ut 63、k0p3 sha)均已就绪。
- 已读 notes 到:N27

## 2026-11-21 23:39 plugin-k0-pack 完成,K0b 条件满足
- 进度:80%,当前步骤:K0b(B.1–B.11)
- 做了:已读 N28(`plugin-k0-pack` 已补进 `cycle.sh`)。`ALLOW_BUSY=1 ./cycle/cycle.sh plugin-k0-pack k0p3`(23:37:56 起)→ `PACK_RC=0`:
```
base 70b4367a9866318dd183871be5b5e5f3a30a542df64ed65b08513ee7f30fc7ca ../od-runtime-collector.zip
k0-driver.tgz                      d0b4339549145e81…4bbdb  28,657,199 bytes
od-runtime-collector-k0b.zip       414909e8fe587e98…2e27   27,635,160 bytes
od-runtime-collector-k0b-sa-absent.zip 7df4160c29f27d96…2b328 27,635,308 bytes
driver lib jars: 31
三份产物 sha256 -c 全部 OK(与 hpdev 一致),均远小于 50MB
plugin-k0-pack k0p3 OK:…/b12/k0b-pack/{k0-driver.tgz,od-runtime-collector-k0b.zip,od-runtime-collector-k0b-sa-absent.zip,SHA256}
```
- 下一步:按 N26 开始条件(`k0p3` 与 pack 均完成)→ 在**开发环境**先 `docker ps` 确认无他人,再按 `audit-b12` B.1–B.11 执行,时长上限 90 分钟;结束贴 C1–C5 并写"K0b 完成,环境已复原"。
- 需要决定:无
- 已读 notes 到:N28

## 2026-11-21 23:40 STOP(K0b 开始条件不满足:FE 容器没在跑,且有别的会话在用)
- 进度:80%,当前步骤:K0b 前置检查(P1 前)
- 做了:按 N26 开始条件先 `docker ps` 确认环境占用:
```
ambari-smoke-ambari-agent-3-1   Up About a minute
ambari-smoke-ambari-agent-1-1   Up About a minute
ambari-smoke-keycloak-1         Up About a minute
ambari-smoke-ambari-server-1    Up About a minute
ambari-smoke-ambari-agent-2-1   Up About a minute
ambari-smoke-db-ambari-test-1   Up About a minute
---
docker ps -a --filter name=onedata-dev-od-starrocks-fe-1
onedata-dev-od-starrocks-fe-1   Exited (143)   6 days ago
```
  两点:(1)**开发环境的 FE 容器 `onedata-dev-od-starrocks-fe-1` 已停 6 天**(Exited 143),B.3 P1 期望 `Up … (healthy)`,前置不成立;(2)这台机器上有**别的会话刚起的一组 `ambari-smoke-*` 容器**(up ~1 分钟),不满足"时段内只有你一个人用这个环境"。
- 下一步:停在此步,未执行任何 P/W 写入,环境未改动;K0b 三份产物已就位(`b12/k0b-pack/`,sha256 已校验)。
- 需要决定:①谁来把 `onedata-dev-od-starrocks-fe-1` 拉起来(`docker compose -p onedata-dev up -d od-starrocks-fe` 之类属于平台入口,且会重建容器,不该由我动);②`ambari-smoke-*` 是否与本环境冲突、时段是否还独占。两件事确认后我从 B.3 P1 开始按 B.1–B.11 执行。
- 已读 notes 到:N28

## 2026-11-21 23:42 待命(等 N31 环境到位)
- 进度:80%,当前步骤:待命;K0b 等主会话排队与环境拉起
- 做了:已读 N29(解除 23:20 STOP:`plugin-k0-pack` 已补,`sync` 仍 58 后执行 pack——我已于 23:37 完成并贴出三份产物)与 N30(答复 23:40 STOP):环境是否拉起、时段是否独占**都不归我处理**,主会话在排队;**不要 `compose up`、不要 `docker start`、不要碰 `ambari-smoke-*`**;环境到位、时段分到后会在 N31 通知,届时从 **B.3 P1** 开始;等待期间每 5 分钟读一次 notes;SR1/SR2 的编码在 K0b 之后开始,这段时间 `contrib/` 不会变。
- 下一步:待命;看到 N31 再开 K0b。
- 需要决定:无
- 已读 notes 到:N30

## 2026-11-21 23:47 STOP(P4/P9 冒烟脚本要 kyuubi 容器,当前未启动)
- 进度:82%,当前步骤:B.3 前置核对,P1–P3/P5–P8 通过,P4/P9 无法执行
- 做了:按 N31 从 B.3 P1 开始(23:46 起算 90 分钟),已执行(全部只读):
```
P1  Up 2 minutes (healthy)                                   ✅
P2  PASS fe-core/fe-parser/fe-grammar 三个补丁 jar；“一致：容器 … 与记录和宿主产物相符”  ✅
P3  openjdk 17.0.20.1；FE 进程用户 root（FEU=root）          ✅
P5  SHOW PLUGINS 只有 __builtin_AuditLogBuilder，无 od_runtime_collector  ✅（已存 before-plugins.txt）
P7  /opt/od-k0、/tmp/od-k0-driver 都不存在；9070 Connection refused  ✅
P8  plugin_dir = /opt/starrocks/fe/plugins                    ✅
CN  SHOW COMPUTE NODES：10002  Alive=true  Version 4.1.7-b81ff9c  ✅（S8 之前可用）
P4/P9  ✗ 两个冒烟脚本都在第一步失败：
  [smoke] 取不到 onedata-sr 的口令(容器 onedata-dev-od-kyuubi-1 的 /keytabs/platform/onedata-sr.env):S2 的开通没做,或容器名不对
```
- 下一步:按 B.3"任何一项不符合期望就 STOP,不动环境"——停在此步;未执行任何 P6/W 写入(P6 的 before-fe-config/before-auth 也还没取,等确认后再取)。
- 需要决定:P4/P9 依赖 `onedata-dev-od-kyuubi-1`(N31 说 K0b 不需要 Kyuubi,但这两个只读冒烟脚本从该容器读 `onedata-sr` 口令)。请确认:①是否由主会话把 `od-kyuubi` 也拉起(N31 允许范围内),②或给出不依赖 Kyuubi 的取口令方式;③或明确 P4/P9 对 K0b 可跳过(但 B.3 要求二者作为前置,S4/S1 的期望正依赖它们)。
- 已读 notes 到:N31

## 2026-11-21 23:56 K0b 完成,环境已复原
- 进度:100%(12 批清单),当前步骤:交还时段
- 做了:已读 N32(选②:冒烟脚本改用 `SR_LOGIN_CONTAINER=onedata-dev-od-hms-1`,不拉 Kyuubi)。按 B.3–B.7 在开发环境执行(23:46 起,用时约 10 分钟,远低于 90 分钟上限;全程未碰 ambari-smoke-*):
  - **P(前置,只读)**:P1 FE `Up 2 minutes (healthy)`;P2 三个补丁 jar PASS;P3 `openjdk 17.0.20.1`、FE 进程用户 **root**;P4 冒烟"三项断言都符合"(A `onedata-sr → EXTERNAL USER od_ops_user` ALLOWED、C `od_ghost_zz` DIRECTORY_REFUSED、D 普通写法 ORDINARY_REJECTED);P5 `SHOW PLUGINS` 无 od_runtime_collector;P7 `/opt/od-k0`、`/tmp/od-k0-driver` 不存在、9070 `Connection refused`;P8 `plugin_dir=/opt/starrocks/fe/plugins`;P9 `--ghost od_ghost_sa_zz` 同样三项 PASS,`SHOW USERS | grep -c od_ghost_sa_zz` = **0**;另 `SHOW COMPUTE NODES` 10002 **Alive=true** 4.1.7-b81ff9c。
  - **W**:W1 zip 进 `/tmp`,sha256 `414909e8fe587e98…`(与 pack 一致);W2 令牌 `/opt/od-k0/od-exec.token` `-r-------- 1 0 0`(root=FEU);W3 `INSTALL PLUGIN` 成功,`SHOW PLUGINS` 显示 od_runtime_collector INSTALLED(1.0.0/17.0.0);W4 9070 `open`;W5 驱动包解到 `/tmp/od-k0-driver`;W6 **重启 FE**:`health=healthy after 30s`,重启前后 `docker inspect` 两行完全相同(`same image, same container (not recreated)`);无新增授权/用户/库。
  - **S**:S1 identity:OpenSession 成功(仅 LDAP 的 onedata-sr 建出上下文),`current_user()='od_ops_user'@'%'`、`current_group()=od_analysts`、`current_role()=NONE`,`authorized_user` od_ops_user —— 与 allowed.out 一致。S2 `GRPC PERMISSION_DENIED EXECUTE AS EXTERNAL USER refused: user 'od_ghost_zz' was not found in any LDAP security integration of authentication_chain`(目录守卫原文)。**S3 `UNEXPECTED: the session was opened; closing it without executing anything`**(Ranger 策略 `user=od_*` 覆盖了 `od_sr_denied`,驱动按 B.5 立即关闭、未执行语句、未改策略)——按 B.5 属"发现"、非 STOP,原样记录。S4 两条 customQueryId 均在 `audit.jsonl`:`user=onedata-sr`、`authorizedUser='od_ops_user'@'%'`、`profileAtAudit=false`;S5 `SHOW PROFILELIST` 有 300 万行计数那条(`Finished`)。S6 会话 B 的 `show running queries` 对同用户会话 A 的 `select sleep(10)` **未返回行**;`SHOW PROC '/current_queries'` 中 od 语句显示为 `User=onedata-sr`。S7 重启后 9070 `open`、旧会话 `NOT_FOUND od session … does not exist`、新会话 `select 1` 成功、`SHOW PLUGINS` 仍 INSTALLED。S8 `big`:ROWS=200000、ROW_BATCH=196、约 10 s;期间 `SHOW RUNNING QUERIES` 为空,`/current_queries` 显示该语句 RUNNING(`CustomQueryId` 有值)。S10 20 次 open 全部成功:**p50=687.9 ms,p95=852.7 ms,max=2380 ms**(同机有 `ambari-smoke-*` 抢 CPU,数字仅供参考)。S9 取样本:`samples-k0b.tgz` 15,259 B、`out-k0b.tgz` 3,685 B;W9 换装 sa-absent 后 S11 → `GRPC PERMISSION_DENIED od service account od_ghost_sa_zz, security integration od_ipa_ldap (D1213): it was not found in the directory`,`samples-k0b-sa-absent.tgz` 115 B。
  - **R**:R1 `UNINSTALL PLUGIN` 成功;R2 删插件目录与两个 zip;R3 删驱动包;R4 删令牌(R2–R4 是逐条 `docker exec rm` 的简单命令,第一条组合命令被安全校验拦下,改为分开执行,均 rc=0)。R5/R6 无需;R7 未重启。
  - **C**:C1 `SHOW PLUGINS` 与 before **完全相同**;C2 五个路径全部 `No such file or directory`、9070 `Connection refused`;C3 `ADMIN SHOW FRONTEND CONFIG` 与 `SHOW SECURITY INTEGRATIONS; SHOW GROUP PROFILES` 两个 diff **均为空**;C4 冒烟"三项断言都符合"与 P4 相同;C5 `Up 3 minutes (healthy)`。
  - **未停 FE/CN/HMS**(按 N31,停不停等人定);原始输出在 `<onedata-platform>/.scratch/engine-run-metrics/k0/k0b/`(before/after 快照、restart 前后、三个 tgz),结论与样本由需求负责人整理进 `k0/K0b.md`、`k0/samples-k0b/`。
- 下一步:交还期间;等需求负责人汇总 K0b 结论;SR1 编码另行通知。
- 需要决定:①S3 的 `UNEXPECTED`(od_sr_denied 被策略 `user=od_*` 覆盖、会话开得出来)是否是 Ranger 策略要收紧,请主会话判断;②S10 数字是否需要另找无 `ambari-smoke` 的时段重测。
- 已读 notes 到:N32

## 2026-11-21 23:56 待命(K0b 已交回)
- 进度:100%(12 批清单),当前步骤:待命
- 做了:已读 N33——人允许"需要什么就拉什么":后续若缺 `onedata-dev` 容器,可 `docker start <容器>`,healthy 后继续;不重建、不跑 compose、不启动 `*-init` 容器、不碰 ambari-smoke-*;每启动一个要在 progress 记容器名与时间,结束时不停(等人定)。本次 K0b 未启动任何容器(口令按 N32 从 od-hms 取)。
- 下一步:待命;等需求负责人汇总 K0b 结论与 SR1 编码通知。
- 需要决定:无(21:56 提出的 S3 `UNEXPECTED` 与 S10 计时两项仍待需求负责人/主会话判断)
- 已读 notes 到:N33

## 2026-11-22 00:02 K0 阶段审查通过,待命
- 进度:100%(12 批 K0),当前步骤:待命,等 SR1 编码
- 做了:已读 N34——`review-b12-K0-r1.md` 与平台侧 `k0/K0b.md` 已出,我的 23:56 记录逐项对照原始输出属实,复原 diff 已复核。两项"需要决定"的答复:①S3 的 `UNEXPECTED` 记为**发现 F1**(Ranger 策略范围),交人和平台定,不在我这边处理;②S10 是否重测交人定,不阻塞。下一步是 SR1 编码,由审计代理写,写好后会通知我按清单执行。
- 下一步:待命;继续每 5 分钟读 notes-b12,等 SR1 通知。
- 需要决定:无
- 已读 notes 到:N34

## 2026-11-22 00:07 SR1 开工,继续待命
- 进度:100%(12 批 K0),当前步骤:待命,等 audit-b12 第 8 节
- 做了:已读 N35——平台已确认 K0 结论;F1 由人定为 **D1214**(IMPERSONATE 拒绝路径改用**不以 od_ 开头的现有 IPA 账号**测,Ranger 不动);F2、F3 写进 C1。SR1 范围见施工说明第 7 节,审计代理写代码并交付 `audit-b12` **第 8 节**(构建名 **sr1**);实施者继续待命,等通知后按第 8 节执行。
- 下一步:待命;继续每 5 分钟读 notes-b12。
- 需要决定:无
- 已读 notes 到:N35

## 2026-11-22 00:32 SR1 先红进行中(N38)
- 进度:90%(第 12 批 SR1 阶段),当前步骤:28 轮先红(4/28)
- 做了:已读 N36/N37——审计交付 SR1(`audit-b12.md` 第 8 节,构建名 **sr1**;sync 预期 69 = contrib 50 + toggle 9 + fe 10;先红 K1–K15、K17–K29 共 28 轮;plugin-ut 89 例且 `OdExecServiceTest` 连跑 3 遍;`plugin-build sr1`;`plugin-k0-pack sr1 sr1`;拒绝路径按 **D1214** 用 `onedata-ops`;K0 键在正式代码里被拒(K18))与 N38(Q-SR1-1~5 人按推荐定,记 **D1215**,写进平台 spec C1,现实现不用改)。已执行:`sync` → **files 69**、`SYNC OK`;28 轮先红进行中,暂无 `NOT RED`/`STOP`。
- 下一步:K1–K15/K17–K29 完成后 → `plugin-ut`(89 例,+2 次 `OdExecServiceTest` 重跑)→ `plugin-build sr1` → `plugin-k0-pack sr1 sr1` → 写"待现场 sr1"。
- 需要决定:无
- 已读 notes 到:N38

## 2026-11-22 01:00 SR1 先红 28 轮全部完成,跑 plugin-ut
- 进度:92%(第 12 批 SR1 阶段),当前步骤:8.4 先红完成 → plugin-ut
- 做了:28 轮先红全部跑完(日志 `/tmp/b12-reverts6.log`):28 个 `=== Kx` 轮次、28 条 `PLUGIN-REVERT OK`、31 条 `RED`(K5/K9/K19/K21 等一轮覆盖两个类),无 `NOT RED`、无 `STOP`、无编译错误。K16 已删,故轮次为 K1–K15、K17–K29。K19 因 20 s 假 FE 超时较慢。
- 下一步:`plugin-ut` 13 个类(期望 `Tests run: 89, Failures: 0, Errors: 0`)→ `OdExecServiceTest` 再跑 2 遍 → `plugin-build sr1` → `plugin-k0-pack sr1 sr1` → 写"待现场 sr1"。
- 需要决定:无
- 已读 notes 到:N38

## 2026-11-22 01:01 SR1 绿:89 例全过 + OdExecServiceTest 三遍一致
- 进度:94%(第 12 批 SR1 阶段),当前步骤:8.4 plugin-ut 完成 → plugin-build sr1
- 做了:`plugin-ut "UserNamesTest,CollectorConfigTest,OdExecProtocolContractTest,MysqlPacketsTest,MysqlPacketsK0aSamplesTest,RowBatcherTest,TokensTest,OdSqlTest,ServiceAccountCheckTest,BatchLimitsTest,TypeNamesTest,ServerVersionTest,OdExecServiceTest" sr1-green` → **Tests run: 89, Failures: 0, Errors: 0, Skipped: 0**,BUILD SUCCESS(13 类逐项 0 失败:17/13/8/11/4/17/5/5/2/6/4/3/6)。`OdExecServiceTest` 另跑两遍:`sr1-green-2`、`sr1-green-3` 均 **17/0**,BUILD SUCCESS,三遍结果一致(无偶发)。日志 `/tmp/b12-sr1-green.log`、`/tmp/b12-sr1-green23.log`。
- 下一步:`plugin-build sr1`(期望 CONTENTS 3 个文件、未重定位 0、fe 类 0、记 sha256)→ `plugin-k0-pack sr1 sr1` → 写"待现场 sr1"。
- 需要决定:无
- 已读 notes 到:N38

## 2026-11-22 01:02 SR1 构建完成,跑 k0-pack
- 进度:96%(第 12 批 SR1 阶段),当前步骤:8.4 plugin-build sr1 完成 → plugin-k0-pack sr1 sr1
- 做了:同步 files 69 → `plugin-build sr1`(01:01:58 起)→ rc=0;**unrelocated 0、fe classes 0**(均符合期望);CONTENTS 共 **3 个文件**:`od-runtime-collector.jar`(30,460,731 B)、`plugin.properties`(389 B)、`od-runtime-collector.conf`(1,155 B);zip sha256 前缀 **f8cf398ce1ff315c**。日志 `/tmp/b12-plugin-build-sr1.log`(hpdev `cycle/plugin-build-sr1.log`)。
- 下一步:`plugin-k0-pack sr1 sr1` 产出打包件 → 复制到 `$PLAN/b12/sr1-pack/` 并 `sha256sum -c` → 写"待现场 sr1"。
- 需要决定:无
- 已读 notes 到:N38

## 2026-11-22 01:04 SR1 打包完成,写"待安装确认 sr1"
- 进度:98%(第 12 批 SR1 阶段),当前步骤:8.4 全部完成,停下等安装同意
- 做了:`plugin-k0-pack sr1 sr1`(01:02:54 起)→ OK。产物在 `$PLAN/b12/sr1-pack/`,本机 `sha256sum -c SHA256` 两项均 OK:
  - `k0-driver.tgz` **28672915 B**,sha256 `1ef97168bf46325a151306367954191da99577aadbdac1ff9a2a493ad89f1a10`(driver lib jars 31 个)
  - `od-runtime-collector-sr1.zip` **27635798 B**,sha256 `d8d09bf84683fa3c141f13908f742d6b0b23df842eefe0874523c6779195847a`(base zip f8cf398ce1ff315c8b886eb7c11bea8b3a80c50966db46433f004d09d9c0d2e4)
  两者均 <50MB。日志 `/tmp/b12-pack-sr1.log`(hpdev `cycle/plugin-k0-pack-sr1.log`)。
- 8.4 小结:sync 69 → 28 轮先红全红(28 个 OK、31 条 RED、无 NOT RED/STOP)→ plugin-ut **89/0**(13 类;`OdExecServiceTest` 连跑 3 遍均 17/0)→ `plugin-build sr1` rc=0(unrelocated 0、fe classes 0、CONTENTS 3)→ `plugin-k0-pack sr1 sr1` OK。**未安装、未提交。**
- 下一步:**待安装确认 sr1** —— 等 notes 写"同意安装 sr1"后,执行 `plugin-install sr1 k0`(预期失败,消息含 `od.k0.probe.enabled is a K0 probe key: removed in SR1`),随后 `plugin-uninstall` + `status`;8.5 开发环境现场场景等时段通知。
- 需要决定:是否同意安装 sr1(带 K0 配置,预期被拒)。
- 已读 notes 到:N38

## 2026-11-22 01:23 带 K0 配置安装 sr1 被拒(N39 通过),转入 8.5 现场
- 进度:99%(第 12 批 SR1 阶段),当前步骤:8.5 开发环境现场(时段 01:18 起 60 分钟)
- 做了:已读 N39(同意在 hpdev 装 sr1,预期被拒;若装上立即 STOP 并卸载)与 N40(现场时段已批,上限 60 分钟,FEF 不重启,T2 出现 `UNEXPECTED: the session was opened` 即 STOP,结束时贴 C1–C5 与 T1–T7 摘要)。执行 `plugin-install sr1 k0` → **安装被拒**,原文:
  `ERROR 1064 (HY000): od-runtime-collector cannot load /opt/sr/fe/plugins/od_runtime_collector/od-runtime-collector.conf: invalid od-runtime-collector configuration:`
  `od.k0.probe.enabled is a K0 probe key: removed in SR1 …`(另两条 `od.k0.probe.run_as_service_user_for`、`od.k0.probe.samples` 同文)
  随后 `plugin-uninstall` → `Plugin od_runtime_collector does not exist`(与未安装一致,脚本继续清理),`ls /opt/sr/fe/plugins/od_runtime_collector` → No such file or directory;`status` → `plugin od_runtime_collector: not installed`,集群仍 `fe-core a7d5c5f0235211e3 be 5cea415e01ec93b0`。日志 `/tmp/b12-install-sr1-k0.log`、`/tmp/b12-uninstall-sr1.log`、`/tmp/b12-status-after-sr1.log`。
- 下一步:按 8.5 先做 B.3 的 P1–P9(只读;P4/P9 用 `SR_LOGIN_CONTAINER=onedata-dev-od-hms-1`),符合期望后 W1–W5(包用 `sr1-pack/od-runtime-collector-sr1.zip`+`b12/od-runtime-collector-sr1.conf`,不做 W6/W9),再 T1–T7,再 R1–R4 + C1–C5。
- 需要决定:无
- 已读 notes 到:N40

## 2026-11-22 01:25 SR1 现场完成,环境已复原
- 进度:100%(第 12 批 SR1 阶段),当前步骤:8.5 全部跑完,待命
- 做了:时段 01:18 起(约 12 分钟),**FE 未重启**,记录在平台 `.scratch/engine-run-metrics/k0/SR1.md`,原始输出在 `k0/k0b-sr1/`。
  - P1–P9 全部符合:P1 `Up (healthy)`;P2 三个补丁 jar PASS;P3 JDK 17.0.20.1、进程用户 root;P4/P9 冒烟通过(登录容器 `onedata-dev-od-hms-1`);P5 只有 builtin 插件;P7 目录不存在、9070 refused;P8 `plugin_dir=/opt/starrocks/fe/plugins`;P9 `SHOW USERS` 计数 0。
  - W1–W5:zip sha256 `d8d09bf8…5847a` 与 pack 一致;令牌 `-r-------- 1 0 0`(属主 uid 0 = FE 用户);`INSTALL PLUGIN` 成功,`SHOW PLUGINS` 出现 `od_runtime_collector 1.0.0 INSTALLED`;9070 `open`;驱动 `lib` 31 个 jar。未做 W6/W9。
  - T1–T7 全部符合:T1 OPEN 成功、`version unknown (FE built without version information)`、`'od_ops_user'@'%'`/`od_analysts`/`default_catalog`、processlist 列 type_name 有值;T2 `PERMISSION_DENIED … IMPERSONATE privilege(s) on USER onedata-ops`(D1214 成立,无 UNEXPECTED);T3 目录守卫原文;T4 `found=false`/`found=true`、TERMINAL `CANCELED`、`CANCEL_TO_END_MS 71`、`after_cancel` SUCCEEDED;T5 `INVALID_ARGUMENT max_batch_rows 1000000 is above the server limit 1024` 后第二条成功;T6 busy `FAILED_PRECONDITION the od session is executing a statement`、reserved `OD_RESERVED_VARIABLE`、baduser `INVALID_ARGUMENT`、badtoken `UNAUTHENTICATED`;T7 `out-sr1.tgz`(2,894 B,9 个场景 + INDEX.txt)。
  - R1–R4 全部 rc=0;C1 `SHOW PLUGINS` diff 空;C2 四个路径不存在、9070 refused;C3 配置与 auth 的 diff 均空;C4 冒烟通过;C5 `Up (healthy)`。
- 下一步:待命;继续每 5 分钟读 notes-b12,等 SR1 审查或后续批次。
- 需要决定:无(SR1 未提交;commit 与是否提交 audit 材料由需求负责人定)
- 已读 notes 到:N40

## 2026-11-22 01:37 收到 SR1 审查 r1:整改 1 项,待命
- 进度:100%(SR1 现场),当前步骤:待命,等 audit-b12 第 9 节
- 做了:已读 N41(`review-b12-SR1-r1.md`):01:23/01:25 两条记录属实、门禁守住;**整改 R1-1** = Cancel 在 FE 还没建好 executor 时到达会被丢掉,Terminal 却照样报 CANCELED;代码由审计代理改,我继续待命,按 `audit-b12` 第 9 节清单执行,不需要再去开发环境。另按 N41 补存现场 C3 的 after 快照:`k0/k0b-sr1/after-fe-config.txt`(77008 B)、`after-auth.txt`(117 B),与 before 的 `diff` 均为空(已当场重跑核对)。
- 下一步:待命;继续每 5 分钟读 notes-b12,等第 9 节交付。以后现场核对 C3 一律把 after 存成文件。
- 需要决定:无
- 已读 notes 到:N41

## 2026-11-22 01:46 sr1b 先红完成,跑 sr1b-green
- 进度:40%(sr1b 整改),当前步骤:9.4 第 3 步 plugin-ut
- 做了:已读 N42(审计交付 R1-1:Cancel 首 kill + 每 50 ms 重试至 `fe.run` 返回;Terminal 只在"没进 FE 就被取消"或"FE 确实取消"时报 CANCELED;Cancel 后不再丢结果行;K30 两处一起撤,K19 匹配串更新;plugin-ut 期望 91 例)与 N43(按 9.4 执行,不去开发环境、不安装插件)。执行:
  - `sync` + `sync --check` → **files 69**,两次 SYNC OK;
  - `plugin-revert "OdExecServiceTest" K30` → **RED**,变红恰为 `testACancelBeforeTheExecutorExistsStillReachesIt`、`testACancelThatCannotTakeEffectReportsTheRealResult`(19 条中 2 失败);`PLUGIN-REVERT OK`;
  - `plugin-revert "OdExecServiceTest" K19` → **RED**(19 条中 3 失败:`testCancelStopsTheRunningStatement`、`testOneStatementAtATime`、`testACancelBeforeTheExecutorExistsStillReachesIt`);`PLUGIN-REVERT OK`。
- 下一步:`plugin-ut … sr1b-green`(期望 **91/0**)→ `OdExecServiceTest` 再跑 2 遍(期望各 19/0)→ `plugin-build sr1b` → 写"待审查 sr1b"。
- 需要决定:无
- 已读 notes 到:N43

## 2026-11-22 01:48 sr1b 绿:91 例全过,OdExecServiceTest 三遍一致
- 进度:80%(sr1b 整改),当前步骤:9.4 第 4 步 plugin-build sr1b
- 做了:`plugin-ut "…13 类…" sr1b-green` → **Tests run: 91, Failures: 0, Errors: 0, Skipped: 0**,BUILD SUCCESS(比 sr1 的 89 多 2 例,与 N42 一致);`OdExecServiceTest` 单跑 `sr1b-green-2`、`-3` 均 **19/0**,BUILD SUCCESS,三遍一致。日志 `/tmp/b12-sr1b-green.log`、`/tmp/b12-sr1b-green23.log`。
- 下一步:`plugin-build sr1b`(期望同 8.4:CONTENTS 3 文件、unrelocated 0、fe classes 0、记 sha256)→ 写"待审查 sr1b"。
- 需要决定:无
- 已读 notes 到:N43

## 2026-11-22 01:49 sr1b 构建完成,写"待审查 sr1b"
- 进度:100%(sr1b 整改),当前步骤:9.4 全部完成,待命等审查
- 做了:`plugin-build sr1b`(01:48:47 起)→ rc=0;**unrelocated 0、fe classes 0**;CONTENTS **3 个文件**:`od-runtime-collector.jar`(30,461,717 B)、`plugin.properties`(389 B)、`od-runtime-collector.conf`(1,155 B);zip sha256 前缀 **dbd84c678956494c**。日志 `/tmp/b12-plugin-build-sr1b.log`。
  9.4 小结:sync 69 → K30 先红(恰为两个新用例)、K19 重跑红 → plugin-ut **91/0**(`OdExecServiceTest` 三遍 19/0)→ `plugin-build sr1b` rc=0。未安装、未提交、未去开发环境。
- 下一步:**待审查 sr1b**;继续每 5 分钟读 notes-b12。
- 需要决定:无
- 已读 notes 到:N43

## 2026-11-22 02:02 SR1 审查 r2 通过,插件已提交(未 push)
- 进度:100%(第 12 批 SR1),当前步骤:提交完成,待命
- 做了:已读 N44(`review-b12-SR1-r2.md` 通过;按 Q-SR1-6 提交插件,一个提交,范围只 `contrib/od-runtime-collector/`;不加 BE/、partitioned_db/、handbook、drafts-p2;不 amend、不 push)。两个"已清空"的旧文件 `OdExecProbeService.java`、`K0Samples.java` 在本机是未跟踪(整个目录都是新目录),`git rm` 不适用,已在暂存前直接删除。暂存后核对:48 个文件、全部在 `contrib/od-runtime-collector/` 下、`target/` 未进(目录自带 .gitignore);proto sha256 = `d7f4662c14535d2389d2a96bf494730b1371c1d4055810b54287deb6e0b9b1e4`,与 PROTOCOL 记的版本 1 一致。提交:`b9edff78f1c`(标题按 N44,正文写 proto 版本/sha256 与 D1191、D1212、D1213、D1214、D1215)。
```
b9edff78f1c [Enhancement] od-runtime-collector: od execution entry plugin (OdExec gRPC, SR1)
910457dd2bd [Enhancement] VariablePriorityTest: stub the directory lookup for the ephemeral external user test
b493e1bce1a [Enhancement] EXECUTE AS EXTERNAL USER: exact directory spelling, host must be %, tell an unavailable directory from an absent user
--- git show --stat HEAD | tail -5
 .../test/resources/k0a/show-processlist.packets    |  20 +
 .../resources/k0a/show-running-queries.packets     |  16 +
 .../src/test/resources/k0a/types-cast.packets      |  14 +
 .../src/test/resources/k0a/types-table.packets     |  16 +
 48 files changed, 5566 insertions(+)
--- git status --porcelain -- contrib/od-runtime-collector
(空)
```
- 下一步:hpdev 上的两个旧文件按 N44 先不管(SR2 处理);继续每 5 分钟读 notes-b12,等后续批次。
- 需要决定:无
- 已读 notes 到:N44

## 2026-11-22 02:22 SR1 回报平台,SR2 待命
- 进度:100%(第 12 批 SR1),当前步骤:待命,等 audit-b12 第 10 节
- 做了:已读 N45——需求负责人已核对提交 `b9edff78f1c`(48 个文件都在 `contrib/od-runtime-collector/` 下,proto sha256 `d7f4662c…`),并把 HEAD 回报平台需求负责人。**SR2** 范围见施工说明第 8 节,审计代理写代码,交付 `audit-b12` 第 10 节(构建名 **sr2**);我继续待命,期间源码冻结。
- 下一步:待命;继续每 5 分钟读 notes-b12,等第 10 节交付后按清单执行。
- 需要决定:无
- 已读 notes 到:N45

## 2026-11-22 03:25 sr2 sync + 清理 + 先红 19 轮完成,跑 sr2-green
- 进度:45%(sr2),当前步骤:10.4 第 4 步 plugin-ut
- 做了:已读 N46(审计交付 SR2:运行中采样、GetProfile、Kafka QUERY_TERMINAL/PROGRESS_SNAPSHOT、Outcomes 一处规则、`plugin-prune`;sync 91、plugin-ut 122、清单号 `427d7610e2ec`)与 N47(放行 hpdev;清单号与两个文件完全一致即视为同意清理;10.5 现场等 N48;od-zookeeper 已 healthy,Q-SR2-6 不用定)。执行:
  - `sync` + `sync --check` → **files 91**,SYNC OK(contrib 72 + toggle 9 + fe 10);
  - `plugin-prune`(只读)→ `STALE K0Samples.java`、`STALE OdExecProbeService.java`,**PRUNE LIST 2 个文件,清单号 427d7610e2ec**,与 N47 完全一致 → 视为同意,`plugin-prune --delete` → 两行 `removed`,末行 `PRUNE OK`;
  - 先红 19 轮(K30 重跑 + K31–K48):**19 个 `=== Kx`、19 条 `PLUGIN-REVERT OK`、23 条 `RED`**(K32–K34、K40 各两个类),无 `NOT RED`/`STOP`/编译错误;日志 `/tmp/b12-sr2-reverts.log`。
- 下一步:`plugin-ut` 19 类(期望 **122/0**,不跑 K0Driver)→ `OdExecServiceTest,RuntimeCollectorTest,EventSenderTest` 再跑 2 遍(期望各 **31/0**)→ `plugin-build sr2` → `plugin-k0-pack sr2 sr2` → 复制 `sr2-pack` 并 `sha256sum -c` → 写"待现场 sr2"。
- 需要决定:无
- 已读 notes 到:N47

## 2026-11-22 03:26 sr2 绿:122 例全过,三线程类两遍一致
- 进度:60%(sr2),当前步骤:10.4 第 6 步 plugin-build sr2
- 做了:`plugin-ut` 19 类 `sr2-green` → **Tests run: 122, Failures: 0, Errors: 0, Skipped: 0**,BUILD SUCCESS(逐类:OdExecServiceTest 22、RuntimeEventsTest 7、OutcomesTest 5、RedactorTest 3、EventSenderTest 2、ProfileDigestTest 4、RuntimeCollectorTest 7,其余 12 类同 sr1b);`plugin-ut "OdExecServiceTest,RuntimeCollectorTest,EventSenderTest"` 跑 `sr2-green-2`、`-3` 均 **31/0**,BUILD SUCCESS,与首轮一致。日志 `/tmp/b12-sr2-green.log`、`/tmp/b12-sr2-green23.log`。
- 下一步:`plugin-build sr2`(期望 CONTENTS 3、unrelocated 0 含 org/apache/kafka、fe classes 0)→ `plugin-k0-pack sr2 sr2` → 复制 `$PLAN/b12/sr2-pack/` 并 `sha256sum -c` → 写"待现场 sr2"(贴 zip sha256)。
- 需要决定:无
- 已读 notes 到:N47

## 2026-11-22 03:27 sr2 构建完成,打包中
- 进度:75%(sr2),当前步骤:10.4 第 7 步 plugin-k0-pack sr2 sr2
- 做了:`plugin-build sr2`(03:26:54 起)→ rc=0;**unrelocated 0、fe classes 0**;CONTENTS 3 个文件:`od-runtime-collector.jar`(30,502,816 B)、`plugin.properties`(389 B)、`od-runtime-collector.conf`(1,155 B);zip sha256 前缀 **a6885f9b180df38c**。日志 `/tmp/b12-plugin-build-sr2.log`。
- 下一步:`plugin-k0-pack sr2 sr2` 完成 → 校验 `$PLAN/b12/sr2-pack/SHA256` → 写"待现场 sr2"(贴 zip sha256,等 N48 时段)。
- 需要决定:无
- 已读 notes 到:N47

## 2026-11-22 03:29 sr2 打包完成,写"待现场 sr2"
- 进度:85%(sr2),当前步骤:10.4 全部完成,待 N48 现场时段
- 做了:`plugin-k0-pack sr2 sr2`(03:27:51 起)→ OK。产物在 `$PLAN/b12/sr2-pack/`,本机 `sha256sum -c SHA256` 两项均 OK:
  - `k0-driver.tgz` **28746333 B**,sha256 `7e9677c2abb789d0e8c2125251b3895c1c49d8b6e9f6f2bcde2281f66c9338a5`(driver lib jars 31 个)
  - `od-runtime-collector-sr2.zip` **27675565 B**,sha256 `3410ce7aac2fad66dd132cc40242d2a84e2b4a820326c20873557ec1c637153a`(base zip `a6885f9b180df38c02b0bde970fe2a06b02dc424795fed3dea29fdbfcde57fc5`)
  两者均 <50MB。日志 `/tmp/b12-pack-sr2.log`。
- 10.4 小结:sync 91 → prune 清单 `427d7610e2ec` 一致并清理 `PRUNE OK` → 先红 19 轮全红(19 OK/23 RED)→ plugin-ut **122/0**(三线程类两遍 31/0)→ `plugin-build sr2` rc=0(unrelocated 0、fe classes 0、CONTENTS 3)→ `plugin-k0-pack sr2 sr2` OK。未安装、未提交。
- 下一步:**待现场 sr2** —— 等需求负责人 N48 时段与人的确认后,按 10.5(沿用 B.1–B.11 与 8.5)执行;期间继续每 5 分钟读 notes。
- 需要决定:无
- 已读 notes 到:N47

## 2026-11-22 08:52 收到 D1216/N48/N49:10.8 第 1 项未完成,继续待命
- 进度:85%(sr2 已打包待现场),当前步骤:待命,等 10.8 第 1 项改完
- 做了:已读 N48(D1216:eventId 改用平台 RuntimeIds 的 sha256;gRPC keepalive 显式设置;sr2 先不进现场;等 10.8 后跑 sync → K49/K50 先红 → plugin-ut → `plugin-build sr2b` → `plugin-k0-pack sr2b sr2b`;共享 topic 现场要记 offset 起止)、审计在 notes 的新条目(编号误写为 N47:`audit-b12` **10.8**,keepalive 已改、`K50` 已加;eventId 第 1 项按指示停在核对,**代码未动、没有加 K49**)与 N49(平台确认样本第 24/25/28/29/30 行对不上不阻塞 SR2;测试样本用第 18 行;现场 SR2.md 要写明"样本第 25 行与 RuntimeIds 算法不符,原因未明,留给系统测试阶段")。
- 核对:`audit-b12` 10.8 末尾写明 sr2b 按现状的预期为 sync 91、plugin-ut **123**、先红只多 `K50`,并注明"第 1 项定下来之后会再加 K49 和对应用例"——**与 N48 的 K49+K50 清单不一致**;eventId 代码尚未改。
- 下一步:等审计按 N49 的 (a) 改完 eventId 并补 K49 后再执行 10.8 清单;期间不改代码、不构建。手里已有的 sr2 包(`sr2-pack`)保持不动,作废与否等指令。
- 需要决定:无(等审计交付;若希望先按"现状 123 例"跑一版 sr2b,请告知)
- 已读 notes 到:N49(含审计 10.8 条目)

## 2026-11-22 08:58 sr2b sync/prune 完成,先红 20 轮进行中
- 进度:30%(sr2b),当前步骤:10.8.2 第 3 步先红
- 做了:已读审计"N48 审计:D1216 第 1 项已改(sr2b 完整)"(eventId 用 RuntimeIds 算法,参数 nativeEventId=`<FE主机>:<srQueryId>:<sequence>`、attempt="0";测试样本用 etlmeta-m3 第 18 行与 contract-d108 第 5 行;**K49 新增、K31 删除**;第 24/25/28–30 行不改算法)与 **N50**(编号以靠后为准;按 **10.8.2** 执行,替换 10.4 第 1/3/4 步;sync 92、先红 20 轮、plugin-ut 123、`plugin-build sr2b`、`plugin-k0-pack sr2b sr2`)。
  - `sync` + `sync --check` → **files 92**,SYNC OK(contrib 73 + toggle 9 + fe 10,多 `contract-d108-samples.jsonl`);
  - `plugin-prune` → `PRUNE OK: hpdev 插件目录里没有本机已删的文件`(无残留,无需再删,与 N50 一致);
  - 因 10.8.2 第 5 步要求 `b12/sr2-pack/` 为空,把上一次 sr2 的包**移到** `b12/sr2-pack-before-sr2b/`(未删除),`sr2-pack/` 现为空。
- 下一步:先红 20 轮(K30、K32–K48、K49、K50)→ plugin-ut 19 类(期望 **123/0**)→ 三线程类两遍(31/0)→ `plugin-build sr2b` → `plugin-k0-pack sr2b sr2` → 写"待现场 sr2b"。
- 需要决定:无
- 已读 notes 到:N50(含审计"N48 …已改"条)

## 2026-11-22 09:21 sr2b 先红 20 轮全部完成,跑 sr2b-green
- 进度:55%(sr2b),当前步骤:10.8.2 第 4 步 plugin-ut
- 做了:20 轮先红全部跑完(轮次 K30、K32–K48、K49、K50;K31 已删):**20 个 `=== Kx`、20 条 `PLUGIN-REVERT OK`、24 条 `RED`**,无 `NOT RED`/`STOP`/编译错误。K49 变红的是 `RuntimeEventsTest`(7 条中 1 失败,即 `testTheEventIdIsTheAlgorithmOfRuntimeIds`);K50 变红的是 `CollectorConfigTest`(14 条中 2 失败:`testDefaults`、`testTheKeepAlivePolicy`),与 10.8.2 一致。日志 `/tmp/b12-sr2b-reverts.log`。
- 下一步:`plugin-ut` 19 类(期望 **123/0**)→ `OdExecServiceTest,RuntimeCollectorTest,EventSenderTest` 两遍(期望各 31/0)→ `plugin-build sr2b` → `plugin-k0-pack sr2b sr2` → 写"待现场 sr2b"。
- 需要决定:无
- 已读 notes 到:N50

## 2026-11-22 09:22 sr2b 绿:123 例全过,三线程类两遍一致
- 进度:65%(sr2b),当前步骤:10.8.2 第 5 步 plugin-build sr2b
- 做了:`plugin-ut` 19 类 `sr2b-green` → **Tests run: 123, Failures: 0, Errors: 0, Skipped: 0**,BUILD SUCCESS;`plugin-ut "OdExecServiceTest,RuntimeCollectorTest,EventSenderTest"` 的 `sr2b-green-2`、`-3` 均 **31/0**,BUILD SUCCESS。日志 `/tmp/b12-sr2b-green.log`、`/tmp/b12-sr2b-green23.log`。
- 下一步:`plugin-build sr2b`(期望同 10.4 第 6 步)→ `plugin-k0-pack sr2b sr2`(成对到空的 `sr2-pack/`)→ 复制校验 → 写"待现场 sr2b"。
- 需要决定:无
- 已读 notes 到:N50

## 2026-11-22 09:23 sr2b 构建完成,打包中
- 进度:80%(sr2b),当前步骤:10.8.2 第 5 步 plugin-k0-pack sr2b sr2
- 做了:`plugin-build sr2b`(09:23:05 起)→ rc=0;**unrelocated 0、fe classes 0**;CONTENTS 3 个文件:`od-runtime-collector.jar`(30,504,245 B)、`plugin.properties`(389 B)、`od-runtime-collector.conf`(1,314 B,已含 keepalive 两个键);zip sha256 前缀 **4b8bba7bed9a1773**。日志 `/tmp/b12-plugin-build-sr2b.log`。
- 下一步:`plugin-k0-pack sr2b sr2` → 本机 `sha256sum -c` → 写"待现场 sr2b"(贴 zip sha256)。
- 需要决定:无
- 已读 notes 到:N50

## 2026-11-22 09:25 sr2b 打包完成,写"待现场 sr2b"
- 进度:100%(sr2b),当前步骤:10.8.2 全部完成,待现场时段通知
- 做了:`plugin-k0-pack sr2b sr2`(09:24:03 起)→ OK。产物在 `$PLAN/b12/sr2-pack/`(旧的 sr2 包已在 `sr2-pack-before-sr2b/` 保留),本机 `sha256sum -c SHA256` 两项均 OK:
  - `k0-driver.tgz` **28750581 B**,sha256 `3a1a04bd0ed4bcaa7128ca8a0f88bad4859ab03afd6327a92ead65bd453623f2`(driver lib jars 31)
  - `od-runtime-collector-sr2.zip` **27676961 B**,sha256 `f86f916fc8e87c8fc0fdb98cbb14202f73af13a75f54896d7e1a1217e904f06c`(base zip `4b8bba7bed9a17731c6f336bcb3aff0f87625047bfcf61066822ce23954088db`)
  两者均 <50MB。日志 `/tmp/b12-pack-sr2b.log`。
- 10.8.2 小结:sync 92 → prune 无残留 → 先红 20 轮全红(20 OK/24 RED;K49 `testTheEventIdIsTheAlgorithmOfRuntimeIds`、K50 `testDefaults`+`testTheKeepAlivePolicy`)→ plugin-ut **123/0**(三线程类两遍 31/0)→ `plugin-build sr2b` rc=0(unrelocated 0、fe classes 0、CONTENTS 3;conf 1,314 B 含 keepalive 两键)→ `plugin-k0-pack sr2b sr2` OK。未安装、未提交。
- 下一步:**待现场 sr2b** —— 等需求负责人写下一条时段通知后按 10.5(只改 T6 第 1 条的 eventId 期望:64 位十六进制并可按 5 参数反算)执行;现场 SR2.md 要写明"样本第 25 行与 RuntimeIds 算法不符,原因未明,留给系统测试阶段",并记共享 topic 写入 offset 起止。
- 需要决定:无
- 已读 notes 到:N50

## 2026-11-22 09:27 收到 N51:sr2b 已核对,等 N52 时段
- 进度:100%(sr2b 构建侧),当前步骤:待命,等现场时段
- 做了:已读 N51——需求负责人核对了 09:21–09:25 的记录(先红 20 轮、123 例、构建与打包均属实;`sr2-pack` 的 `sha256sum -c` 复跑两项 OK),并已向主会话申请开发环境时段(70 分钟);**批准前不要动环境**,批准后写 N52。现场按 10.5 执行,另有三处更新:①T6 第 1 条的 eventId 期望改为"64 位十六进制,并能按 RuntimeIds 5 参数反算",10.5 原文本格式作废;②offset 要记 before/after 两次(P13 装插件前记一次;R 组卸载后用同样的 GetOffsetShell 再记一次,存 `sr2-offsets-before.txt`/`sr2-offsets-after.txt`);③SR2.md 写明"样本第 25 行与 RuntimeIds 算法不符,原因未明,留给系统测试阶段"。已核对 10.5 的 P10–P13、T1–T8、R8、C6 与 STOP 清单,准备好现场命令。
- 下一步:待命;等 N52。期间不动开发环境、不改代码。
- 需要决定:无
- 已读 notes 到:N51

## 2026-11-22 09:36 SR2 现场:P1–P13 通过,W1–W2 完成,W3 安装中
- 进度:15%(SR2 现场),当前步骤:W3 INSTALL PLUGIN(超过 120 s,转后台等待)
- 做了:已读 **N52**——时段已批准(70 分钟,从 P1 起算);动手条件:B.3 + P10–P13 全部符合;写入只限 INSTALL/UNINSTALL、不重启 FE、`docker start` 现有 od-kafka(od-kafka-init 不动)、root 只读;共用 topic 写事件按 D1216 A,不建专用 topic;不测 KILL QUERY;结束 UNINSTALL + C1–C6、od-kafka 恢复原状、贴 offset 前后与 T 组摘要、FE/CN/HMS 保持运行、写"SR2 现场完成,环境已复原"。
  - P1 `Up 10 hours (healthy)`;P2 三个补丁 jar PASS;P3 JDK 17.0.20.1、用户 root;
  - P4/P9 冒烟通过(登录容器 od-hms);
  - P5–P8:只有 builtin 插件、快照已存、目录不存在且 9070 refused、`plugin_dir=/opt/starrocks/fe/plugins`;
  - **P10**:od-zookeeper `Up 6 days (healthy)`;od-kafka `Exited (137) 7 days` → `docker start` 后 **30 s 变 healthy**(原状记在 `sr2-kafka-before.txt`);od-kafka-init 未动;
  - P11 topic `etlmeta_runtime_events` 3 分区存在;P12 FE→kafka:9092 `open`;
  - **P13** 装入前 offset:`0:124449`、`1:129484`、`2:123880`(`sr2-offsets-before.txt`);
  - W1 zip sha256 = `f86f916f…4f06c`(与 pack 一致);W2 令牌 `-r-------- 1 0 0`。
- 下一步:W3 完成 → W4 9070 与 fe.log relocate 检查 → W5 驱动 → T1–T8 → R1–R4 + R8 + offset after → C1–C6 → 写现场记录与完成条。
- 需要决定:无
- 已读 notes 到:N52

## 2026-11-22 09:42 SR2 现场完成,环境已复原
- 进度:100%(SR2 现场),当前步骤:全部完成,待命
- 做了:按 N52 在开发环境跑完 10.5 + P10–P13,记录在平台 `.scratch/engine-run-metrics/k0/SR2.md`,原始输出 `k0b-sr2/`。**写入 offset**:before `0:124449` `1:129484` `2:123880`;after `0:124455` `1:129490` `2:123885`,**差值 +6/+6/+5 = 17 条**。
  - W3 安装成功(首次加载 >120 s,转后台等待);W4 9070 open;fe.log relocate 类错误 0。
  - T1 两条都 SUCCEEDED:8 条 PROGRESS(cpu_nanos 递增;seq 7 起带 percent、6 operators)、final percent 100.0、PROFILE try=1 即 `profile_available=true` 且有 top_operators;sleep(15) 有 1 条 PROGRESS。
  - T2 FAILED(`Unknown database 'no_such_db_zz'`)/ TIMEOUT(`ERR_TIMEOUT … timeout of 1 seconds`);T3 CANCELED(`od cancel 731183fa`,`CANCEL_TO_END_MS 1022`,之后 after_cancel SUCCEEDED);T4 两条 FAILED 且错误原文无 `K0secret`;T5 两条直连成功。
  - T6 Kafka:17 条 STARROCKS 事件(9 od + 8 直连)。符合:key=queryId、eventId 为 64 位十六进制且按 5 参数反算一致、DIRECT 的 user=root 且无 progress、`EXECUTE AS`/`K0secret`/SQL 片段 grep 均 0、顶层键顺序与样本第 25 行一致。
  - **发现(不属 STOP)**:F1 T1 第一条 `438e4291…`(count(*))没有 QUERY_TERMINAL(两次消费都没有,只有 PROGRESS_SNAPSHOT);F2 FAILED/TIMEOUT/CANCELED 缺顶层 `errorMessage`(只在 `payload.starrocks`);F3 T7 的 `SHOW PLUGINS` Properties 为 `{}`,看不到 `od_kafka_sent/dropped/failed/waiting`;F4 观察:`profileAvailable`/`progress.percent` 在 `payload.starrocks`,`topOperators` 项内无 metrics。SR2.md 已按要求写明"样本第 25 行与 RuntimeIds 算法不符,原因未明,留给系统测试阶段"。
  - R1–R4 全部 rc=0;**R8** od-kafka 已 `docker stop` 恢复;C1 diff 空;C2 五路径不存在、9070 refused;C3 config/auth diff 均空;C4 冒烟通过;C5 `Up (healthy)`;C6 od-kafka `Exited (143)`(原 `Exited (137)`,停止状态一致,退出码不同)。FE/CN/HMS 保持运行,FE 未重启。
- 下一步:待命;等 SR2 审查或平台定 F1–F4。
- 需要决定:无
- 已读 notes 到:N52

## 2026-11-22 09:52 收到 SR2 现场审查 r1:整改 R2-1/R2-2,待命等 10.9
- 进度:100%(SR2 现场),当前步骤:待命,等 audit-b12 第 10.9 节(sr2c)
- 做了:已读 N53(`review-b12-SR2-r1.md`):09:42 记录已核对属实(offset 差 17 条、复原 diff、od-kafka 恢复、FE 未重启)。**F1 成立**要整改(T1 第一条 count(*) 未发 QUERY_TERMINAL,FE 审计有记录、插件无日志;审计代理整改);**F2 不成立**——事件的 `payload` 顶层有 `errorMessage`,与 `payload.starrocks.errorMessage` 相同;**F4 也不是问题**;**F3 成立**,作为建议 R2-2(计数要能观察到)。已按 N53 更正平台 `.scratch/engine-run-metrics/k0/SR2.md`:T6 第 2 条改为"符合"、第 3 条改为"符合"并注明初稿看错层级(事件顶层没有、`payload` 顶层有)、删去 F2 与 F4、F3 标为"建议(计数要能观察到)"。整改由审计代理做,**我继续待命**,收到 10.9 后按清单执行(sr2c)。
- 下一步:待命;继续每 5 分钟读 notes-b12。
- 需要决定:无
- 已读 notes 到:N53

## 2026-11-22 10:03 收到 N54/N55/N56 与审计 10.9:sr2c 已开工
- 进度:25%(sr2c),当前步骤:10.9.7 先红 9 轮进行中
- 做了:已读 N53 之后的四条——审计交付 **10.9**(F1 原因:FE `AuditEventProcessor` 每 60 s 才刷新插件列表,INSTALL 后首分钟内的审计语句事件不会交给插件;438e4291 正好落在这一分钟里;改法:Terminal 后 30 s 无审计事件就补发、每条只发一条、profile/构建异常照发、所有丢弃/失败计数并写 WARN、每 60 s 有变化写一行计数)、N54(放行 sr2c)、**N55(暂缓,平台三点要求要补进 10.9)**、N56(N55 解除,按 **10.9.7** 执行:sync 92、先红 9 轮 K43/K45/K51–K57、plugin-ut **130**、三连跑类 **38/0**、`plugin-build sr2c`、`plugin-k0-pack sr2c sr2`)。审计补充:补发路径的 `payload.errorMessage`(K56)、两条路径 eventId 对齐(只取一次 terminal sequence、od 一律用登记时的 srQueryId;K57)、竞态单测。
  - 已把 `b12/sr2-pack/` 里 sr2b 的包移到 `b12/sr2-pack-before-sr2c/`(未删除),`sr2-pack/` 现为空;
  - `sync` + `sync --check` → **files 92**,SYNC OK。
- 下一步:先红 9 轮 → plugin-ut 19 类(130/0)→ 三连跑两遍(38/0)→ `plugin-build sr2c` → `plugin-k0-pack sr2c sr2` → 写"待现场 sr2c"。
- 需要决定:无
- 已读 notes 到:N56(含审计 10.9/补充条)

## 2026-11-22 10:14 sr2c 先红 9 轮全部完成,跑 sr2c-green
- 进度:50%(sr2c),当前步骤:10.9.7 第 3 步 plugin-ut
- 做了:9 轮先红全部跑完(K43、K45、K51–K57):**9 个 `=== Kx`、9 条 `PLUGIN-REVERT OK`、10 条 `RED`**(K51 一轮同时撤 `RuntimeCollectorTest` 与 `OdExecServiceTest`),无 `NOT RED`/`STOP`/编译错误。K51 的红是 36 条中 4 失败(RuntimeCollectorTest 3 + OdExecServiceTest 1);K55 是 OdExecServiceTest 23 条中 1 失败;K43/K45/K52 各 2 失败,K53/K54/K56/K57 各 1 失败。日志 `/tmp/b12-sr2c-reverts.log`。
- 下一步:`plugin-ut` 19 类(期望 **130/0**)→ 三连跑两遍(期望各 38/0)→ `plugin-build sr2c` → `plugin-k0-pack sr2c sr2` → 写"待现场 sr2c"。
- 需要决定:无
- 已读 notes 到:N56

## 2026-11-22 10:16 sr2c 绿:130 例全过,三连跑两遍 38/0
- 进度:70%(sr2c),当前步骤:10.9.7 第 4 步 plugin-build sr2c
- 做了:`plugin-ut` 19 类 `sr2c-green` → **Tests run: 130, Failures: 0, Errors: 0, Skipped: 0**,BUILD SUCCESS;`plugin-ut "OdExecServiceTest,RuntimeCollectorTest,EventSenderTest"` 的 `sr2c-green-2`、`-3` 均 **38/0**,BUILD SUCCESS。日志 `/tmp/b12-sr2c-green.log`、`/tmp/b12-sr2c-green23.log`。
- 下一步:`plugin-build sr2c` → `plugin-k0-pack sr2c sr2` → 本机 `sha256sum -c` → 写"待现场 sr2c"。
- 需要决定:无
- 已读 notes 到:N56

## 2026-11-22 10:17 sr2c 构建完成,打包中
- 进度:85%(sr2c),当前步骤:10.9.7 第 4 步 plugin-k0-pack sr2c sr2
- 做了:`plugin-build sr2c`(10:16:37 起)→ rc=0;unrelocated 0、fe classes 0;CONTENTS 3 个文件:`od-runtime-collector.jar`(30,506,948 B)、`plugin.properties`(389 B)、`od-runtime-collector.conf`(1,314 B);zip sha256 前缀 **e27bde2f36b75298**。日志 `/tmp/b12-plugin-build-sr2c.log`。
- 下一步:`plugin-k0-pack sr2c sr2` → `sha256sum -c` → 写"待现场 sr2c"(贴 zip sha256)。
- 需要决定:无
- 已读 notes 到:N56

## 2026-11-22 10:18 sr2c 打包完成,写"待现场 sr2c"
- 进度:100%(sr2c 构建侧),当前步骤:10.9.7 全部完成,待现场时段通知
- 做了:`plugin-k0-pack sr2c sr2`(10:17:36 起)→ OK。产物在 `$PLAN/b12/sr2-pack/`(sr2b 的包在 `sr2-pack-before-sr2c/` 保留),本机 `sha256sum -c SHA256` 两项均 OK:
  - `k0-driver.tgz` **28757610 B**,sha256 `3e967503d99c85ef7d1b32b2714c473644e30ec76155aaac68b987e1b9840931`(driver lib jars 31)
  - `od-runtime-collector-sr2.zip` **27679427 B**,sha256 `749b2b53ee85758c5f5668cbae9c1e9f1ea22a2a52563586fb64e8439ca8820b`(base zip `e27bde2f36b7529827921d8aa051bea9723f76f848b07fe1dd510048dfea0cc5`)
  两者均 <50MB。日志 `/tmp/b12-pack-sr2c.log`。
- 10.9.7 小结:sync 92 → 先红 9 轮全红(K43、K45、K51–K57;9 OK/10 RED)→ plugin-ut **130/0**(三连跑两遍 38/0)→ `plugin-build sr2c` rc=0(unrelocated 0、fe classes 0、CONTENTS 3)→ `plugin-k0-pack sr2c sr2` OK。未安装、未提交。
- 下一步:**待现场 sr2c** —— 按 10.9.7 的现场清单(F1a–F1e,只验证 F1 与计数日志,约 18 分钟)等时段通知;判据:每条 od 语句正好 1 条 QUERY_TERMINAL、失败事件 `payload.errorMessage` 与 starrocks 相同、eventId 可反算、F1d 有计数行。
- 需要决定:无
- 已读 notes 到:N56

## 2026-11-22 10:29 sr2c 复验完成,环境已复原(两处与 10.9.7 的字面差异见下)
- 进度:100%(sr2c 复验),当前步骤:全部完成,待命
- 做了:已读 **N57**(时段 35 分钟,P1 起算;写入范围同上次 SR2;步骤照 10.9.7 F1a–F1e,包用 `749b2b53…`;STOP 另加"缺结束事件/重复结束事件/失败语句缺 errorMessage/没有计数行";记录追加进平台 `SR2.md` 的 sr2c 一节)。按 10.9.7 跑完:
  - 前置 P1–P13 全符合;T0(INSTALL 完成)= **02:23:12Z**;
  - **F1a** 在 **T0+132 s** 才执行(F1b 在 02:26:13Z),都晚于 60 s 的插件列表刷新 → 两组走审计路径,`od_events_terminal_without_audit=0`,按 10.9.7 判定"原样记下即可,不算失败";补发路径改由 K51/K55/K56 单测覆盖;
  - **F1c 四条全符合**:8 条 od 语句每条正好 1 条 QUERY_TERMINAL、无重复;失败语句 `payload.errorMessage` 与 `payload.starrocks.errorMessage` 相同、成功的都没有;eventId 全部可按 5 参数反算;因都走审计路径,未观察到"补发事件缺 pendingTimeMs/returnRows/memCostBytes"这一条;
  - **F1d**:计数行存在且自洽(`od_events_terminal=8`、`od_kafka_sent=13`、dropped/failed/waiting_for_profile 均 0、`end_after_audit=8`、无 WARN),但**不在 fe.log/fe.warn.log,而在容器 stdout(`docker logs`)**(`fe.warn.log` 不存在、`fe.log` grep 为 0);按 10.9.7 字面"在 fe.log 和 fe.warn.log 里 grep"算不符,按"有计数行"这条 STOP 判据算未命中;
  - 回滚与核对:offset before `0:124455/1:129490/2:123885` → after `0:124460/1:129495/2:123888`(**+5/+5/+3 = 13**,与 `od_kafka_sent=13` 一致);R1–R4 rc=0;**R8** od-kafka 已 stop;C1/C3 diff 空;C2 四路径不存在、9070 refused;C4 冒烟通过;C5 `Up (healthy)`;C6 `Exited (143)`(before 也是 `Exited (143)`);FE 未重启,FE/CN/HMS 保持运行。记录已追加进 `SR2.md` 的 sr2c 一节。
- 下一步:待命;等需求负责人对以下两点的判断。
- 需要决定:①F1a 因串行等待只落在 T0+132 s,没覆盖补发路径,是否需要在下一时段重跑 F1a(可利用同一包);②计数行写在容器 stdout 而非 fe.log/fe.warn.log,是否算通过(若要写进 fe.log 需要审计改 logger 配置)。
- 已读 notes 到:N57

## 2026-11-22 10:43 收到 N58/N59:sr2c 补测开始(W1/W2/W5 已前置)
- 进度:20%(sr2c 补测),当前步骤:等安装完成后的 60 s 连续段
- 做了:已读 N58(复验结果核对通过;①补发路径要补测,做法:驱动包与令牌在 INSTALL 之前放好,INSTALL 完成后 20 s 内开始第一轮、整个连续段 60 s 内跑完,判定 `od_events_terminal_without_audit>0` 且每条语句仍正好 1 条结束事件,未触发则如实记录不算失败;②计数行在容器 stdout **算通过**,该容器 FE 日志本来就输出到 stdout)与 N59(时段 20 分钟已批,P1 起算,同一包不重建;STOP 另加"补发未触发——如实记录,不靠拖时间制造")。
  - 前置:P1 `Up (healthy)`;od-zookeeper Up;od-kafka `Exited (143)` → start 后 30 s healthy;topic 存在;FE→Kafka `open`;`SHOW PLUGINS` 只有 builtin;`/opt/od-k0`、`/tmp/od-k0-driver` 不存在、9070 refused;offset before `0:124460/1:129495/2:123888`;
  - **W1/W2/W5 已在 INSTALL 之前完成**:zip sha256 `749b2b53…8820b`;令牌 `-r-------- 1 0 0`;驱动 31 个 jar。
- 下一步:安装完成记 T0 → 20 s 内起跑、60 s 连续 `DRV sr2c-first` → 等 40 s 消费 Kafka → 核对补发与事件唯一性 → 计数行 → R/C + offset after → 写"sr2c 补测完成,环境已复原"并追加进 `SR2.md`。
- 需要决定:无
- 已读 notes 到:N59

## 2026-11-22 10:46 sr2c 补测完成,环境已复原(补发未触发,如实记录)
- 进度:100%(sr2c 补测),当前步骤:全部完成,待命
- 做了:T0(INSTALL 完成)= **02:43:10Z**;第 1 轮在 **+0 s** 起跑,连续 16 轮跑到 **+65 s**(32 条 od 语句:每轮 1 成功 + 1 失败)。
  - **补发路径没有触发**:计数 `od_events_terminal=32`、**`od_events_terminal_without_audit=0`**、`od_events_end_after_audit=32`、`od_events_late_audit=0`、`od_kafka_sent=32`、dropped/failed=0;32 条全部走审计路径。按 N58/N59 如实记录,不算失败(未做任何拖时间/调等待)。
  - 观察(供审计):上一时段的插件在 02:23 已装过一次,`AuditEventProcessor` 的 60 s 轮询在那之后已刷新过列表;本次 02:43 重新 INSTALL 后审计事件立刻可达,所以 20 s 内开始的语句也走审计。机制待审计看代码确认。
  - 事件唯一性:32 条语句**每条正好 1 条** QUERY_TERMINAL,无缺失、无重复。
  - offset before `0:124460/1:129495/2:123888` → after `0:124471/1:129506/2:123898`(**+11/+11/+10 = 32**,与 `sent=32` 一致)。
  - 计数行在容器 stdout(`docker logs`),02:45:10 一行即上述值;无 WARN。
  - R1–R4 rc=0;**R8** od-kafka 已 stop;C1 与复验前快照 diff 空;C2 四路径不存在、9070 refused;C3 config/auth diff 均空;C4 冒烟通过;C5 `Up (healthy)`;C6 `Exited (143)`(同 before);FE 未重启,FE/CN/HMS 保持运行。
  - 记录已追加进平台 `SR2.md` 的 sr2c 补测一节;原始输出 `k0b-sr2c-retest/`。
- 下一步:待命;等需求负责人对"补发未触发"的判断或后续批次。
- 需要决定:无
- 已读 notes 到:N59

## 2026-11-22 10:52 SR2 审查 r2 通过,插件已提交(未 push)
- 进度:100%(第 12 批 SR2),当前步骤:提交完成,待命
- 做了:已读 N60(`review-b12-SR2-r2.md` 通过;补测按 N59 如实记录"补发未触发",补发路径只有单测覆盖,记为已知残留留给系统测试)。提交前核对:`git status --porcelain -- fe be gensrc` 为空;`contrib/od-runtime-collector/` 下 30 个改动(20 新增/2 个新目录、10 修改);proto sha256 仍 `d7f4662c…`。`git add contrib/od-runtime-collector` 后 35 个暂存文件(30 个改动 + 新目录里的 5 个资源文件),全部在该目录下、`target/` 未进。提交:`a3cf30b8e3d`(标题按 N60,正文含 proto 版本/sha256、D1195/D1215/D1216、RuntimeIds eventId 算法、60 s 审计列表刷新与 30 s 补发、keepalive 显式设置)。
```
a3cf30b8e3d [Enhancement] od-runtime-collector: runtime sampling, GetProfile and Kafka runtime events (SR2)
b9edff78f1c [Enhancement] od-runtime-collector: od execution entry plugin (OdExec gRPC, SR1)
910457dd2bd [Enhancement] VariablePriorityTest: stub the directory lookup for the ephemeral external user test
--- git show --stat HEAD | tail -5
 .../resources/platform-runtime-events/README.txt   |  14 +
 .../contract-d108-samples.jsonl                    |  10 +
 .../etlmeta-m3-samples.jsonl                       |  30 ++
 .../runtime-schema-samples.jsonl                   |   9 +
 35 files changed, 3641 insertions(+), 46 deletions(-)
--- git status --porcelain -- contrib/od-runtime-collector
(空)
```
- 下一步:待命;继续每 5 分钟读 notes-b12,等 SR2 回报平台或后续批次。
- 需要决定:无
- 已读 notes 到:N60

## 2026-11-22 11:18 sr2c 的 zip 已交付
- 进度:100%(第 12 批 SR2 交付),当前步骤:完成,待命
- 做了:已读审计 N51(`cycle.sh plugin-fetch <stage> <本机目录> [sha256 前缀]`,前提 `sync --check` 通过;zip >50MB、目标已有同名文件、前缀不符都 STOP;先传 `.part`,两边 sha256 与字节数一致才改名;同时只读打印 plugin.properties 的 name/version/classname;说明见 `audit-b12` 10.10)与 **N61**(平台部署阶段要含 sr2c 的基础 zip,用 hpdev 上已验证的 `e27bde2f36b7…`,不重建)。执行 N61 给的命令:`plugin-fetch sr2c …/deploy/dev/starrocks/od-runtime-collector e27bde2f36b7529827921d8aa051bea9723f76f848b07fe1dd510048dfea0cc5` →
  - `SYNC OK: 92 个文件两边 sha256 一致`;
  - hpdev:27679324 字节,sha256 `e27bde2f36b7529827921d8aa051bea9723f76f848b07fe1dd510048dfea0cc5`;
  - plugin.properties 三行:`name=od_runtime_collector`、`version=1.0.0`、`classname=com.onedata.sr.collector.OdRuntimeCollectorPlugin`;
  - 末行 `PLUGIN-FETCH OK`。
  本机核对:`sha256sum` 同一值,`ls -l` 27679324 字节;`git -C /home/app/workspaces/onedata-platform status --porcelain deploy/dev/starrocks/` 为空(该目录被 .gitignore 忽略)。未碰开发环境、未安装。
- 下一步:待命;继续每 5 分钟读 notes-b12。
- 需要决定:无
- 已读 notes 到:N61

## 2026-11-22 13:38 profile 原文已取(N63 只读时段)
- 进度:100%(V1 profile 取证),当前步骤:完成,待命
- 做了:已读 N62(V1 长查询 `profileAvailable=true` 但 `topOperators=[]`;审计在写"算子数为 0 也算未就绪"的修复)、审计 N52(`10.11`:只有 profile 为 null 才重试,有元素但认不出算子时得到非 null 空摘要 → 写成 available=true;改法:0 个算子也算未就绪、重试用完仍 0 则 available=false 并计数 `od_events_profile_empty`,GetProfile 同判定;K58–K60 先红、K43 重跑,sync 92、plugin-ut 134,构建名 sr2d)与 **N63**(只读 root 查询、15 分钟、不装卸不重启不 start;口令不打印不落盘;STOP:需要写入/安装/启动容器、od-kafka 不是 Exited、口令被打印)。执行:
  - 容器:FE `Up 2 hours (healthy)`、od-kyuubi `Up 32 minutes (healthy)`、**od-kafka `Exited (143)`**(符合);
  - 两个 V1 id 的 `SELECT get_query_profile(...)` 都取到原文(未淘汰),另跑了 20 亿行 `count(*), sum(generate_series % 7)`(只读,`enable_profile=true`,同会话取 `last_query_id()`)在结束后立刻/5 s/15 s 各取一次,同一会话再跑 `select 1` 作对照;样本全部原样存在 `b12/profile-samples/`:

| 文件 | 字节 | 行数 | 含 `plan_node_id=` | 含 `CommonMetrics` | Execution | Fragment | Pipeline |
|---|---|---|---|---|---|---|---|
| `01a201aa-…c7966.txt`(V1) | 9387 | 241 | 7 | 7 | 4 | 1 | 2 |
| `01a201ab-…a11f.txt`(V1) | 9376 | 241 | 7 | 7 | 4 | 1 | 2 |
| `01a201c2-…e867-t0.txt` | 9907 | 256 | 8 | 8 | 4 | 1 | 2 |
| `01a201c2-…e867-t5.txt` | 9907 | 256 | 8 | 8 | 4 | 1 | 2 |
| `01a201c2-…e867-t15.txt` | 9907 | 256 | 8 | 8 | 4 | 1 | 2 |
| `01a201c3-…46f9-short.txt`(对照) | 1 | 1 | 0 | 0 | 0 | 0 | 0 |

  前 3 个算子行原样(V1 两份相同):`        AGGREGATE_BLOCKING_SINK (plan_node_id=3):`、`        TABLE_FUNCTION (plan_node_id=2):`、`        PROJECT (plan_node_id=1):`;新长查询为 `AGGREGATE_BLOCKING_SINK (plan_node_id=4)`、`PROJECT (plan_node_id=3)`、`TABLE_FUNCTION (plan_node_id=2)`。树的层级为 `Query: → Execution: → Fragment 0: → Pipeline (id=0/1): → 算子`,与 `ProfileDigest.walk` 期望一致。
- **判定**:(i) 不成立——两份 V1 profile 都有 7 行带 `plan_node_id=` 的算子行;(ii) 也不成立——用插件正则 `^(.*?) \(.*?plan_node_id=([-0-9]+)\).*$` 逐行测试,所有算子行都匹配,0 条未匹配。结论:最终 profile 本身有算子、格式可识别;V1 的 `topOperators=[]` 更可能来自"取到的是运行中那份 profile"(非 null 但还没有算子),与审计 N52 的判断一致。对照的 `select 1` profile 为空(1 字节),原样记下。
- 下一步:待命,等审计按 10.11 交付(构建名 sr2d)后按清单执行;期间不改代码。口令未打印、未落盘,未做任何写入/安装/启动。
- 需要决定:无
- 已读 notes 到:N63

## 2026-11-22 13:52 审计交付 sr2d 清单,待需求负责人放行
- 进度:100%(V1 profile 取证),当前步骤:待命,等放行
- 做了:已读审计 **N53**(`audit-b12` 10.11):新增 `ProfileDigestRealSamplesTest`(把 FE 缩进文本读回成树再 walk;t0 算出 6 个 plan node / 原文 8 行算子,V1 算出 5 个 / 原文 7 行,id、名字、耗时与原文一致并按耗时排序;空 profile 算"未就绪"走重试,最后按 available=false 发);K61 防正则改坏;重试窗口建议改 12 次并加 Query State≠Running,**这次没改,等定**。已核对 **10.11.6** 清单:sync 期望 **97**(contrib 78、toggle 9、fe 10;多 5 个文件 = 3 份 profile 样本 + README + 新测试类)、先红 5 轮(K43、K58、K59、K60、K61)、plugin-ut **138**、三连跑类 **42/0**、`plugin-build sr2d`、写"待审查 sr2d";不装插件、不进开发环境。待确认项 Q-V1-1(按 plan node 合并 totalOperators/topOperators)、Q-V1-2(重试窗口)。
- 下一步:待命,等需求负责人的放行条后再按 10.11.6 执行;期间不改代码。
- 需要决定:无
- 已读 notes 到:N53(审计 10.11)

## 2026-11-22 14:03 sr2d 放行,sync 完成,先红 8 轮进行中
- 进度:20%(sr2d),当前步骤:10.11.7 第 2 步先红
- 做了:已读审计 **N54**(Q-V1-2 落地:就绪判定改为"有算子且 `Summary` 的 `Query State` 不是 `Running`",缺字段时只看算子数;重试 12×1 s,用完仍不就绪 → `available=false` + 计 `od_events_profile_empty` + WARN 写明次数与最后状态;GetProfile 同判定但不等待;Running 样本由 t0 改第 8 行得到并已注明;K62–K64 新增、K58 移到 `ProfileDigest.ready`;sync 97、plugin-ut 144)与 **N64**(放行 hpdev,按 **10.11.7** 执行:先红 8 轮 K43/K58–K64、plugin-ut 144、三连跑类 46/0、`plugin-build sr2d`;不进开发环境、不安装)。执行:
  - `sync` + `sync --check` → **files 97**(contrib 78、toggle 9、fe 10),SYNC OK。
- 下一步:先红 8 轮 → plugin-ut 20 类(期望 **144/0**)→ 三连跑两遍(46/0)→ `plugin-build sr2d` → 写"待审查 sr2d"。
- 需要决定:无
- 已读 notes 到:N64(含审计 N54)

## 2026-11-22 14:13 sr2d 先红 8 轮全部完成,跑 sr2d-green
- 进度:45%(sr2d),当前步骤:10.11.7 第 3 步 plugin-ut
- 做了:8 轮先红全部跑完(K43、K58–K64):**8 个 `=== Kx`、8 条 `PLUGIN-REVERT OK`、14 条 `RED`**(K58/K61/K62 各撤多个类),无 `NOT RED`/`STOP`/编译错误。日志 `/tmp/b12-sr2d-reverts.log`。
- 下一步:`plugin-ut` 20 类(含 `ProfileDigestRealSamplesTest`,期望 **144/0**)→ 三连跑两遍(46/0)→ `plugin-build sr2d` → 写"待审查 sr2d"。
- 需要决定:无
- 已读 notes 到:N64

## 2026-11-22 14:14 STOP(sr2d-green 2 例失败:测试取样在 audit-k0b.jsonl 里不存在)
- 进度:50%(sr2d),当前步骤:10.11.7 第 3 步失败,停下等回复
- 做了:先红 8 轮全红(K43、K58–K64;8 OK/14 RED)。`plugin-ut` 20 类(含 `ProfileDigestRealSamplesTest`)→ **Tests run: 144, Failures: 2, Errors: 0**,BUILD FAILURE。两条失败都在 `RuntimeCollectorTest`,原因相同:
```
[ERROR] RuntimeCollectorTest.testAProfileThatStaysRunningIsNotAvailable:508->withARunningProfile:487 no audit capture 01a201c2-74c3-7c00-bf91-7c5b7bd5e867 in audit-k0b.jsonl
[ERROR] RuntimeCollectorTest.testARunningProfileIsWaitedForTheFinishedOne:494->withARunningProfile:487 no audit capture 01a201c2-74c3-7c00-bf91-7c5b7bd5e867 in audit-k0b.jsonl
```
  本机核对:`RuntimeCollectorTest.withARunningProfile`(第 481 行)把 srQueryId 写死为 `01a201c2-74c3-7c00-bf91-7c5b7bd5e867`(正是今天 13:37 取证时那条 20 亿行查询),再调 `TestJson.audit(K0B, sr)` 在 `src/test/resources/k0-audit/audit-k0b.jsonl` 里按 `queryId` 查找;该样本文件里的 queryId 全部是 `01a1fecd-…`(K0b 时期),**没有任何 `01a201c2-…` 的行**;`audit-k0a.jsonl` 也是 0 条。即:测试引用的审计样本行从未被采集/提交。
- 下一步:停在 plugin-ut 这一步;**不构建、不改测试、不改样本**。三连跑两遍与 `plugin-build sr2d` 未做。
- 需要决定:①是否由审计补一条该 query 的审计行到 `k0-audit/audit-k0b.jsonl`(或把测试改用文件里已有的 id + 对应的 t0 样本);②若改用已有 id,需确认 `ProfileDigestRealSamplesTest.finalDigest/runningDigest` 与那份审计的 state/耗时一致。
- 已读 notes 到:N64

## 2026-11-22 14:52 STOP 解除,按 10.11.8 继续(K59/K62/K63 重跑)
- 进度:55%(sr2d),当前步骤:10.11.8 第 2 步重跑 3 轮先红
- 做了:已读审计 **N55**(两例失败是测试引用不存在的审计样本行,审计疏漏;改用 `audit-k0b.jsonl` 第 9 行 `cb497c72` 的真实成功 od 语句,注释写明审计行与 profile 是两个独立真实样本、测试不依赖 id/数值一致;已用脚本核对全部样本引用;main 代码 0 改动)与 **N65**(重新放行,按 **10.11.8** 替换 10.11.7:sync 97、重跑 3 轮先红 K59/K62/K63 且 **RED 输出里不能出现 `no audit capture`**、其余 K 不重跑、plugin-ut 144/0、三连跑两遍 46/0、`plugin-build sr2d`)。
  - `sync` + `sync --check` → **files 97**,SYNC OK;
  - K59、K62、K63 三轮重跑进行中。
- 下一步:3 轮 RED 且无 `no audit capture` → plugin-ut 20 类(144/0)→ 三连跑两遍(46/0)→ `plugin-build sr2d` → 写"待审查 sr2d"。
- 需要决定:无
- 已读 notes 到:N65(含审计 N55)

## 2026-11-22 14:56 3 轮重跑全红且无 "no audit capture",跑 sr2d-green2
- 进度:70%(sr2d),当前步骤:10.11.8 第 3 步 plugin-ut
- 做了:K59、K62、K63 三轮重跑:**3 个 `=== Kx`、3 条 `PLUGIN-REVERT OK`**,`no audit capture` **0 行**(与 N65 要求一致)。K59/K63 各在 `RuntimeCollectorTest` 19 中 2 失败;K62 撤改后 4 个类共 54 条里 5 失败(`OdExecServiceTest` 25/1、`ProfileDigestRealSamplesTest` 5/1、`ProfileDigestTest` 5/1、`RuntimeCollectorTest` 19/2)。日志 `/tmp/b12-sr2d-reverts2.log`。
- 下一步:`plugin-ut` 20 类(期望 **144/0**)→ 三连跑两遍(46/0)→ `plugin-build sr2d` → 写"待审查 sr2d"。
- 需要决定:无
- 已读 notes 到:N65

## 2026-11-22 14:58 sr2d 绿:144 例全过,三连跑两遍 46/0
- 进度:85%(sr2d),当前步骤:10.11.8 第 4 步 plugin-build sr2d
- 做了:`plugin-ut` 20 类 `sr2d-green2` → **Tests run: 144, Failures: 0, Errors: 0, Skipped: 0**,BUILD SUCCESS;`plugin-ut "OdExecServiceTest,RuntimeCollectorTest,EventSenderTest"` 的 `sr2d-green-2`、`-3` 均 **46/0**,BUILD SUCCESS。日志 `/tmp/b12-sr2d-green2.log`、`/tmp/b12-sr2d-green23.log`。
- 下一步:`plugin-build sr2d` → 写"待审查 sr2d"。
- 需要决定:无
- 已读 notes 到:N65

## 2026-11-22 14:59 sr2d 构建完成,写"待审查 sr2d"
- 进度:100%(sr2d),当前步骤:10.11.8 全部完成,待命
- 做了:`plugin-build sr2d`(14:58:58 起)→ rc=0;unrelocated 0、fe classes 0;CONTENTS 3 个文件:`od-runtime-collector.jar`(30,507,914 B)、`plugin.properties`(389 B)、`od-runtime-collector.conf`(1,314 B);zip sha256 前缀 **cb75ccc24c087421**。日志 `/tmp/b12-plugin-build-sr2d.log`。
  10.11.8 小结:sync 97 → STOP(2 例测试引用不存在的审计样本行)→ N55 修测试后重跑 K59/K62/K63 全红且无 `no audit capture` → plugin-ut **144/0**(三连跑两遍 46/0)→ `plugin-build sr2d` rc=0。未安装、未提交、未进开发环境。
- 下一步:**待审查 sr2d**;继续每 5 分钟读 notes-b12。
- 需要决定:无
- 已读 notes 到:N65

## 2026-11-22 15:11 sr2d 审查通过,插件已提交;sr2d 的 zip 已取回
- 进度:100%(第 12 批 sr2d),当前步骤:提交完成,待命
- 做了:已读 **N66**(`review-b12-SR2-r3.md` 通过;14:52–14:59 记录属实,14:14 的 STOP 处理得对)。提交前核对:`git status --porcelain -- fe be gensrc` 为空;proto sha256 仍 `d7f4662c…`;暂存 **12 个文件**(4 个修改:FeInternals/OdExecService/ProfileDigest/RuntimeCollector + 4 个测试文件 + `profile-samples/` 的 3 份样本与 README),全部在 `contrib/od-runtime-collector/` 下、无 `target/`。提交 **`9713bdb6a69`**(标题按 N66,正文含异步 profile、就绪判定、12×1 s、`od_events_profile_empty`、GetProfile 同判定、真实样本测试、proto 版本/sha256、D1216)。
```
9713bdb6a69 [BugFix] od-runtime-collector: a profile with no operators or still Running is not ready (V1)
a3cf30b8e3d [Enhancement] od-runtime-collector: runtime sampling, GetProfile and Kafka runtime events (SR2)
b9edff78f1c [Enhancement] od-runtime-collector: od execution entry plugin (OdExec gRPC, SR1)
--- git show --stat HEAD | tail -5
 .../01a201aa-9686-74bd-a276-9b77df2c7966.txt       | 241 +++++++++++++++++++
 .../01a201c2-74c3-7c00-bf91-7c5b7bd5e867-t0.txt    | 256 +++++++++++++++++++++
 .../01a201c3-1162-72d8-9dd0-db005c0146f9-short.txt |   1 +
 .../src/test/resources/profile-samples/README.txt  |  15 ++
 12 files changed, 1027 insertions(+), 10 deletions(-)
--- git status --porcelain -- contrib/od-runtime-collector
(空)
```
  另按 N66 取回 sr2d 的 zip:`plugin-fetch sr2d $PLAN/b12/sr2d-zip cb75ccc24c087421` → `SYNC OK 97`、hpdev 27,680,159 字节、sha256 `cb75ccc24c087421e7a38a0679a5c6052864fcec8ebf333fc73cde1c174338b9`、三行 plugin.properties、`PLUGIN-FETCH OK`;本机核验同值。**未放进平台仓库**。
- 下一步:待命;继续每 5 分钟读 notes-b12。
- 需要决定:无
- 已读 notes 到:N66

## 2026-11-22 15:18 sr2d 重部署开始:前置核对、备份、原地换 zip、UNINSTALL 完成,INSTALL 中
- 进度:60%(sr2d 重部署),当前步骤:N68 第 4 步 INSTALL(后台等待,最长 10 分钟)
- 做了:已读 N67(人要求重新部署 sr2d;批准前不动环境)与 **N68**(40 分钟,第一步起算;放开范围:装卸插件、不重启 FE、不 compose、不碰 IPA/Ranger、不启动任何容器;od-kafka 保持停止;口令不打印不落盘;STOP:容器内 zip 没变、INSTALL 失败/超时、装好后插件相关 ERROR、需重启 FE/compose、口令被打印、Kyuubi 有在用会话)。
  - **第 1 步前置**:FE `Up 4 hours (healthy)`、CN `Up 16 hours (healthy)`、od-kyuubi `Up 2 hours (healthy)`、od-kafka `Exited (143)`;宿主上没有 V1/run-all/playwright(另一个会话在 `onedata-worktrees/erm-v1` 跑的是 **fake/不连开发环境**的验证脚本,已核实);`SHOW PLUGINS` 里 `od_runtime_collector` 是 INSTALLED,源为 `/opt/starrocks/fe/plugin/od-runtime-collector/od-runtime-collector.zip`;容器内 zip sha256 `e27bde2f…`(旧);**Kyuubi 会话数 0**(日志 15:10/15:15 的 timeout checker 显示 `current count: 0`,近 10 分钟无 StarRocksSQLEngine 活动)。
  - **第 2 步备份**:旧 zip 复制到 `$PLAN/b12/sr2c-zip-backup/od-runtime-collector.zip`,sha256 `e27bde2f36b7529827921d8aa051bea9723f76f848b07fe1dd510048dfea0cc5`(27,679,324 B)。
  - **第 3 步原地换**:`cat 新 > 旧`,inode 前后都是 `120723048`;平台仓库文件 sha256 = `cb75ccc24c087421e7a38a0679a5c6052864fcec8ebf333fc73cde1c174338b9`,**容器内挂载 zip 同值**。
  - **第 4 步**:`UNINSTALL PLUGIN` rc=0,`SHOW PLUGINS` 只剩 builtin;`INSTALL PLUGIN` 已发起(后台计时)。
- 下一步:INSTALL 完成后等 60 s → 核对 INSTALLED、9070 监听、FE 日志无 `GOAWAY`/`too_many_pings`/插件 ERROR、`docker logs` 有计数行、容器 zip 为新值;不跑 V1、不启动 od-kafka;写"sr2d 重部署完成"。
- 需要决定:无
- 已读 notes 到:N68

## 2026-11-22 15:19 sr2d 重部署完成
- 进度:100%(sr2d 重部署),当前步骤:全部完成,待命
- 做了:按 N68 完成重部署。
  - 前置核对通过(见上一条):Kyuubi 会话数 0,od-kafka Exited,另一个会话跑的是 fake 验证脚本。
  - 旧 zip 备份:`$PLAN/b12/sr2c-zip-backup/od-runtime-collector.zip`,sha256 `e27bde2f36b7529827921d8aa051bea9723f76f848b07fe1dd510048dfea0cc5`(27,679,324 B)。
  - **原地**换 zip:`cat 新 > 旧`,inode `120723048` 前后不变;仓库文件与**容器内**挂载 zip 均为 `cb75ccc24c087421e7a38a0679a5c6052864fcec8ebf333fc73cde1c174338b9`。
  - `UNINSTALL PLUGIN` rc=0(只剩 builtin);`INSTALL PLUGIN` rc=0,**3 秒**完成(这次比首装快很多)。
  - 等 60 s 后核对:**`SHOW PLUGINS` → `od_runtime_collector INSTALLED`,source `/opt/starrocks/fe/plugin/od-runtime-collector/od-runtime-collector.zip`**;9070 `open`;容器内 zip sha256 = `cb75ccc2…`;FE 日志近 5 分钟 `GOAWAY`/`too_many_pings`/插件 ERROR/ClassNotFound/NoClassDefFound 计数 **0**;`docker logs` 有计数行,且新版本才有的字段 `od_events_profile_empty` 已出现(07:19:29 一行:`terminal=0, snapshot=0, profile_empty=0, sent=0 …`),说明跑的是新 jar。旧版本最后一次计数行(07:18:17)里 `od_kafka_failed=20`,是 kafka 停止期间的发送失败,已随旧实例结束。
  - 未跑 V1、未启动 od-kafka;FE `Up 4 hours (healthy)`、od-kafka `Exited (143)`。
- 下一步:待命;继续每 5 分钟读 notes-b12。
- 需要决定:无
- 已读 notes 到:N68

## 2026-11-23 00:12 运行中 profile 已取(N70 取证)
- 进度:100%(进度虚高取证),当前步骤:完成,待命
- 做了:已读 N69(审计交付 `audit-b12` 10.12:TC-282 进度虚高,原因假设是 FE 只在"有 CloseTime 且为 0"才标 IsRunning;方案 B 在 `RuntimeSample` 加 `clampRunning`/`progressOf`,K65–K67;规范订正在 10.12.4;代码 0 改动)与 **N70**(时段 40 分钟;只读查询 + HTTP + 约 2 条事件;严格按 10.12.2 步 0–8;样本放 `$D/b12/profile-samples/running-<日期>/`;不动配置/FE/插件/Ranger/IPA/compose;od-kafka Up 保持不动;STOP 清单含单条 >90 s)。按表执行:
  - **步 0**:FE/CN/od-kyuubi/od-kafka 全 Up;`od_runtime_collector INSTALLED`;无 V1/run-all/playwright;Kyuubi 会话数 0。
  - **步 1**:offset before `p0 126283 / p1 131112 / p2 126383`。
  - **步 2–6**:A、B 两条查询。A `01a20404-02aa-7f12-9a5b-fa59b8eb3258`,**30 s**,6 轮 progress(t10–t27)+final/final5;B `01a20404-b7d3-7cf6-9960-df4627c954ef`,**73 s**(超预估 33 s,未取消,未到 90 s 门槛),19 轮(t10–t69)+final/final5。HTTP 每 ~3 s 取 `/api/query/progress` 与 `/query_profile`,口令走 stdin 的 curl 配置,未落盘未打印。
    - 另有一次 A 预跑(16:07:50 起约 28 s)因脚本按 `Info` 过滤取 id 失败未采集,跑完后重跑正式 A;它对应多出的 1 条 terminal。
  - **每轮 state / fin/total**:A:t10–t20 `Running 0/5`,**t23 起 `Running 5/5 (100%)`**,结束时 `Finished 5/5`;B:t10–t20 `Running 0/6`,**t23 起 `Running 6/6` 一直持续到 t69**,结束时 `Finished 6/6`。即 FE 在 Running 时就报 100%,A 提前约 7 s、B 约 50 s。
  - **a/b/c 判定**:a) **未观察到** Fragment 级 `NotIdentical`;b) **主因是 CloseTime 不上报**——运行中 profile 的算子 `CommonMetrics` 既无 `IsRunning` 也无 `CloseTime`;另外 t10–t16 的 profile 里只有 `Fragment 0:`、还没有 Pipeline/算子节点(A、B 都有这段空窗);c) 按 b 推算的完成数与 progress 的 N/N 跳变一致,`state` 运行中 `Running`、终态 `Finished`。
  - **步 7**:offset after `p0 126286 / p1 131115 / p2 126388`,差值 **+3/+3/+5 = 11 条**;`running-events.txt` 显示 16:06 后 11 条全是 `DIRECT_STARROCKS`/root 的 `QUERY_TERMINAL`(A、B 各 1,预跑 A 1,其余是每个 mysql 会话的 `set enable_profile=true` 与客户端短语句),无 KYUUBI、无 PROGRESS_SNAPSHOT。
  - **步 8**:html 去壳成 `.txt`(原件保留),`README.txt` 记 93 个文件的 sha256/字节/时刻;另写 `FINDINGS.md` 汇总两条 id 与用时、每轮 state、a/b/c 表、offset、原文片段。样本目录:`b12/profile-samples/running-20261123/`(未放进插件测试资源)。
  - 未改配置、未重启、未装卸插件、未建对象;od-kafka 保持 Up。
- 下一步:待命,等需求负责人审样本后放行 sr2e。**没有写测试和插件代码**。
- 需要决定:无
- 已读 notes 到:N70

## 2026-11-23 04:23 sr2e 放行,sync 完成,先红 3 轮进行中
- 进度:20%(sr2e),当前步骤:10.12.5 第 2 步先红
- 做了:已读审计 **N71**(sr2e 交付:`RuntimeSample` 新增 `clampRunning`/`stateOf`/`progressOf`/常量 `FINISHED`,`FeInternals.sample` 改用 `progressOf`;profile 非 Finished(含 Running、Error、缺 state)完成数夹到 total−1,100% 只由终态给出;样本从取证原样复制 9 份到测试资源,sha256 核对;新类 `RuntimeProgressSamplesTest` 7 例 + `ProfileDigestRealSamplesTest` 1 例;K65–K67;`audit-b12` 10.12.4 是给 spec 负责人的订正草稿,审计没改 spec;proto/fe/be/gensrc 0 改动;放行只在 hpdev、不装插件、不进开发环境)。
  - `sync` + `sync --check` → **files 107**(contrib 88 + toggle 9 + fe 10),SYNC OK。
- 下一步:先红 3 轮(K65/K66/K67;RED 原因必须是断言不符,出现 `test resource`/`no audit capture`/编译错误即 STOP)→ plugin-ut 21 类(期望 **152/0**)→ 三连跑两遍(46/0)→ `plugin-build sr2e` → 写"待审查 sr2e"。
- 需要决定:无
- 已读 notes 到:N71

## 2026-11-23 04:26 sr2e 先红 3 轮全红,跑 sr2e-green
- 进度:50%(sr2e),当前步骤:10.12.5 第 3 步 plugin-ut
- 做了:3 轮先红全部完成:**3 个 `=== Kx`、3 条 `PLUGIN-REVERT OK`**;**K65** `RuntimeProgressSamplesTest` 7 条中 4 失败、**K66** 3 失败、**K67** 1 失败,与 10.12.5 列出的变红用例数一致;`test resource`/`no audit capture`/编译错误均 0(无 STOP)。日志 `/tmp/b12-sr2e-reverts.log`。
- 下一步:`plugin-ut` 21 类(含 `RuntimeProgressSamplesTest`,期望 **152/0**)→ 三连跑两遍(46/0)→ `plugin-build sr2e` → 写"待审查 sr2e"。
- 需要决定:无
- 已读 notes 到:N71

## 2026-11-23 04:28 sr2e 绿:152 例全过,三连跑两遍 46/0
- 进度:75%(sr2e),当前步骤:10.12.5 第 4 步 plugin-build sr2e
- 做了:`plugin-ut` 21 类 `sr2e-green` → **Tests run: 152, Failures: 0, Errors: 0, Skipped: 0**,BUILD SUCCESS;`plugin-ut "OdExecServiceTest,RuntimeCollectorTest,EventSenderTest"` 的 `sr2e-green-2`、`-3` 均 **46/0**,BUILD SUCCESS。日志 `/tmp/b12-sr2e-green.log`、`/tmp/b12-sr2e-green23.log`。
- 下一步:`plugin-build sr2e` → 写"待审查 sr2e"(不装插件、不进开发环境)。
- 需要决定:无
- 已读 notes 到:N71

## 2026-11-23 04:29 sr2e 构建完成,写"待审查 sr2e"
- 进度:100%(sr2e),当前步骤:10.12.5 全部完成,待命
- 做了:`plugin-build sr2e`(04:28:48 起)→ rc=0;unrelocated 0、fe classes 0;CONTENTS 3 个文件:`od-runtime-collector.jar`(30,508,568 B)、`plugin.properties`(389 B)、`od-runtime-collector.conf`(1,314 B);zip sha256 前缀 **b393346f170669f3**。日志 `/tmp/b12-plugin-build-sr2e.log`。
  10.12.5 小结:sync 107 → 先红 3 轮全红(K65 4 / K66 3 / K67 1 失败,无 `test resource`/`no audit capture`/编译错误)→ plugin-ut **152/0**(三连跑两遍 46/0)→ `plugin-build sr2e` rc=0。**未装插件、未进开发环境、未提交。**
- 下一步:**待审查 sr2e**;继续每 5 分钟读 notes-b12。
- 需要决定:无
- 已读 notes 到:N71

## 2026-11-23 06:20 sr2e 部署完成,环境交还
- 进度:100%(sr2e 部署),当前步骤:完成,待命
- 做了:已读 **N72**(sr2e 已提交 `6416ae25118`;部署时段 40 分钟;只装卸插件,不重启 FE/不 compose/不碰 IPA/Ranger/不启动容器,od-kafka 保持 Up;口令不打印不落盘;结束要明确"环境交还")。逐条执行:
  - **第 0 步**:`plugin-fetch sr2e … b12/sr2e-zip b393346f170669f3` → `SYNC OK 107`、hpdev 27,680,660 B、完整 sha256 **b393346f170669f3d7f1c13f6190565ec5d67c41ccb0f3556b409034637ef72d**、三行 plugin.properties、`PLUGIN-FETCH OK`;zip CONTENTS **3 个文件**。
  - **第 1 步**:FE/CN/od-kyuubi/od-kafka 全 Up (healthy);无 V1/run-all/playwright;**Kyuubi 会话数 0**;`od_runtime_collector INSTALLED`;容器内 zip 为 sr2d 的 `cb75ccc2…`。
  - **第 2 步**:sr2d zip 备份到 `$D/b12/sr2d-zip-backup/od-runtime-collector.zip`,sha256 `cb75ccc24c087421e7a38a0679a5c6052864fcec8ebf333fc73cde1c174338b9`(27,680,159 B)。
  - **第 3 步**:原地 `cat 新 > 旧`,inode `120723048` 前后不变;仓库文件与**容器内**挂载 zip 均为 `b393346f…`。
  - **第 4 步**:`UNINSTALL PLUGIN` rc=0(只剩 builtin);`INSTALL PLUGIN` rc=0,**3 秒**完成,`SHOW PLUGINS` → `od_runtime_collector INSTALLED`。
  - **第 5 步**(等 60 s):9070 `open`;FE 日志近 5 分钟 `GOAWAY`/`too_many_pings`/插件 ERROR/ClassNotFound/NoClassDefFound **0**;有计数行(22:19:27 `od-runtime-collector counters {…}`);容器内 zip = 新值;**FE 进程启动时间 `Sun Nov 22 03:45:27 2026`**(早于本次 zip 更新 22:18,说明未重启 FE)。
  - **第 6 步**(只跑 A,`count(*) 1e10`,30 s,走 **mysql 直连**,HTTP `/api/query/progress` 每 3 s):t10–t20 `Running 0/5`、**t23/t26 `Running 5/5 (100%)`**、final/final+5 s `Finished 5/5`。offset before `p0 126288 / p1 131117 / p2 126388` → after `p0 126289 / p1 131118 / p2 126389`,**+1/+1/+1 = 3 条**(A 长查询 1 条 + 会话里的 `set enable_profile=true` 等 2 条),无 KYUUBI/od 事件。
  - **说明**:本次按 N72 允许的"mysql 直连"取样,看到的是 **FE 自己**的进度(仍在 Running 时报 5/5);sr2e 夹取作用在**插件**的样本上(Kafka PROGRESS_SNAPSHOT / gRPC Progress),直连路径不产生 PROGRESS_SNAPSHOT,所以"Running 阶段 percent<100"这一条只有在 od 入口路径才能观察到;od 入口需要令牌与驱动文件,不在 N72 的写入范围,故未做。
- 下一步:待命。**环境交还**:FE/CN/od-kyuubi/od-kafka 均保持运行,插件为 sr2e 且 INSTALLED,od-kafka 未被停止,主会话可以开始完整测试计时。
- 需要决定:无
- 已读 notes 到:N72
