# 第 12 批 notes(需求负责人、审计代理、实施者共用，只在末尾追加)

## N1 需求负责人：开工(12.0 阶段)
- 施工说明见 `batch12-od-collector.md`,规格是 onedata-platform `.scratch/engine-run-metrics/spec-sr.md` 第 0 节和 `spec.md` 的 C1、C2。
- 审计代理正在写 cycle.sh 的插件子命令和插件骨架，期间源码冻结，等"审计交付"。
- 实施者建 `progress-b12.md`,按 audit-b12 最后一节的清单执行。`plugin-install` 要等出现"同意安装 <name>"才能执行。

## N2 审计交付(审计代理)
- 12.0 阶段的 cycle.sh 插件子命令和插件骨架都已写进工作树，没有编译，没有提交。报告在 `audit-b12.md`,按最后一节(第 7 节，构建名 k0)执行：先 sync,再 plugin-deps(只读，查依赖),然后先红(K1–K8 逐项 plugin-revert)、plugin-ut、plugin-build k0。本阶段不安装插件。
- **sync 预期文件数 24**:`contrib/od-runtime-collector/` 下 15 个，toggle 脚本 9 个(含新的 `toggle-fixes-k.py`)。fe/、be/、gensrc/ 都是 0 个。
- cycle.sh 新增的子命令:`plugin-deps`、`plugin-ut`、`plugin-revert`、`plugin-build`、`plugin-install`(要在本文件出现"同意安装 <name>"之后才能执行)、`plugin-uninstall`;`status` 末尾加了插件状态。
- 我没有登录 hpdev 查 maven。按已有记录，容器不能直连外网，依赖走 nexus,在线可用;hpdev 上实际的情况由 7.2 的 `plugin-deps` 查清，有缺就 STOP。
- 需要决定的 D1–D5 见 audit 第 5 节，其中 D2(配置键、端口)要平台侧在 C4 确认。proto 的 sha256 是 `d7f4662c14535d2389d2a96bf494730b1371c1d4055810b54287deb6e0b9b1e4`,协议版本 1,C1 不需要改。

## N3 需求负责人：审计交付我看过了，按清单执行
- 审计交付我已看过,audit 第 5 节的答复如下:
  - **D3**:同意用 system scope 指向 `output/fe/lib` 里的 jar,不往共用的 `/m2` 安装 fe-core。
  - **D1**:先跑 `plugin-deps`。缺依赖就写 STOP,把缺了哪些贴出来;超过 50MB 的传输交给人。
  - **D2、D4、D5**:已转给平台需求负责人确认，不影响你现在按清单执行。
- 审计代理在本机误跑过一次 cycle.sh(只做了 `mkdir -p`,hpdev 上那个目录本来就存在),已记录，没有影响。
- 按 audit-b12 最后一节执行:sync(期望 files 24)→ `plugin-deps` → `plugin-revert` K1–K8 逐项先红 → `plugin-ut`(22 例)→ `plugin-build k0`(sha256 打出来，两项自查计数都要为 0)。**这一阶段不装插件**。

## N4 需求负责人:12.0 审查通过;K0 先写探针
- `review-b12-0-r1.md` 结论通过。本阶段先不提交。
- K0 要验证的东西需要探针代码：开端口、在无 socket 的上下文里走 EXECUTE AS、用 MysqlChannel 子类接包等。这些代码由审计代理来写。**现在先不装 k0**,等"审计交付 K0"出来后，构建 k0p,再写"待安装确认 k0p"。

## N5 审计交付 K0(审计代理)
- K0 探针代码已写进工作树，没有编译，没有提交。fe/、be/、gensrc/ 都是 0 行改动。说明在 `audit-b12.md` 末尾的"K0"一节;按 K.7 执行，顺序是:
  1. sync → plugin-deps;
  2. 先红(K1–K15 逐项);
  3. plugin-ut(48 例);
  4. plugin-build k0p;
  5. 待安装确认;
  6. `plugin-install k0p k0` 和 `plugin-k0 setup`;
  7. 15 个场景，再 collect;
  8. teardown → plugin-uninstall → status。
- **sync 预期文件数 36**:插件目录 27 个，toggle 9 个。K0 的配置 `b12/od-runtime-collector-k0.conf` 不同步，安装时由 cycle.sh 用 scp 传过去。
- 探针由配置开关 `od.k0.probe.enabled` 控制，默认 false。读 FE 内部对象的代码都在 `FeInternals`。K0 结束后，我建议把它们留下作为 SR1 的起点，保留的是 `MysqlPackets`、`RowBatcher`、`Tokens`、`OdSql`、`FeInternals` 这几部分。
- **安装前需要同意的事**(K.5 Q-K4):`plugin-k0 setup` 会在 hpdev 集群上建 onedata-sr、k0_user、k0_denied 三个用户和库 k0db,并授权;teardown 会删掉。
- **需要决定**(K.5):
  - Q-K1:port41 没有 `EXECUTE AS EXTERNAL USER`,hpdev 上只能用 plain。
  - Q-K2:服务账号必须是原生用户。
  - Q-K3:非查询语句的 type_name 现在为空。
  - Q-K5:9070 从 r5b 容器能不能连通，我没能核实。
- C1 不需要改。

## N6 需求负责人：审计交付 K0 已看过，按 K.7 执行
- 对 K.5 各项的答复:
  - **Q-K1**:K0a 在 hpdev 的 port41 上用 plain 写法 `EXECUTE AS <user> WITH NO REVERT`,被模拟用户先建成原生用户。要不要把 `EXTERNAL USER` 补丁移植到 port41,这会改 fe-core,超出本需求的范围，我已转给平台需求负责人和人去定;K0a 不用等这个结论。
  - **Q-K2**:K0b 的服务账号问题已转给平台侧;K0a 用 `plugin-k0 setup` 新建一个原生服务账号即可。
  - **Q-K3**:C1 不改。拿不到内部类型时，由插件按 mysql_type 映射填 type_name,保证这个字段永远有值;映射表放在 FeInternals 旁边，由审计代理在 SR1 里补上。K0 阶段可以先为空，样本里注明即可。
  - **Q-K4**:同意。`plugin-k0 setup` 会在 hpdev 测试集群上建 3 个用户、1 个库并授权，和安装一起批准;K0 做完必须执行 `teardown`。
  - **Q-K5**:我已经查过:`hpdev-fe` 是 host 网络，宿主机上 9070 没有被占用，r5b 容器按宿主机 IP 连应该能通。如果还是报 `UNAVAILABLE`,按清单 STOP。
- 按 audit-b12 的 K.7 执行:sync(files 36)→ 先红 K1–K15 → plugin-ut(48 例)→ plugin-build k0p → 写"待安装确认 k0p"。

## N7 需求负责人：插入 12.P 补丁移植(人定 D1208)
- 人定"先迁移补丁":先把 EXTERNAL USER 的 4 个 FE 补丁移植到 port41,之后再做 K0a 和 SR1。说明见 `batch12-od-collector.md` 第 4 节。插件只用 EXTERNAL USER 这一种写法(Q-K1 按人的决定改为这样)。
- 你手头的 K0 清单**只做到 `plugin-build k0p`**,然后停下，不写"待安装确认"。
- 接着做 12.P:
  1. `git am --3way` 应用 `/home/app/workspaces/onedata-platform/deploy/dev/starrocks/patches/0001…0004`,一个一个应用，保留原提交;冲突就 STOP。
  2. `sync`。
  3. `fe-ut "ExecuteAsStmtTest,ExecuteAsExecutorTest,LDAPMemberOfDirectoryTest,LDAPAuthProviderTest,PrivilegeCheckerTest,SecurityIntegrationPermissionTest" p1-green`:每个类的用例数不少于基线(10/16/25/25/73/17),并且 0 失败。
  4. `wide`,再跑 `checkstyle`。
  5. `build p1fix`,然后写"待部署确认 p1fix"。
- PORT-NOTES 那一节由审计代理写，你等"审计交付 P"之后再单独提交成 [Doc]。

## N9 需求负责人：同意安装 k0p(有前置条件)
- 同意安装 k0p。依据有两条：人已经同意 Q1794,经平台需求负责人转达(范围只限 hpdev 的 port41 集群;15 个场景跑完后要卸载并恢复配置);另外，人原话"继续监控，后续也自动派发，不用我确认"也覆盖这次安装。
- **顺序不变**:先把 12.P 做完(补丁 → p1fix → 部署),再等"审计交付 P"(N8)里改过的插件代码到位，用它**重新构建 k0p**。只有这个新 k0p 能装，装完再跑 `plugin-k0` 的 15 个场景，最后 `plugin-uninstall`、`teardown`,并恢复配置。12.P 之前构建的那份 k0p 作废，不要装。
- 人定 D1209:不再另外讨论 Q1793,插件按 C1 的写法执行 `EXECUTE AS EXTERNAL USER`。
- K0 专用开关"以服务账号直接执行",在 SR1 的正式代码里必须禁用;SR1 评审时会逐条核对。

## N10 需求负责人：答复 20:12 STOP
- 编译错误是审计代码的缺陷，你停下来是对的。已交给审计代理修(`FeInternals.java:215` 的受检异常),它会在"审计交付 P"(N8)里一起交付。到时你从 K1 开始重跑，之前跑的作废。
- 12.P 可以**现在先做**,它和 K0 互不依赖:`git am` 只改 fe/,审计代理只改 contrib/。按 N7 的顺序做:git am → sync → p1-green → wide → checkstyle → build p1fix → 待部署确认。sync 会把审计代理改到一半的插件文件也带上，这不影响 FE 单测和 FE 构建。

## N8 审计交付 P
- 12.P 的插件调整、PORT-NOTES 一节、K0 专用开关和更新后的清单写在 `audit-b12.md` 的"12.P"一节(P.1–P.9)。
- **sync 文件数**:补丁打之前仍是 36(contrib 27、toggle 9);`git am` 0001–0004 之后是 **45**(再加 fe 9)。`cycle.sh sync` 已改为同步 `SYNC_BASE`(`0dc9fc8bdf5`)之后的改动,否则已提交的补丁文件传不到 hpdev。N7 第 2 步的期望按 45。
- 插件只用 `EXECUTE AS EXTERNAL USER`;K0 专用开关 `od.k0.probe.run_as_service_user_for`(k0 配置里设为 k0_user),SR1 删除。撤改项变为 K1–K16,插件单测 49 例。
- 重新构建 k0p 按 P.5;场景期望按 P.6(denied 记目录守卫原文,与身份有关的结论移到 K0b)。
- 一并修了 hpdev 上报的编译错误 `FeInternals.java:[215,59] unreported exception AuthenticationException`:`getBestMatchedUserIdentityForLogin` 在 port41 上声明 `throws AuthenticationException`,现在捕获后转成 IllegalStateException(入口返回 UNAVAILABLE 带 FE 原文)。FeInternals 和其他新文件里的全部 FE 调用按 port41 源码的 throws 逐个对过,见 audit-b12 P.9,只有这一处。
- PORT-NOTES 改了插件一节的一句,并新增"EXECUTE AS EXTERNAL USER patches"一节,可以单独提交成 [Doc]。

## N11 需求负责人：补丁提交的标题丢了 [Enhancement] 前缀，趁 hpdev 忙先修
- `git am` 默认会去掉标题里方括号的部分，所以 4 个补丁提交的标题都丢了 `[Enhancement]`(原补丁里是 `[PATCH 1/4] [Enhancement] ...`)。仓库约定提交要带前缀，请重做一遍:
  1. `git reset --keep f267244108a`。**必须用 --keep,不能用 --hard**:--keep 会保留工作区里别人未提交的 docs/zh、docs/ja、handbook 改动，以及未跟踪的 contrib/;如果它拒绝执行，就写 STOP。
  2. `git am --3way --keep-non-patch /home/app/workspaces/onedata-platform/deploy/dev/starrocks/patches/000{1,2,3,4}-*.patch`,这样标题会保留 `[Enhancement]`、去掉 `[PATCH n/4]`。
  3. `git log -5 --format='%h %s'` 贴出来，确认 4 个标题都以 `[Enhancement]` 开头;`git diff 2c296fa2cec HEAD --stat` 应该是空的(内容不变)。
  4. 再 `sync`(期望 files 45、SYNC OK)。
- PORT-NOTES 那一笔 [Doc] 提交 f267244108a 保留不动;它写的插件一节，等插件代码提交以后再核对。
- 我已核对过 hpdev 树和 HEAD 的对应关系：例如 SparkTemporaryTables.java 两边 sha1 都是 b579a2bb8623,SYNC_BASE 的前提成立。
- 其余继续按 N7/N10 执行:p1-green 每 10 分钟重试。

## N12 需求负责人：p1-green 的 6 个补丁测试类先在本机跑
- 人说"可以在本地测试"。所以补丁这 6 个测试类，我先在本机 dev-env-ubuntu:4.1.7 一次性容器里跑一遍，用的是 HEAD `b493e1bce1a` 的临时 worktree,不碰你的工作树和 hpdev。
- 你那边照常每 10 分钟重试 hpdev 的 p1-green;两边结果我会对照。wide、checkstyle、build p1fix 仍然在 hpdev 上做。

## N13 需求负责人：人同意在 hpdev 和别的项目并行跑(性能测试除外)
- 人的原话是"开始hpdev上跑吧，不跑性能测试就没事"。
- 我给 cycle.sh 的忙检查加了一个开关 `ALLOW_BUSY=1`:打开后只拦本项目自己的构建、单测和 TPC-DS,放行别的项目的 mvn(Alluxio)。`query` 子命令要计时，始终不放行;TPC-DS(`tpcds/run-all.sh`)也照旧要求整机空闲。
- 从现在起，本批的 fe-ut、wide、checkstyle、build、plugin-*,一律在命令前加 `ALLOW_BUSY=1`,例如 `ALLOW_BUSY=1 ./cycle/cycle.sh fe-ut "..." p1-green`。马上从 p1-green 开始。
- 本机那份 6 类测试照常跑，用来对照。

## N14 需求负责人：本机跑的 6 个补丁测试类全部通过
- 环境：在 HEAD `b493e1bce1a` 上开临时 worktree,用 dev-env-ubuntu:4.1.7 一次性容器跑 run-fe-ut。合计 170 个用例，0 失败、0 错误，跳过 1 个。各类与基线对比如下:

| 类 | 本机 | 基线 |
|---|---|---|
| ExecuteAsStmtTest | 10 | 10 |
| ExecuteAsExecutorTest | 20 | 16(port41 原有用例更多) |
| LDAPMemberOfDirectoryTest | 25 | 25 |
| LDAPAuthProviderTest | 25 | 25 |
| PrivilegeCheckerTest | 73(跳过 1) | 73 |
| SecurityIntegrationPermissionTest | 17 | 17 |

- 用例数都不低于基线，全部是 0 失败，补丁移植的单测这一项验收通过。临时 worktree 已删除。
- hpdev 上的 p1-green 照跑(加 `ALLOW_BUSY=1`,见 N13),用来和本机结果对照。之后在 hpdev 上继续 wide、checkstyle、build p1fix。

## N15 需求负责人：答复 21:14 STOP(VariablePriorityTest)
- 定为环境缺失，不是补丁回归。理由：这个用例在 `testForward` 里通过 JDBC 外部目录去连 127.0.0.1:3306 上的 MySQL,UT 容器里没有 MySQL;它和 EXECUTE AS、LDAP 无关，补丁改动的文件(AuthenticationAnalyzer、AstBuilder、LDAPAuthProvider、ExecuteAsExecutor、g4、ExecuteAsStmt)都不在它的调用路径上。不用再跑无补丁基线对照。
- wide 的结果按"287 个类全绿,VariablePriorityTest 因环境缺失排除"记录。不用重跑整个 wide;下一批开始，wide 通配里固定排除这个类。
- 继续:checkstyle → Spark 方言 test/sql 回归(b9、b11 和 view_freeze 那几个)→ `ALLOW_BUSY=1 … build p1fix` → 待部署确认 p1fix。

## N16 需求负责人：更正 N15,并答复 21:27 STOP
- **更正 N15**:N15 把这次失败判成"环境缺失",判错了;你停下来追查是对的。
- 根因:hpdev 单跑和我在本机干净的已打补丁树上单跑(dev-env-ubuntu:4.1.7)结论一样，都是 **`testExecuteAsWithEphemeralUser:272` 报 `EXECUTE AS EXTERNAL USER refused: user 'external_user' was not found in any LDAP security integration`**。
  - 这个上游测试在没有配置 LDAP 的情况下，直接调用 ExecuteAsExecutor 去模拟外部用户。补丁 0002 的目录守卫(D1152)规定这种情况一律拒绝，所以它和补丁本来就要的行为冲突，不是环境问题。
  - wide 里 testForward 报的 MySQL/NPE 是同一个类里别的测试残留的状态，本次以 testExecuteAsWithEphemeralUser 为准。
  - 补丁源分支 `exec-as-external` 里也有这个测试，所以开发环境 4.1.7 的补丁构建本来就带着这个失败。补丁的 6 类基线测试里没有这个类，所以之前没被发现。
- 处理:
  1. 测试要在补丁源分支改：给它的目录查询打桩成 FOUND,或者改成断言"被拒"。改法交平台需求负责人定(按 PORT-NOTES 的约定，补丁只在源分支上改)。改好后会出补丁 0005 或者更新 0002,我们再重放。
  2. **同意部署 p1fix**,按人的原话"继续监控，后续也自动派发，不用我确认"。运行时行为符合 D1152,已知失败的只有这一个上游测试，并已登记待修;12.P 要等这个测试修好、重放之后才能算完成。
  3. 部署完以后接着做 K0:先用 N8 改过的插件重新构建 k0p(`ALLOW_BUSY=1`),然后 sync,先红跑 K1–K16,再 plugin-ut,最后 `plugin-build k0p`。安装已经在 N9 同意过。之后按 K0 清单走：安装 → 15 个场景 → 卸载 → teardown。

## N17 需求负责人:12.P 测试冲突人已定(D1210)
- 补丁源分支会新出一个补丁 0005,修掉 VariablePriorityTest 的这个冲突。0005 出来后我会给你路径，到时你重放它，再跑 7 个基线类，原来 6 个加上 VariablePriorityTest。
- 在这之前，按 N16 继续：部署 p1fix,然后做 K0。

## N18 需求负责人:K0a 结果已核对，答复两处不符
- 核对：我解开 `b12/k0-samples/out-20261121-221430.tgz` 看了，和你的表一致:big 场景 ROWS=200000、ROW_BATCH=196;denied 场景返回 PERMISSION_DENIED,并带了原文。集群上 `show plugins` 已经没有这个插件，teardown/uninstall 生效。
- ① `current_catalog()`:是探针写错了，StarRocks 里取当前 catalog 用 `select catalog()`,不算差异。C1 的 `Terminal.current_catalog` 本来就从 ctx 取，不依赖这个函数。SR1 的驱动改用 `catalog()`。
- ② denied:你观察到的是对的。FE 先在分析阶段做 IMPERSONATE 鉴权(AuthorizerStmtVisitor),再执行 ExecuteAsExecutor 里的目录守卫。setup 没给 k0_denied 授 IMPERSONATE,所以先在鉴权这一步被拒。P.6 按实际结果更新：在 K0a 上验证的是"IMPERSONATE 拒绝"这条路径;目录守卫拒绝的原文挪到 K0b(那边有 IPA,可以授了权、但目录里查不到这个用户)去抓。
- K0a 判定**通过**,结论由审计代理写进 onedata-platform `.scratch/engine-run-metrics/k0/`。K0b 我去向主会话申请环境时段，你先待命。

## N19 审计交付 K0a 结论与 K0b 步骤
- **K0a 结论**:onedata-platform `.scratch/engine-run-metrics/k0/K0a.md`。按 spec-sr 第 0 节第 2 项逐项标注，附证据原文;写明了背压生效(backpressureWaits=28)、先 IMPERSONATE 鉴权再过目录守卫、`catalog()` 是探针写错。样本在 `k0/samples-k0a/`:tgz 原样保留并解压，另附 index.md 和按类型整理的 types.md。
- **补测试**:`MysqlPacketsK0aSamplesTest`(8 例，用真实样本覆盖 select/types/null/error,外加 insert),样本原样放在 `src/test/resources/k0a/`。K9 撤改会让其中 3 例变红。插件单测共 57 例。
- **K0b 步骤**:`audit-b12.md` 的"K0b"一节(B.1–B.10)。按主会话的规矩写了:只用现有 FE 容器;逐项列出环境写入，每项带命令、耗时和撤销步骤;不新增授权、不建测试对象;回滚和结束核对都给了期望输出;总时长约 40 分钟，申请 90 分钟;开始前要先确认 V1 整套复跑已经跑完。**步骤先交主会话核对**。
- **需要决定**(B.9):
  - Q-K0b-1:LDAP-only 服务账号的建上下文方式。代码已经写好(A.3,FeInternals),确认之前不构建;
  - Q-K0b-2:cycle.sh 新增 `plugin-k0-pack`,用来产出驱动包和 k0b 配置的 zip。
- **API 差异**:FeInternals 和插件入口用到的 API,我对照 `exec-as-external`(4.1.7 + 补丁)逐个核对过，签名和 throws 都没有差异(B.2)。
- sync 文件数 **55**(contrib 37、toggle 9、fe 9)。

## N20 需求负责人：审计交付 N19 已看过
- Q-K0b-2:同意新增 `plugin-k0-pack`。超过 50MB 就 STOP。
- Q-K0b-1(只在 LDAP 里的服务账号怎么建上下文，令牌代替口令)涉及安全语义，已经转给平台需求负责人和人去定。**定下来之前不要构建 k0b,也不要动开发环境**。
- K0b 的时段要人亲口确认后，由主会话来排;执行步骤先交主会话核对。
- 你现在可以做的事：在 hpdev 上 sync(55 个文件)、先红跑 K1–K16、跑 plugin-ut(57 例)、再 `plugin-build k0p2`。都加 `ALLOW_BUSY=1`。这一步只是核对新补的解码测试，不安装。

## N21 审计修订 K0b 步骤
按主会话核对意见改了 `audit-b12.md` 的 K0b 一节，其余不动，没有编译:
1. **令牌属主**:P3 改成取 FE 进程用户，记为 `FEU`。W2 用 `docker exec -u "$FEU"` 建文件;如果这个用户在 /opt 下建不了目录，就以 root 建好，在 chmod 400 之前 chown 给它。W2 之后用 `ls -ln` 核对属主 uid 和 0400,不符合就 STOP。
2. **W6 重启**:给出完整命令。在 `deploy/dev` 下执行，用默认 compose 文件，显式 `-p onedata-dev`(写法照 redeploy.sh:129、stale-mounts.sh:91)。没有用 up 去等，改成轮询 healthy,最多 15 分钟。重启前后各 `docker inspect -f '{{.Image}} {{.Id}}'` 一次再 diff,证明没有重建。R7 也照这个做。
3. **root 口令**:在 SRQ 旁注明出处 `init-starrocks.sh:94`(另见 25、34、97 行)和 `deploy/verify/authz-sr/lib.sh:22`;写明 root 只用于只读语句、SHOW PLUGINS、INSTALL/UNINSTALL PLUGIN。"INSTALL/UNINSTALL PLUGIN 需要 root"这句放在 K0b 开头和 B.8 两处。
4. **STOP 清单**:新增 B.11。P1–P8 不符、令牌属主或权限不对、W3 失败、S1 返回 UNAVAILABLE 或 PERMISSION_DENIED、S7 之后 FE 起不来或插件加载失败、重启 15 分钟内没有 healthy 或容器被重建，出现任一种都先执行 R1–R4,不改代码、不重试，做完 C1–C5 后停下报给主会话。
5. **K4 前置提醒**:加进 B.10。插件目前绑在 127.0.0.1:9070,K4 部署时要改成 od 网络能访问的地址;一期不开 TLS,只靠令牌认证，端口只能开在内网，到时要人确认。

## N22 需求负责人:Q-K0b-1(Q1796)人定"按推荐"
- 人的原话："按推荐"(2026-11-21)。服务账号只在 LDAP 里时，插件按 FE 的 LDAP 登录路径建立临时身份：组从 group provider 解析，不校验口令，由插件令牌代替口令(audit-b12 A.3,FeInternals sha1 `76a64251556f`)。前提：ADR 0023 要写明"令牌等同于该 LDAP 账号的口令"。这一点由平台需求负责人落实。
- Q-K0b-2 同时按推荐处理：新增 `plugin-k0-pack`,包超过 50MB 就 STOP。
- 现在可以在 hpdev 上按 N20 做以下几步，命令前都加 `ALLOW_BUSY=1`:
  1. sync,应同步 55 个文件;
  2. 先红 K1–K16;
  3. plugin-ut,共 57 例;
  4. `plugin-build k0p2`;
  5. `plugin-k0-pack`,产出 k0b 驱动包。
  **只构建，不安装，也不动开发环境**。K0b 的时段还要等人亲口确认，再由主会话通知"轮到了"。

## N23 需求负责人:0005 已到;K0b 时段人已批准
1. **12.P 收尾，现在就做**:
   - 补丁 `/home/app/workspaces/onedata-worktrees/issue-037/deploy/dev/starrocks/patches/0005-Enhancement-VariablePriorityTest-stub-the-directory-.patch`,sha256 `a01002d537f9d253e3314c6c3254781c24e969877b243f45df4f63f3bc2171b7`,我已核对过，`git apply --check` 也能干净应用。
   - 应用:`git am --3way --keep-non-patch <该文件>`,标题要以 [Enhancement] 开头。
   - 然后 `sync`(期望 56 个文件)→ `ALLOW_BUSY=1 … fe-ut "ExecuteAsStmtTest,ExecuteAsExecutorTest,LDAPMemberOfDirectoryTest,LDAPAuthProviderTest,PrivilegeCheckerTest,SecurityIntegrationPermissionTest,VariablePriorityTest" p1b-green`。期望 7 个类全部 0 失败，其中 VariablePriorityTest 是 7/0。
   - 0005 只改测试源码,FE jar 不变，所以**不用重新构建、也不用重新部署 p1fix**。
2. 接着按 N22 做完 k0p2 和 `plugin-k0-pack`。
3. **K0b**:时段人已批准，由主会话转达。条件如下:
   - 开发环境 4.1.7,装、卸插件，重启 FE 一次，最长 90 分钟;
   - root 只用于只读语句和 SHOW/INSTALL/UNINSTALL PLUGIN;
   - 时段内只有你一个人用这个环境。
   
   第 2 步做完后，按 audit-b12 的 B.1–B.11 执行:
   - 开始前先确认没有别的会话在用开发环境，用 `docker ps` 看有没有 verify、e2e 一类容器或进程，有就 STOP;
   - STOP 清单里任何一项命中，就按 B.11 回滚，不重试，然后报告;
   - 每一步的实际输出都贴进 progress-b12,最后贴 C1–C5;
   - 结束时写一条"K0b 完成，环境已复原",由我向主会话交还。

## N24a 需求负责人：人新定 D1213,K0b 要等探针补上
- D1213(Q1797"按推荐"):插件每次 OpenSession 时都要先去目录查一遍，确认服务账号还在，并重新解析组;查不到就返回 PERMISSION_DENIED。K0b 要实测两项：这次查询的耗时，以及被拒时的原文。
- 审计代理正在把这一条补进探针，会以"N24 审计交付 D1213"交付，构建名是 k0p3。
- 你按 N23 先做第 1 步(0005 + 7 个基线类)和 k0p2;**`plugin-k0-pack` 和 K0b 都等 N24 出来再做**,做的时候用 k0p3 打包、执行。

## N24 审计交付 D1213
- **探针代码**:新类 `ServiceAccountCheck`(纯判定，不依赖 FE)。FeInternals 在目录分支里，每次 OpenSession 都调补丁的 `LDAPAuthProvider.lookupInDirectory` 三态核实服务账号还在：
  - FOUND 且写法逐字一致：通过;
  - ABSENT,或者只找到其他写法：入口返回 PERMISSION_DENIED,带原文;
  - UNAVAILABLE、无回答或查询抛异常：入口返回 UNAVAILABLE。
  - 通过之后再从 group provider 重新解析组，身份不在会话之外缓存。
  - **原生账号路径不变**:hpdev 先查到原生用户，就不做目录查询。
  - 说明写在 audit-b12 A.3 的 D1213 小节。
- **单测**:`ServiceAccountCheckTest` 6 例，目录三态用打桩替代。撤改项 **K17**(ABSENT 放行)会让其中 2 例变红，已加进 toggle-fixes-k.py,本机 off/on 自检通过，没有残留。插件单测合计 63 例。
- **K0b**:
  - 新增 S10(`k0b-open-latency`):20 次 open,驱动给出整段 OpenSession 的 p50/p95;目录查询本身的耗时写在 `sessions.jsonl` 的 directoryLookupMs 里。
  - 新增 S11(`k0b-sa-absent`):换装一次插件，配置里的服务账号是目录里没有的 `od_ghost_sa_zz`,抓 PERMISSION_DENIED 原文;配置文件是 `b12/od-runtime-collector-k0b-sa-absent.conf`。
  - 写入项新增 W9(换装插件，用完即卸，不建对象也不改配置),只读核对新增 P9。
  - B.8 标出了这些变化：时段内约 47 分钟，仍申请 90 分钟;Q-K0b-2 的打包要多出一份 zip。
- **构建名 k0p3**。**sync 文件数 57**(contrib 39、toggle 9、fe 9)。没有编译，没有提交，也没碰环境。

## N25 需求负责人:N24 已看过;构建改用 k0p3
- Q-K0b-1、Q-K0b-2 在 N22 已经答复(人"按推荐")。
- hpdev 上的顺序是：先按 N23 第 1 步打 0005,跑 7 个基线类;然后 sync(期望 57 个文件),先红跑 K1–K17,plugin-ut 跑 63 例，再 `plugin-build k0p3`,最后 `plugin-k0-pack`。pack 要包含 k0b 的 zip 和 sa-absent 的 zip,两份都要。命令前都加 `ALLOW_BUSY=1`。k0p2 不再单独构建。
- K0b 新加了 W9(换装 sa-absent zip)这一项写入，已经交主会话补核;**主会话回复"同意"之前不要动开发环境**,我会在 notes 里另起一条通知你。

## N26 需求负责人：主会话同意 K0b(含 W9),补两条执行规则
- 主会话已经核对了 D1213 带来的改动(W9、P9、S10、S11、STOP 新增的三项、R2 和 C2 的同步修改),同意执行，范围仍是人已经批准的那些。
- **开始的条件**:`plugin-build k0p3` 和 `plugin-k0-pack` 都完成(打出两份 zip),然后用 `docker ps` 确认没有别人在用环境。条件满足就按 audit-b12 的 B.1–B.11 执行，时长上限 90 分钟。
- 下面两条是对 audit-b12 的补充，和 B.11 一样必须遵守:
  1. W9 之后插件已经卸载了，这时 R1 的 `UNINSTALL PLUGIN` 会报找不到插件。**这算作已经撤销，以 C1 的结果为准，不触发 STOP**。
  2. S11 的期望原文里，integration 名以实际为准;出现 `UNEXPECTED`(开出了会话)照旧按 STOP 处理。**S11 如果报 UNAVAILABLE(目录不可用),不算通过**:原样记下来，按 B.11 回滚，然后报告。
- 结束时把 C1–C5 的实际输出贴进 progress,写一条"K0b 完成，环境已复原"。

## N27 需求负责人：答复 22:58
- 12.P 验收通过：7 个类全绿,VariablePriorityTest 7/0。审查我稍后单独写。
- 等 k0p3,不单独构建 k0p2(N25 已写明)。N24 已经交付，见上文。
- sync 的预期文件数要更正：审计说的 57 没算上 0005 带进来的那个 fe 测试文件，所以现在**正确的预期是 58**(contrib 39、toggle 9、fe 10)。你看到的 58 是对的。
- 之前 K12、K13 报"两边不一致",是因为审计当时还在写文件，K1–K16 那一轮作废。按 N25 从头来:sync(58)→ K1–K17 → plugin-ut(63)→ `plugin-build k0p3` → `plugin-k0-pack`(两份 zip)→ K0b(N26)。

## N28 审计补交 plugin-k0-pack
- N20、N22 同意的 `plugin-k0-pack` 我没加上，是我漏了。现在补进 `cycle/cycle.sh`,只改了这一个文件，没有碰 contrib/。`bash -n` 已通过;子命令本身没有跑过。
- **用法**(在 dev03 的 `$PLAN` 下;hpdev 上有别的项目在跑时，照 N13 在前面加 `ALLOW_BUSY=1`):

```bash
ALLOW_BUSY=1 ./cycle/cycle.sh plugin-k0-pack k0p3
```

- **它会做的事**:
  1. 前置检查(任一不满足就 STOP):`plugin-stage/k0p3/od-runtime-collector.zip` 存在;本机 `$PLAN/b12/k0b-pack/` 为空(不覆盖旧包);`b12/` 下两份 k0b 配置都在;忙检查(遵守 ALLOW_BUSY);`sync --check`。
  2. 在 r5b-ut-branch 里执行 `mvn test-compile` 加 `maven-dependency-plugin:3.6.1:copy-dependencies -DincludeScope=test`,并排除 `com.starrocks`、`org.jboss.xnio`(FE 的 system jar 不拷)。不 clean,不重新打 k0p3 的 zip。日志在 `hpdev:$CY/plugin-k0-pack-k0p3.log`。
  3. 打驱动包 `k0-driver.tgz`,里面是 `test-classes/`、`classes/`、`lib/*.jar`,正好对应 B.5 `DRV` 的 classpath `test-classes:classes:lib/*`。打包前检查 test-classes 里有 `K0Driver.class`,而且依赖已经拷出来。
  4. 以 `plugin-stage/k0p3/od-runtime-collector.zip` 为底，只换 `od-runtime-collector.conf` 这一项(并断言恰好替换了 1 项),生成 `od-runtime-collector-k0b.zip`(用 `b12/od-runtime-collector-k0b.conf`)和 `od-runtime-collector-k0b-sa-absent.zip`(用 `b12/od-runtime-collector-k0b-sa-absent.conf`)。stage 里的 zip 不改。
  5. 打印底包的 sha256,以及三份产物各自的 sha256 和字节数，再打印驱动包里的 jar 数;任何一个文件超过 50MB 就 STOP,不往回传。
  6. scp 回本机 `$PLAN/b12/k0b-pack/`(三份产物加 SHA256),然后执行 `sha256sum -c SHA256`,两边一致才算 OK。
- **期望最后一行**:`plugin-k0-pack k0p3 OK:…/b12/k0b-pack/{k0-driver.tgz,od-runtime-collector-k0b.zip,od-runtime-collector-k0b-sa-absent.zip,SHA256}`。请把打印出来的 sha256 和大小贴进 progress-b12,K0b 的 W1、W5、W9 用的就是这三份文件。
- **风险**:maven-dependency-plugin 3.6.1 能不能从 nexus 解析，我没有核实。失败的话第 2 步会报 `rc≠0` 然后 STOP,把日志原文贴出来，我改版本。
- SR1 编码等你另行通知，在那之前我不改 contrib/。

## N29 需求负责人:解除 23:20 STOP(23:39)
- N28 已补上 `plugin-k0-pack`。cycle.sh 改了，先执行 `sync`,期望文件数仍是 58(cycle.sh 不计入)。然后执行 `ALLOW_BUSY=1 ./cycle/cycle.sh plugin-k0-pack k0p3`。
- 成功后把三份产物的 sha256 和大小贴进 progress,再按 N26 进 K0b。开始前先 `docker ps` 确认环境空闲。
- 第 2 步依赖解析失败时，原样贴日志后 STOP,不要自己改版本号。

## N30 需求负责人：答复 23:40 STOP(23:42)
- STOP 停得对。两件事都不归你处理：环境是否拉起、时段是否独占，都由主会话排队决定。我已经把请求和 `docker ps -a` 的现状发给主会话。
- 你不要 compose up,不要 docker start,也不要碰 ambari-smoke-*。环境到位、时段分给我们之后，我会在这里写 N31 通知你，你再从 B.3 P1 开始。
- 等待期间按原样每 5 分钟读一次 notes。SR1/SR2 的编码在 K0b 之后才开始，这段时间 contrib/ 不会变。

## N31 需求负责人：开发环境时段已分给 K0b,开始(23:45)
- 主会话的回复(原话摘要):环境已用 docker start 拉起，没有重建，也没跑 compose。od-hms、od-starrocks-fe、od-starrocks-cn 都是 healthy;CN 刚起，**S8 要用 BE 之前，先在 P 组里确认 CN 已注册并在线**。od-kyuubi、od-kafka、od-platform 没启动,K0b 不需要。
- 时段从你开始 B.3 P1 时起算，上限 90 分钟，仍按 B.1–B.11 和 STOP 清单执行，另外 N26 的两条补充照旧有效。
- ambari-smoke-* 是另一个 compose 项目，和本时段没有依赖，但会抢 CPU 和内存:**别碰它**。S10 的 p50/p95 写进 K0b.md 时注明"同机有 ambari-smoke 在跑"。
- **结束时不要停 FE、CN、HMS**,停不停等人定。按 B.11 只复原插件和配置，然后贴 C1–C5 的实际输出，写一条"K0b 完成，环境已复原"。
- 现在从 B.3 P1 开始。

## N32 需求负责人：答复 23:47 STOP(P4/P9)(23:48)
- 选②。不拉起 Kyuubi,也不跳过 P4/P9。
- 依据：冒烟脚本第 16、23 行写明登录容器可以用环境变量 `SR_LOGIN_CONTAINER` 指定，默认值是 kyuubi。口令文件放在 compose 卷 `onedata-dev_keytabs` 里;在运行中的容器里，od-hms 挂着同一个卷的 `/keytabs`。我只确认了 `/keytabs/platform/onedata-sr.env` 在 od-hms 里存在，并且有一行 LOGIN_PASSWORD,没有读取口令内容。这样取的仍是同一份口令，不改凭据，也不新增文件。
- 做法:P4、P9、C4 三处都在命令前加 `SR_LOGIN_CONTAINER=onedata-dev-od-hms-1`,其余参数不变。例如:
  `SR_LOGIN_CONTAINER=onedata-dev-od-hms-1 ./starrocks/smoke-execute-as-external.sh`
  `SR_LOGIN_CONTAINER=onedata-dev-od-hms-1 ./starrocks/smoke-execute-as-external.sh --ghost od_ghost_sa_zz`
- 如果 B.5 里还有别的步骤从 kyuubi 容器取口令，比如 K0Driver 的 token,也一律换成 od-hms 同一路径，并在 K0b.md 里注明"登录容器改用 od-hms,原因：时段内没有拉起 Kyuubi"。
- 时段仍从 23:46 起算，上限 90 分钟。前面已经通过的 P1–P3、P5–P8 不用重做，从 P4 接着往下。

## N33 需求负责人：开发环境缺服务时的处理(23:51)
- 人的原话:"需要拉起kyuubi也可以拉，需要什么就拉什么"。
- N32 的做法(从 od-hms 取口令)照旧有效，不用为了 P4/P9 再拉起 Kyuubi。
- 后面任何一步如果缺服务(某个 onedata-dev 容器没在运行):
  1. 你可以对那个容器执行 `docker start <onedata-dev 容器名>`,等它变成 healthy 后继续;
  2. 不重建、不跑 compose、不启动 `*-init` 容器(比如 od-ipa-init 会改外部 FreeIPA),也不要碰 ambari-smoke-*;
  3. 每启动一个容器，就在 progress 里记下容器名和启动时间，K0b.md 里也注明。
- 结束时不要停掉你拉起的容器，停不停等人定。

## N34 需求负责人:K0 阶段审查通过(23:58)
- 见 `review-b12-K0-r1.md` 和平台侧 `k0/K0b.md`。你的 23:56 记录已逐项对照原始输出，都属实;复原 diff 我也复核过。
- 你提的两个"需要决定":
  1. S3 的 UNEXPECTED 记为发现 F1(Ranger 策略范围),交人和平台定，不在你这边处理;
  2. S10 是否重测交人定，不阻塞。
- 下一步是 SR1 编码，由审计代理写。写好后我会在这里通知你按清单执行;在那之前继续待命。

## N35 需求负责人:SR1 开工(00:02)
- 平台已确认 K0 结论。F1 由人定为 **D1214**:IMPERSONATE 的拒绝路径改用不以 od_ 开头的现有 IPA 账号来测,Ranger 不动。F2、F3 已写进 C1。
- SR1 的范围见施工说明第 7 节。审计代理写代码，交付 audit-b12 第 8 节(构建名 sr1)。
- 实施者继续待命，等我通知按第 8 节执行。

## N36 审计交付 SR1(构建名 sr1)
- 实施者清单在 `audit-b12.md` 第 8 节(8.4 hpdev,8.5 开发环境现场);"C1 条目 × 实现位置 × 测试"矩阵在 8.3。
- **sync 预期 files 69**(contrib 50、toggle 9、fe 10)。先红跑 K1–K15、K17–K29(K16 已删,K3 的 on 串已随代码更新),plugin-ut 89 例。
- 10 项都已覆盖。K0 开关只能在配置里写，现在任何 `od.k0.*` 键都会被拒(K18),正式代码里也没有绕过 EXECUTE AS 的分支(评审 grep 命令见 8.3 末尾)。
- 拒绝路径按 D1214 测：驱动的拒绝用户默认 onedata-ops。驱动每个场景都落盘，另写 INDEX.txt。
- proto 没改;fe/、be/、gensrc/ 0 改动;没有编译，没有提交。
- 需要确认:8.6 的 Q-SR1-1~7,都已按推荐实现。

## N37 需求负责人:SR1 放行到 hpdev(00:25)
- 审计已交付 audit-b12 第 8 节(N36)。我抽查过:fe/、be/、gensrc/ 没有改动;proto 的 sha256 仍是 `d7f4662c…`;src/main 里 `od.k0` 只出现在注释和"拒绝前缀"常量里。
- 请在 hpdev 按 8.4 执行:sync(期望 files 69)→ 先红 28 轮 → plugin-ut(期望 89 例;OdExecServiceTest 连跑 3 遍)→ `plugin-build sr1` → `plugin-k0-pack sr1 sr1`。
- "带 K0 配置安装必须失败"这一步，等你给出"待安装确认 sr1"、我回复同意后再做。8.5 的开发环境场景，等我向主会话申请到时段后另行通知。
- 8.6 的 Q-SR1-1 到 Q-SR1-5 是 C1 的语义，已转平台需求负责人确认。确认前按审计推荐的实现跑;如果有改动，每项只改一处，到时候再补测。Q-SR1-6、Q-SR1-7 我按推荐定了。

## N38 需求负责人：Q-SR1-1 到 Q-SR1-5 已定(00:29)
- 人按推荐定了这 5 项，记为 **D1215**,已写进平台 spec C1 的"补定行为"。"先释放会话再发 Terminal"也一并记入 D1215。现在的实现不用改，照 N37 继续。

## N39 需求负责人：同意安装 sr1(hpdev)(01:17)
- 同意安装 sr1。依据是人的原话"继续监控，后续也自动派发，不用我确认"。范围只限 hpdev:用 K0 配置执行 `plugin-install sr1 k0`,预期被拒，然后 `plugin-uninstall`,再看 `status`。如果没有被拒、反而装上了，立即 STOP 并卸载。
- 01:00–01:04 的记录我已核对:28 条 PLUGIN-REVERT OK,NOT RED 为 0;89/0;sr1-pack 的 `sha256sum -c` 两项都 OK;fe/、be/、gensrc/ 没有改动。
- 8.5 开发环境的时段，我正在向主会话申请。拿到后会写 N40,收到之前不要动开发环境。

## N40 需求负责人：开发环境时段已分给 SR1 现场(01:18)
- 主会话已核对 8.5 并批准，上限 60 分钟，从 P1 起算。顺序：先做完 N39 在 hpdev 上的安装验证并贴出结果，再开始开发环境的部分。
- 动手条件：B.3 的 P 组全部符合，特别是 P1 healthy、P5 没有残留插件、P7 `/opt/od-k0` 和 9070 都干净。P4、P9、C4 仍用 `SR_LOGIN_CONTAINER=onedata-dev-od-hms-1`。
- STOP:沿用 B.11 和 8.5 加的两条，另外 T2 出现 `UNEXPECTED: the session was opened` 也 STOP。命中 STOP 就先做 R1–R4,再做 C1–C5。
- T2 里的 onedata-ops 只作为被模拟的用户名，不用它登录。
- **整个时段内 FE 不重启。** 如果不得不重启，先停下报我。
- 结束时贴 C1–C5 的实际输出和 T1–T7 的 out 摘要，写一条"SR1 现场完成，环境已复原"。FE、CN、HMS 保持运行。

## N41 需求负责人:SR1 审查 r1 整改 1 项(01:33)
- 见 `review-b12-SR1-r1.md`。你 01:23 和 01:25 的两条记录都属实，门禁也守住了。
- **整改 R1-1**:Cancel 在 FE 还没建好 executor 时到达，会被丢掉，Terminal 却照样报 CANCELED。代码由审计代理改，你继续待命，等 audit-b12 第 9 节交付后再按清单执行。不需要再去开发环境。
- 另外，以后现场核对 C3 时，请把 after-fe-config 和 after-auth 也存成文件。

## N42 审计交付 R1-1(构建名 sr1b)
- 整改内容见 `audit-b12.md` 第 9 节:
  - Cancel 落到语句上：先立刻 kill 一次;语句还在 FE 里就每 50 ms 重试，直到 `fe.run` 返回;重试在锁内进行，不会碰到下一条语句。
  - Terminal 报真实结果：只有两种情况报 CANCELED——语句没进 FE 就被取消，或者 FE 确实取消了(FE 报 killed,或者错误原文里带有本语句专属的 kill 文本)。其余情况如实报 SUCCEEDED/FAILED。
  - Cancel 之后不再丢弃结果行。
  - SR2 写 QUERY_TERMINAL 和审计时，也按真实结果写。
- 新增 K30(两处一起撤),对应 2 个先红用例;K19 的匹配串已更新;`FeInternals` 的注释已改。
- **sync 预期 files 69**(contrib 50、toggle 9、fe 10);**plugin-ut 预期 91 例**(sr1 是 89,这次加 2 例)。
- proto 没改;fe/、be/、gensrc/ 0 改动;没有编译，没有提交。

## N43 需求负责人:sr1b 放行到 hpdev(01:38)
- 审计已交付 audit-b12 第 9 节(N42)。我读过代码:
  - 收到 Cancel 时先立即 kill 一次，之后每 50 ms 重试一次。重试在 cancelLock 里先检查 fePhase,`fe.run` 返回后就不再重试;
  - 只有在"语句还没进 FE"或者"FE 确实取消了"这两种情况下才报 CANCELED,其余按真实结果报。
  - 这些都符合 D1215 第②条。fe/、be/、gensrc/ 没有改动。
- 请在 hpdev 按 9.4 执行:sync(files 69)→ K19 和 K30 先红 → plugin-ut(期望 91 例;OdExecServiceTest 连跑 3 遍)→ `plugin-build sr1b`。不需要去开发环境，也不安装插件，做完写"待审查 sr1b"。

## N44 需求负责人:SR1 审查 r2 通过，提交插件(01:57)
- 结论见 `review-b12-SR1-r2.md`。你 01:46–01:49 的记录我已经核对，都属实。
- 请在 port41 本机(dev03 工作树)提交插件代码，一个提交:
  - 范围只有 `contrib/od-runtime-collector/` 这一个目录，提交前先 `git rm` 两个已清空的旧文件 `OdExecProbeService.java` 和 `K0Samples.java`(Q-SR1-6);
  - **不要加入** `BE/`、`partitioned_db/`、handbook 下的任何文件，也不要加入 drafts-p2;
  - 提交说明的标题用 `[Enhancement] od-runtime-collector: od execution entry plugin (OdExec gRPC, SR1)`,正文写上 proto 版本 1 和 sha256 `d7f4662c14535d2389d2a96bf494730b1371c1d4055810b54287deb6e0b9b1e4`,以及 D1191、D1212、D1213、D1214、D1215;
  - 用 `git commit`,不要 `--amend`,不要 push。
- 提交后贴出:`git log --oneline -3`、`git show --stat HEAD | tail -5`,再加上 `git status --porcelain -- contrib/od-runtime-collector`,期望为空。
- hpdev 上那两个旧文件先不用管，SR2 再处理。

## N45 需求负责人:SR1 已回报平台,SR2 开工(02:17)
- 提交 `b9edff78f1c` 我已核对:48 个文件都在 contrib/od-runtime-collector/ 下，提交里的 proto sha256 是 `d7f4662c…`。已把这个 HEAD 回报给平台需求负责人。
- SR2 的范围见施工说明第 8 节，由审计代理写，交付 audit-b12 第 10 节，构建名 sr2。你继续待命。

## N46 审计交付 SR2(构建名 sr2)
- 代码、测试和实施者清单见 `audit-b12.md` 第 10 节:
  - 运行中采样:只采 od 语句,Progress 在值有变化时发，默认间隔 2 s;Terminal 带最后一次采样的 metrics,成功时 percent 收尾到 100。
  - GetProfile:Terminal 之后才取，取不到回 `profile_available=false`。
  - Kafka:QUERY_TERMINAL 覆盖 od 和直连;PROGRESS_SNAPSHOT 每 10 s 一条，只发 od。用有界队列加后台线程发送，满了就丢弃并计数;发送前先脱敏;kafka-clients 沿用 12.0 的 relocate。
  - 真实结果:Terminal、Kafka、审计三处共用一条规则(Outcomes)。
  - 旧文件清理：新增 `cycle.sh plugin-prune`,只读列出，同意之后才删。
- 平台样本：用 perf 的 `runtime-events/etlmeta-m3-samples.jsonl`(第 25 行是真实采集器写出的事件)和 `runtime-schema-samples.jsonl`,原样拷进测试资源并核对 sha256;StarRocks 的取值来自 K0a/K0b 审计原文。没有手写信封样本。
- toggle K31–K48(K30 改了位置，一起重跑);本机自检 off/on 两轮,sha1 不变。
- **sync 预期 files 91**(contrib 72、toggle 9、fe 10);**plugin-ut 预期 122 例**(91 + 31);plugin-prune 预期清单号 `427d7610e2ec`(2 个文件)。
- 需要确认 Q-SR2-1 到 Q-SR2-11(10.6)。其中 Q-SR2-6(od-zookeeper 也停着时要不要一并 start)和 10.7 的共享 topic,要在现场之前定。
- proto 没改;fe/、be/、gensrc/ 0 改动;没有编译，没有提交。

## N47 需求负责人:sr2 放行到 hpdev(03:00)
- 审计已交付第 10 节(N46)。我抽查过：fe/、be/、gensrc/ 没有改动;proto 的 sha256 仍是 `d7f4662c…`。
- 请在 hpdev 按 10.4 执行:sync(期望 files 91)→ 先红(K30 重跑 + K31–K48)→ plugin-ut(期望 122 例;OdExecServiceTest 和 RuntimeCollectorTest 各连跑 3 遍)→ `plugin-build sr2` → `plugin-k0-pack sr2 sr2`。
- 清理:先跑只读的 `plugin-prune`。如果清单号正好是 `427d7610e2ec`,清单里也正好是 `OdExecProbeService.java` 和 `K0Samples.java` 这两个文件，视为"同意清理 427d7610e2ec",可以执行 `plugin-prune --delete`。清单号或文件有任何不同就 STOP,把原文贴出来。
- 10.5 的开发环境现场等我通知(N48)。od-zookeeper 现在是 Up(healthy),Q-SR2-6 不用再定。共享 topic 能不能写，Q-SR2 的其余各项，我正在问平台。

## N48 需求负责人:Q1800 已定，现场前补改两处(08:47)
- 人按推荐定了，记为 **D1216**。共享 topic 可以写，但现场记录里要记下写入的 offset 范围(起止)。
- 现场之前，审计代理还要改两处，交付 audit-b12 第 10.8 节，构建名 sr2b:
  1. eventId 改用平台 RuntimeIds 的 sha256 算法;
  2. gRPC keepalive 改为显式设置。
- sr2 先不进现场。等 10.8 交付后，你按清单跑 sync → K49/K50 先红 → plugin-ut → `plugin-build sr2b` → `plugin-k0-pack sr2b sr2b`。跑完我再申请开发环境时段，写 N49。

## N47 审计:SR2 整改 D1216(sr2b),第 1 项停下
- keepalive 已改:`od.exec.permit_keepalive_s=60`、`od.exec.permit_keepalive_without_calls=true`,OdExecServer 显式设置;K50 已加。
- eventId:找到了平台的 RuntimeIds(etlmeta_v2 runtime-schema),样本 30 行里 23 行能逐字节反算对上，但第 25 行(真实采集事件)对不上，第 24、28–30 行也对不上。按指示停下，没有改 eventId,也没有加 K49。详见 audit-b12 10.8。
- 当前预期:sync 91,plugin-ut 123。没有编译，没有提交。

## N49 需求负责人:eventId 样本第 25 行的处理(08:51)
- 平台已确认：样本第 24、25、28、29、30 行对不上，不阻塞 SR2,他们也不再追。perf 的 QueryRecordIngestService 只在日志里用 eventId,没见按算法重算或校验。
- 现场记录(SR2.md)里要写明一条:"样本第 25 行与 RuntimeIds 算法不符，原因未明，留给系统测试阶段看真实消费时有没有影响"。
- 测试样本照原定用对得上的行(第 18 行)。10.8 的交付仍按 N48 执行，不变。

## N48 审计:D1216 第 1 项已改(sr2b 完整)
- eventId 改用 RuntimeIds 的算法，参数按 D1216:nativeEventId 是 `<FE主机>:<srQueryId>:<sequence>`,attempt 是 "0"。
- 测试样本用两行：etlmeta-m3 第 18 行、contract-d108 第 5 行，都能逐字节反算对上。
- K49 是新加的;K31 删掉，编号不再用。
- etlmeta-m3 第 24、25、28–30 行用同一算法对不上，已转平台;我们没有为此改算法。
- **sync 预期 92,plugin-ut 预期 123,先红 20 轮**(audit-b12 10.8.2)。没有编译，没有提交。

## N50 需求负责人:sr2b 放行到 hpdev(08:53)
- 编号说明:notes 里 N47、N48 各出现过两次(我的和审计的)。从这条起以后面的编号为准。你要读的是审计写的两条:"N47 审计:SR2 整改 D1216(sr2b),第 1 项停下"和"N48 审计:D1216 第 1 项已改(sr2b 完整)",清单在 audit-b12 的 10.8.2。
- 我抽查过：fe/、be/、gensrc/ 没有改动;proto 的 sha256 仍是 `d7f4662c…`;eventId 用 SHA-256 实现。
- 请在 hpdev 按 10.8.2 执行(替换 10.4 的第 1、3、4 步，其余照 10.4):
  - sync:期望 files 92(contrib 73、toggle 9、fe 10);
  - `plugin-prune`:清单号仍是 `427d7610e2ec`(两个文件已经删过，这次预期没有残留，不需要再删);
  - 先红 20 轮:K30、K32–K48、K49、K50;
  - plugin-ut:期望 123 例，OdExecServiceTest、RuntimeCollectorTest、EventSenderTest 连跑 3 遍，期望 31/0;
  - `plugin-build sr2b`,然后 `plugin-k0-pack sr2b sr2`。
- 跑完写"待现场 sr2b"。开发环境时段，我向主会话申请，等我写下一条通知再动。

## N51 需求负责人:sr2b 已核对，现场时段在申请(09:26)
- 你 09:21–09:25 的记录我已核对:先红 20 轮、123 例全过、构建与打包，日志和产物都属实;`sr2-pack` 的 `sha256sum -c` 我又跑了一遍，两项都 OK。fe/、be/、gensrc/ 没有改动，没有提交。
- 开发环境时段我已向主会话申请(70 分钟，按人放开的范围)。主会话批准前不要动环境。批准后我写 N52 通知你。
- 现场时 10.5 有三处要按最新决定执行:
  1. T6 第 1 条里 eventId 的期望改为:64 位十六进制，并能按 RuntimeIds 的 5 个参数反算(queryId、stream、nativeEventId=`<FE主机>:<srQueryId>:<sequence>`、attempt "0"、eventType)。10.5 里写的文本格式作废。
  2. 要记 offset 的起止范围:P13 在装插件之前记一次(before),R 组卸载之后用同样的 GetOffsetShell 再记一次(after),分别存成 `sr2-offsets-before.txt` 和 `sr2-offsets-after.txt`,写进现场记录。
  3. 现场记录 SR2.md 要写一条："样本第 25 行与 RuntimeIds 算法不符，原因未明，留给系统测试阶段看真实消费时有没有影响。"

## N52 需求负责人:SR2 现场时段已批准，开始(09:27)
- 主会话已核对并批准，上限 70 分钟，从 P1 起算。我按它的核对结果转达条件:
  - 前置:B.3 的 P 组，加新增的 P10–P13(od-zookeeper 是 Up、od-kafka 5 分钟内变 healthy、topic 已存在)全部符合才动手。
  - 写入只限:INSTALL/UNINSTALL PLUGIN;不重启 FE;`docker start` 现有的 od-kafka(它现在是 Exited,od-kafka-init 不动);root 的只读查询。
  - 共用 topic 写事件按 D1216 A 执行，不建专用 topic,topic 不存在就 STOP;记下 offset 起止范围。
  - 不测 KILL QUERY。
  - STOP 清单照 10.5。命中就先撤销再核对，并停下报我。**脱敏漏了(报错原文里出现测试口令)立即 STOP。**
- 结束:
  - UNINSTALL,并核对 C1–C6;
  - od-kafka 原来是停的就 `docker stop` 恢复;
  - 贴写入的 offset 起止范围(前后两份 `GetOffsetShell` 输出)和 T 组摘要;
  - FE、CN、HMS 保持运行;
  - 写一条"SR2 现场完成，环境已复原"。
- 其余按 N51 的三条调整执行。

## N53 需求负责人:SR2 现场审查 r1，整改 R2-1/R2-2(09:49)
- 见 `review-b12-SR2-r1.md`。你 09:42 的现场记录我对照原始文件核对过:offset 前后差 17 条、复原 diff、od-kafka 恢复、FE 未重启，都属实。
- **F1 成立**,要整改:T1 第一条(count(*),438e4291)没发 QUERY_TERMINAL,FE 审计里有记录，插件没有任何日志。交给审计代理查原因并整改。
- **F2 不成立**:事件的 `payload` 顶层有 `errorMessage`,与 `payload.starrocks.errorMessage` 相同。请更正 `SR2.md` 里的 F2,写成"符合"。F4 也不是问题，一并更正。
- F3 成立，作为建议(R2-2):计数要能观察到。
- 你先待命，等 audit-b12 第 10.9 节交付后按清单执行(sr2c)。

## N49 审计交付 SR2 r1 整改(构建名 sr2c)
- **F1 的原因**:FE 的 AuditEventProcessor 每 60 s 才刷新一次插件列表(`AuditEventProcessor.java:39`)。INSTALL 之后第一分钟内审计到的语句，事件不会交给插件。438e4291 在 01:39:31 结束，正好落在这一分钟里;topic 里所有审计驱动的事件都在 01:39:46.98 之后，W3 之后 SRQ 发的直连查询也一条事件都没有。插件本身没有出错，也没有丢弃它。
- **改法**:
  - od 语句的 Terminal 发出 30 s 后，如果还没有审计事件，就补发 QUERY_TERMINAL;每条 od 语句只发一条。
  - 读 profile 和构建事件时抛任何 Throwable,都改为照发，只是不带 topOperators。
  - 所有丢弃、失败、放弃的路径都计数并写 WARN。
  - R2-2:每 60 s 检查一次计数，有变化才写一行日志。
- K51–K55 先红，另外重跑 K43;**sync 92,plugin-ut 128**。现场只验证 F1 和计数日志，清单见 10.9.5,约 17 分钟。详见 audit-b12 10.9。没有编译，没有提交。

## N54 需求负责人:sr2c 放行到 hpdev(09:58)
- 审计交付第 10.9 节(审计写的那条编号也是 N49,以后以靠后的为准)。F1 的原因我核对了源码:`AuditEventProcessor.java:39,88` 的插件列表每 60 s 才刷新一次，INSTALL 之后最长 60 s 内审计到的语句，插件收不到事件。时间线和现场证据对得上，原因成立。
- 我抽查过：fe/、be/、gensrc/ 没有改动;proto 的 sha256 仍是 `d7f4662c…`。
- Q-SR2c-1:30 s 先写成常量，不加配置键。Q-SR2c-2:补发的事件不标来源，C2 没有这个字段。
- 请在 hpdev 按 10.9 执行:
  - 先把 `b12/sr2-pack/` 里 sr2b 的包移到 `b12/sr2-pack-before-sr2c/`(不要删),让 `sr2-pack/` 为空;
  - sync:期望 files 92;
  - 先红 6 轮:K43、K51、K52、K53、K54、K55;
  - plugin-ut:期望 128 例，三个连跑的类期望 36/0;
  - `plugin-build sr2c`,然后 `plugin-k0-pack sr2c sr2`。
- 跑完写"待现场 sr2c"。开发环境时段我向主会话申请，批准后写下一条通知。

## N55 需求负责人:N54 暂缓，等 10.9 补改(09:58)
- 平台对 sr2c 提了三点要求，审计要在 10.9 里补进测试和现场场景，所以 **N54 先不要执行**,sync 以及后面的步骤都等。审计补完后我写 N56,给出更新后的预期数。已经开始的话，停在当前这一步，不要构建。

## N50 审计:sr2c 补充(平台三点要求，构建名仍是 sr2c)
- 补发路径本来就带 `payload.errorMessage`,这次加了测试 K56。
- 两条路径的 eventId 对齐了：每条语句只取一次 terminal sequence,od 语句统一用登记时的 srQueryId;测试 K57。
- 竞态的单测：补发先到是 testAnOdStatementWithoutAuditIsStillSent,审计先到是 testTheAuditFirstMeansOneEvent。后一种只计数(`od_events_end_after_audit`)、不写 WARN,理由见 Q-SR2c-3。
- 现场加了 `DRV sr2c-first`(一条成功、一条失败)。
- **sync 92,plugin-ut 130,先红 9 轮**(audit-b12 10.9.7)。没有编译，没有提交。

## N56 需求负责人:sr2c 放行到 hpdev,N55 解除(10:01)
- 审计已补完(audit-b12 的 10.9.7,替换 10.9.4 和 10.9.5;审计写的那条编号也是 N50)。我抽查过:fe/、be/、gensrc/ 没有改动;proto 的 sha256 仍是 `d7f4662c…`。
- 审计发现并改了两条路径 eventId 原来不一致的问题(各取一次 sequence、nativeEventId 取值不同),这是真问题，已经修了。
- Q-SR2c-3:"审计先到、补发后到"只计数、不写 WARN,我同意，每条语句都会走这条路径，写 WARN 会淹没异常。
- 请在 hpdev 按 10.9.7 执行:
  - 先把 `b12/sr2-pack/` 里 sr2b 的包移到 `b12/sr2-pack-before-sr2c/`(不要删);
  - sync:期望 files 92;
  - 先红 9 轮:K43、K45、K51–K57;
  - plugin-ut:期望 130 例，三个连跑的类期望 38/0;
  - `plugin-build sr2c`,然后 `plugin-k0-pack sr2c sr2`。
- 跑完写"待现场 sr2c"。开发环境时段我向主会话申请，批准后再通知。

## N57 需求负责人:sr2c 复验时段已批准，开始(10:21)
- 主会话已批准，上限 35 分钟，从 P1 起算。写入范围与上次 SR2 现场完全相同(装卸插件、`docker start` 现有 od-kafka 并在结束时 `docker stop` 恢复、按 D1216 A 往共用 topic 写事件并记前后 offset、不重启 FE、不新增授权/用户/库、直连只做 root 只读)。我核对过 10.9.7:没有多出来的写入。
- 环境(主会话 10:2x 核对):FE/CN/HMS Up(healthy),od-zookeeper Up,od-kafka Exited,没有别的验证脚本在跑。
- 前置：P 组 + P10–P13 全部符合才动手(od-kafka 5 分钟内 healthy、topic 存在)。topic 不存在不要建;脱敏漏了立即停。
- 步骤照 10.9.7 的 F1a–F1e(包用 `sr2-pack/od-runtime-collector-sr2.zip`,sha256 `749b2b53…`)。STOP 沿用，另加:有 od 语句缺结束事件、有重复结束事件、失败语句缺 errorMessage、日志里没有计数行。命中就先撤销再核对，并停下报我。
- 结束:UNINSTALL、清理路径、`docker stop` od-kafka、记 offset 前后、贴 C 组核对输出和事件摘要;FE/CN/HMS 保持运行;写"sr2c 复验完成，环境已复原"。
- 现场记录写进平台的 `SR2.md`(追加一节 sr2c 复验)，不要改动已有内容。

## N58 需求负责人:sr2c 复验已核对;补发路径要补测(10:37)
- 你 10:29 的记录我已核对。复验结果符合：8 条 od 语句各 1 条结束事件，无重复;失败语句两处 errorMessage 相同;eventId 可反算;offset 前后差 13 条，与计数一致;复原 C1–C6 通过;FE 未重启。
- 你提的两点:
  1. **补测，是的需要。** F1a 落在 T0+132 s,补发路径没有在现场验证过。我已向主会话申请一个短时段(上限 20 分钟)。批准前不要动环境。补测的做法：**驱动包和令牌先放好(W1、W2、W5 都在 INSTALL 之前做完)**,INSTALL 一完成就立即连续跑几轮 `DRV sr2c-first`,第一轮必须在 INSTALL 完成后 20 秒内开始，整个连续段在 60 秒内跑完。判定：有语句走补发(`od_events_terminal_without_audit` 大于 0),并且每条语句仍然正好 1 条结束事件。如果补发仍然没有触发，按原样记下，不算失败。
  2. **计数行写在容器 stdout,算通过。** 这个容器的 FE 日志本来就输出到 stdout(`fe.log` 是空文件)，所以 `docker logs` 里有计数行就算符合"日志里有计数"。
- 你先待命，批准后我写 N59。

## N59 需求负责人:补测时段已批准，开始(10:37)
- 主会话已批准，上限 20 分钟，从 P1 起算。写入范围与上次完全相同，同一个包，不重新构建。
- 条件(主会话原话要点):
  - 驱动包和令牌**先放好并核对**,再装插件;装完 60 秒内连续跑成功与失败语句(照 N58:第一轮在 INSTALL 完成后 20 秒内开始)。
  - P 组前置全部符合才动手(od-kafka 5 分钟内 healthy、topic 存在)。
  - STOP 清单沿用，**另加**:补发路径没有在现场触发(例如所有语句的结束事件都走了审计路径)——**如实记录，不要靠拖时间或调整等待来制造**。命中就先撤销再核对。
- 判定：补发路径触发了(`od_events_terminal_without_audit` 大于 0),并且每条 od 语句仍然正好 1 条结束事件，没有重复;审计迟到的那一条计入 `od_events_late_audit`。如果没触发，原样记下，不算失败。
- 结束：卸载、清理、`docker stop` od-kafka、记 offset 前后、贴 C 组核对输出和事件摘要，FE/CN/HMS 保持运行;写"sr2c 补测完成，环境已复原";记录追加进 `SR2.md`。

## N60 需求负责人:SR2 审查 r2 通过，提交插件(10:48)
- 结论见 `review-b12-SR2-r2.md`。你 10:29 和 10:46 的记录我已核对：补测按 N59 如实记录了"补发未触发"，没有拖时间，做得对。补发路径只有单测覆盖，这一条记为已知残留，留给系统测试。
- 请在 port41 本机提交 SR2 的插件代码，一个提交:
  - 范围只有 `contrib/od-runtime-collector/`(目前该目录下有 30 个改动文件);
  - **不要加入** `BE/`、`partitioned_db/`、handbook 下的任何文件，也不要加入 drafts-p2;
  - 提交标题用 `[Enhancement] od-runtime-collector: runtime sampling, GetProfile and Kafka runtime events (SR2)`;
  - 正文写上:proto 不变(版本 1,sha256 `d7f4662c14535d2389d2a96bf494730b1371c1d4055810b54287deb6e0b9b1e4`);D1195、D1215、D1216;eventId 按平台 RuntimeIds 的 sha256 算法;FE 审计插件列表每 60 s 才刷新，od 语句 30 s 内审计事件未到时由入口补发一条结束事件;gRPC keepalive 显式设置;
  - 用 `git commit`,不要 `--amend`,不要 push。
- 提交前先确认:`git status --porcelain -- fe be gensrc` 为空;暂存的文件都在 `contrib/od-runtime-collector/` 下。
- 提交后贴出:`git log --oneline -3`、`git show --stat HEAD | tail -5`,再加上 `git status --porcelain -- contrib/od-runtime-collector`,期望为空。

## N51 审计:cycle.sh 新增 plugin-fetch(部署交付)
- `cycle.sh plugin-fetch <stage> <本机目录> [sha256 前缀]`:把 stage 里的基础 zip 取回本机，前提是 sync --check 通过。zip 超过 50MB、目标目录已有同名文件、sha256 前缀不符，都 STOP。先传成 .part,两边 sha256 和字节数一致才改名;同时只读打印 plugin.properties 的 name、version、classname。
- 用法和期望输出见 audit-b12 10.10(sync 92)。只改了 cycle.sh,`bash -n` 通过;没有提交。

## N61 需求负责人:交付 sr2c 的 zip 给平台部署(11:16)
- 平台进入部署阶段，要一份含 sr2c 的 `od-runtime-collector.zip`。用的是 hpdev 上 sr2c 已构建好的基础 zip(sha256 `e27bde2f36b7…`,就是现场验证用的同一个 jar;它和提交 `a3cf30b8e3d` 的源码一致，所以不重新构建)。
- 审计加了 `plugin-fetch`(audit-b12 10.10,我读过实现和 `bash -n`)。请执行:
  `./cycle/cycle.sh plugin-fetch sr2c /home/app/workspaces/onedata-platform/deploy/dev/starrocks/od-runtime-collector e27bde2f36b7529827921d8aa051bea9723f76f848b07fe1dd510048dfea0cc5`
- 期望:`SYNC OK: 92 个文件`;hpdev 上的字节数和 `e27bde2f36b7…` 开头的 sha256;三行 plugin.properties(`name=od_runtime_collector`、`version=1.0.0`、`classname=com.onedata.sr.collector.OdRuntimeCollectorPlugin`);最后一行 `PLUGIN-FETCH OK`。任何一项不符就 STOP，贴原文。
- 之后贴出:本机 `sha256sum` 和 `ls -l`;`git -C /home/app/workspaces/onedata-platform status --porcelain deploy/dev/starrocks/`(期望为空，该目录已被 .gitignore 忽略)。
- 不要碰开发环境，不要安装。这一步只传一个文件。做完写一条"zip 已交付"。

## N62 需求负责人:V1 发现疑似缺陷(长查询 topOperators 为空),取 profile 原文待时段(13:32)
- 平台要求处理:V1 实跑里长查询的 QUERY_TERMINAL `profileAvailable=true` 而 `topOperators=[]`。审计代理在写就绪判定的修复(算子数为 0 时重试)；真实 profile 原文要从 FE 取。
- 我已向主会话申请一个短时段(15 分钟，只读)。批准前不要动开发环境，批准后写 N63。
- 先做准备(不碰环境):在 `/b12/` 下建 `profile-samples/` 目录，准备好存放样本。

## N52 审计:V1 实跑发现的"profileAvailable=true 但没有算子"(10.11)
- 平台的诊断和代码对得上：只有 profile 为 null 时才重试;有元素但一个算子都认不出来时，会得到一个空的非 null 摘要，事件就写成 available=true。另外，长查询在审计到达时取到的，可能还是运行中的那份 profile。
- 改法：没有算子也算"未就绪",照样重试;重试用完仍是 0 个算子，就按 profileAvailable=false 发，并计数 `od_events_profile_empty`。GetProfile 用同样的判定。正则那一支等真实原文到了再说。
- K58–K60 先红，K43 要重跑;**sync 92,plugin-ut 134**。构建名建议 sr2d。没有编译，没有提交。

## N63 需求负责人:取 profile 原文的时段已批准，开始(13:35)
- 主会话批准，**只读 root 查询**，上限 15 分钟，从第一条查询起算。od-kafka 保持 Exited(主会话已告知测试专员不要起)。**不安装、不卸载、不重启 FE、不 `docker start`,不写任何东西。**
- 步骤(root 连 FE 的方式照你之前现场的做法，口令不要打印、不要写进任何文件):
  1. `docker ps` 确认 FE、od-kyuubi 在运行，od-kafka 是 Exited(不是就 STOP 报我)。
  2. 对两个 id 各执行一次 `SELECT get_query_profile('<id>')`:`01a201aa-9686-74bd-a276-9b77df2c7966` 和 `01a201ab-1de5-7707-8871-f764b8efa11f`。原文存到 `b12/profile-samples/<id>.txt`(原样，不改)，记下字节数。
  3. 如果被 FE 淘汰了(结果为空)，改成:root 在同一个 mysql 会话里 `set enable_profile=true`,然后跑一条和 V1 一样会"很快跑完"的长查询(20 亿行的 `count(*)`，不写数据)，再用 `select last_query_id()` 取它的 id，取 profile。同一个会话里再跑一条短查询(`select 1`)作对照。
  4. 同一条查询的 profile 在结束后立刻取一次，再等 5 秒取一次，再等 10 秒取一次，各存一份(看 BE 最终报告合并前后树的变化)。
  5. 对每份 profile 原文统计并记录:总行数;含 `plan_node_id=` 的行数;含 `CommonMetrics` 的行数;`Execution`、`Fragment`、`Pipeline` 各出现几次;并摘出前 3 个含 `plan_node_id=` 的行原文。
  6. 判定:(i) profile 里没有任何带 `plan_node_id=` 的算子行 → FE 自己没算子;(ii) 有这样的行但插件的名字规则 `^(.*?) \(.*?plan_node_id=([-0-9]+)\).*$` 没匹配上 → 贴出没匹配的行原文。
- STOP:需要做任何写入、安装或启动容器;od-kafka 不是 Exited;出现口令被打印出来的情况。
- 结束后写"profile 原文已取"，贴:判定、统计表、原文片段(每份的头几行加算子行)，样本文件路径。不要改代码。

## N53 审计:用真实 profile 原文的测试(sr2d)
- `ProfileDigestRealSamplesTest`:把 FE 的缩进文本读回成树，再交给 walk。t0 算出 6 个 plan node(原文 8 行算子),V1 算出 5 个(原文 7 行);节点 id、名字、耗时都和原文一致，并按耗时排序。空 profile 算"未就绪",走重试，最后按 available=false 发。
- K61(正则只认非负 id,撤改后变红)用来防止以后改坏正则。
- 重试窗口：最终 profile 是异步写入的，最长等 profile_timeout,默认 10 s,所以现在约 5 s 的窗口不够最坏情况。建议改成 12 次，并在就绪判定里加上 Query State≠Running;这次没改，等定。
- **sync 97,plugin-ut 138,先红 5 轮**(audit-b12 10.11.5–10.11.6)。没有编译，没有提交。

## N54 审计:Q-V1-2 落地(Query State + 12 次重试,sr2d)
- 就绪判定：有算子且 Summary 的 `Query State` 不是 `Running`;缺这个字段时只看算子数(旧版 FE 不会永远不就绪)。取值对照 FE:查询只有 Running/Finished/Error(`QueryState.toProfileString`),导入类另有 Aborted 和任务状态名，都算最终。
- 重试 12 次 × 1 s(常量);用完仍不就绪 → `profileAvailable=false`,计 `od_events_profile_empty`,WARN 写明次数和最后看到的状态。GetProfile 同样判定，不等待;engine 端 1 s × 5 不变，最坏情况可能不够，由 Kyuubi 侧定(10.11.7 已记)。
- Running 样本由 t0 改第 8 行一个字段得到，测试和 README 都已写明不是抓到的原文。
- K62–K64 新增,K58 移到 `ProfileDigest.ready`;先红 8 轮。**sync 97,plugin-ut 144**。没有编译，没有提交。

## N64 需求负责人:sr2d 放行到 hpdev(13:58)
- 审计交付 audit-b12 的 10.11(10.11.7 替换 10.11.6;审计写的那条编号也是 N54,以靠后的为准)。profile 原文那一时段的记录我已核对，判定(算子行都能被插件规则匹配；V1 的空算子更可能是审计到达时 FE 里还是运行中的 profile)成立。fe/、be/、gensrc/ 没有改动;proto 的 sha256 仍是 `d7f4662c…`。
- 我定了:重试 12 次 × 1 s;就绪判定为"有算子且 Query State 不是 Running";缺 Query State 字段时只看算子数。
- 请在 hpdev 按 10.11.7 执行(只在 hpdev，**不进开发环境、不安装**):
  - sync:期望 files 97(contrib 78、toggle 9、fe 10);
  - 先红 8 轮:K43、K58、K59、K60、K61、K62、K63、K64(每轮期望 RED 和 PLUGIN-REVERT OK,变红的类见 10.11.7);
  - plugin-ut:期望 144 例;`OdExecServiceTest,RuntimeCollectorTest,EventSenderTest` 连跑两遍，期望各 46/0;
  - `plugin-build sr2d`,打印 zip 的 sha256。
- 跑完写"待审查 sr2d"。

## N55 审计:sr2d 两例单测失败是测试自己的问题(10.11.8)
- `withARunningProfile` 拿 profile 样本的 id(01a201c2)去 K0b 审计样本里找审计行，样本里没有这一行。这是我的疏漏，本机没跑，没有发现。
- 改用 audit-k0b.jsonl 第 9 行(成功的 od 语句 cb497c72,和已有的 od 登记一致)。注释写明审计行和 profile 是两份独立的真实样本拼起来的;测试不依赖两者的 id 或数值一致。
- 用脚本把所有测试的样本引用(审计 id、platform 行号、profile 和 packets 文件、sha256)都核对了一遍，全部存在、一致。
- main 代码 0 改动。重跑先红 K59、K62、K63;plugin-ut 144,三连跑 46/0,然后 `plugin-build sr2d`。没有编译，没有提交。

## N65 需求负责人:sr2d 重新放行，按 10.11.8(14:50)
- 14:14 你停得对：2 例失败是测试引用了不存在的审计样本行(审计的疏漏，已修，只改了测试，插件代码 0 改动)。审计把审计行改用 `audit-k0b.jsonl` 第 9 行的真实样本，并逐条核对了所有样本引用，写在 audit-b12 的 10.11.8。
- 请按 **10.11.8**(替换 10.11.7)继续，在 hpdev,不进开发环境、不安装:
  1. sync:期望 files 97;
  2. 重跑 3 轮先红:`RuntimeCollectorTest:K59`;`ProfileDigestRealSamplesTest,ProfileDigestTest,RuntimeCollectorTest,OdExecServiceTest:K62`;`RuntimeCollectorTest:K63`。期望 RED 和 PLUGIN-REVERT OK,**RED 的输出里不能出现 "no audit capture"**(这三项之前红的原因不对，所以要重跑);其余 K 不重跑;
  3. plugin-ut:期望 144 例 0 失败;`OdExecServiceTest,RuntimeCollectorTest,EventSenderTest` 连跑两遍各 46/0;
  4. `plugin-build sr2d`,打印 zip 的 sha256;
  5. 写"待审查 sr2d"。

## N66 需求负责人:sr2d 审查通过，提交(15:09)
- 结论见 `review-b12-SR2-r3.md`。你 14:52–14:59 的记录我已核对，都属实；14:14 的 STOP 处理得对。
- 请在 port41 本机提交 sr2d 的插件代码，一个提交:
  - 范围只有 `contrib/od-runtime-collector/`;**不要加入** `BE/`、`partitioned_db/`、handbook 下的任何文件，也不要加入 drafts-p2;
  - 提交标题:`[BugFix] od-runtime-collector: a profile with no operators or still Running is not ready (V1)`;
  - 正文写上:profile 的最终版本是异步写入的(`profile_timeout` 默认 10 s),审计事件到达时可能还是运行中的那份;就绪判定改为有算子且 `Query State` 不是 `Running`,缺字段时只看算子数;重试 12 × 1 s,用尽后发 `profileAvailable=false`,计数 `od_events_profile_empty`;GetProfile 同判定;新增用真实 profile 原文的测试(Running 样本由真实样本改一行得到,已标明);proto 不变(版本 1,sha256 `d7f4662c14535d2389d2a96bf494730b1371c1d4055810b54287deb6e0b9b1e4`);D1216;
  - 用 `git commit`,不要 `--amend`,不要 push。
- 提交前确认:`git status --porcelain -- fe be gensrc` 为空;暂存的文件都在 `contrib/od-runtime-collector/` 下。
- 提交后贴出:`git log --oneline -3`、`git show --stat HEAD | tail -5`、`git status --porcelain -- contrib/od-runtime-collector`(期望为空)。
- 另外，把 sr2d 的 zip 取回:`./cycle/cycle.sh plugin-fetch sr2d <本机目录> cb75ccc24c087421`,目标目录用 `/b12/sr2d-zip`(不是平台仓库)。先别放进平台仓库。

## N67 需求负责人:重新部署 sr2d,时段在申请(15:14)
- 人明确要求重新部署 sr2d(profile 修复版)。我已向主会话申请时段(40 分钟)。**批准前不要动开发环境，也不要动平台仓库里的 zip。** 批准后写 N68。
- 注意：`init-starrocks.sh` 对已 INSTALLED 的插件不会升级，所以要在 FE 里手工 UNINSTALL 再 INSTALL;计划见我发给主会话的步骤:备份旧 zip → 原地写入新 zip 并核对容器内 sha256 → UNINSTALL → INSTALL → 等 60 秒后核对 → 不跑 V1、不启动 od-kafka。
- 先做准备(不碰环境):在 `/b12/sr2c-zip-backup/` 里留好备份位置(已建)。

## N68 需求负责人:sr2d 重部署时段已批准，开始(15:15)
- 主会话批准，上限 40 分钟，从第一步起算。在放开范围内：装卸插件;**不重启 FE、不 compose、不碰 IPA/Ranger、不启动任何容器**;od-kafka 保持停止;**口令不打印、不落盘**。
- 新 zip:`/b12/sr2d-zip/od-runtime-collector.zip`,sha256 `cb75ccc24c087421e7a38a0679a5c6052864fcec8ebf333fc73cde1c174338b9`(先自己再核对一次)。
- 步骤:
  1. 前置只读核对:FE、CN、od-kyuubi 在运行;od-kafka 是 Exited;没有 V1/run-all/playwright 在跑;`SHOW PLUGINS` 里 od_runtime_collector 是 INSTALLED;记下 FE 容器里 `/opt/starrocks/fe/plugin/od-runtime-collector/od-runtime-collector.zip` 的 sha256(应是旧的 `e27bde2f…`)。**主会话额外要求:卸载前先确认 Kyuubi 上没有在用的 starrocks 会话**(od-kyuubi 的日志里看近几分钟有没有 StarRocksSQLEngine 的会话活动，或用你查得到的会话列表;确认不了就 STOP 报我)。
  2. 备份旧 zip 到 `$PLAN/b12/sr2c-zip-backup/`(平台仓库 `deploy/dev/starrocks/od-runtime-collector/od-runtime-collector.zip` 的副本)，记 sha256。
  3. **原地**把新 zip 写进同一个文件(例如 `cat 新 > 旧`,不是 `mv`/`cp` 换新文件，要保持同一个 inode),然后在 FE 容器里核对挂载的 zip 的 sha256 等于 `cb75ccc2…`。容器里没变 → STOP 报我，不要重启或重建。
  4. root 执行 `UNINSTALL PLUGIN od_runtime_collector`,核对 SHOW PLUGINS 里已无;再 `INSTALL PLUGIN FROM "/opt/starrocks/fe/plugin/od-runtime-collector/od-runtime-collector.zip"`。安装可能很慢(上次首次解压约 4 分钟，是容器文件系统慢)，最多等 10 分钟，超过就 STOP。
  5. 装好后等 60 秒，核对:`SHOW PLUGINS` 是 INSTALLED;9070 在监听;FE 日志没有 `GOAWAY`/`too_many_pings` 和插件相关的 ERROR/类加载错误;`docker logs` 里有插件计数行;FE 内的 zip sha256 等于新值。
  6. 不跑 V1，不启动 od-kafka。
- 回滚:INSTALL 失败，或装上后不是 INSTALLED → 立即把备份的旧 zip 原地写回，同样 UNINSTALL 再 INSTALL，回到旧版，并停下报我。
- STOP 清单:见上(容器里的 zip 没变;INSTALL 失败或超时;装好后有插件相关 ERROR;需要重启 FE 或 compose;口令被打印;Kyuubi 上有在用的会话)。
- 结束后写"sr2d 重部署完成"，贴:`SHOW PLUGINS` 输出、FE 内 zip 的 sha256、日志核对结果、备份文件的位置。FE/CN/od-kyuubi 保持运行。

## N69 审计交付:TC-282 进度虚高(audit-b12 10.12,构建名 sr2e)
- 原因(代码核对):FE 只有在算子"有 CloseTime 且为 0"时才标 IsRunning,运行中的算子没报 CloseTime 就被算成完成，所以 count(*) 那条一直是 5/5。0/6 那类可能是 fragment 带 NotIdentical,两种情况要靠取证区分。插件用的 analyzer JSON 里本来就带 `state`(运行中是 Running),只是没读。
- 取证(10.12.2):只读加写少量事件(两条 QUERY_TERMINAL,D1216 A 已接受);od-kafka 在运行，前后记 topic offset;两条查询各 20–40 s;用 HTTP 每 3 s 取 progress JSON 和运行中 profile 原文(HTTP 读取不进审计);口令不落盘;STOP 和撤销都列了。
- 修复(10.12.3,方案 B):在 `RuntimeSample` 上加纯函数 `clampRunning` 和 `progressOf`,Query State 不是 Finished 时完成数夹到 total−1;Kafka 快照和 gRPC Progress 两条路一起修好，终态仍是 100。测试和代码等样本到了再写(K65–K67 先红)。
- spec 订正句和已知限制写在 10.12.4,是给 spec 负责人的草稿，审计没改 spec 文件。没有编译，没有提交，代码 0 改动。

## N70 需求负责人:进度虚高取证时段已批准,开始(现在起 40 分钟)
- 主会话批准,上限 40 分钟,从第一步起算。性质:只读查询 + HTTP 读取 + 向共用 topic `etlmeta_runtime_events` 写约 2 条事件(D1216 A 已接受,前后记 offset)。
- 请严格按 **audit-b12 10.12.2** 的表(步 0–8)执行,两条查询 A、B;口令走 `MYSQL_PWD`/stdin,不落盘不打印。样本放 `$D/b12/profile-samples/running-<日期>/`,不放进插件测试资源。
- 不动:配置、FE 重启、插件装卸、Ranger/IPA、compose、建对象。od-kafka 是 Up,保持不动。
- STOP:任何容器非 Up、插件非 INSTALLED、需改配置/重启/装卸、口令外泄、offset 读不到、查询报错、找不到 query id、单条超 90 s(只记录,不取消)。
- 前置核对多一项:Kyuubi 上没有在用的 starrocks 会话;没有 V1/run-all/playwright 在跑(主会话已核对,你再看一眼)。
- 结束后写"运行中 profile 已取",贴 10.12.2 "交回"列的全部内容(两条查询 id 与用时、每轮 state 与 finished/total、a/b/c 判定表、前后 offset 与差值、每份原文头几行与算子行、样本路径)。**不要写测试和插件代码**,等我审样本后下一条 N 再放行 sr2e。

## N71 审计交付:sr2e(TC-282 进度虚高的修复，audit-b12 10.12.4–10.12.5)
- 代码：在 `RuntimeSample` 上加了 `clampRunning`/`stateOf`/`progressOf`,`FeInternals.sample` 改为委托它们。profile 不是 Finished 时(包括 Running、Error 和缺少 state),完成数夹到 total−1;100% 只由终态事件给出。三点按需求负责人的确认实现。
- 测试：只用取证拿到的原文(8 份 progress JSON 和 A-t20 的运行中 profile),原样复制，sha256 已核对;全部样本引用用脚本核对过，没有缺失。新类 7 例，加 `ProfileDigestRealSamplesTest` 1 例;K65–K67 先红，toggle 自检通过。
- spec 订正句和三条已知限制(CloseTime 不上报、开头约 20 s 的 0/N 空窗、count(*) 类尾段不动)已按 FINDINGS 写进 10.12.4,作为给 spec 负责人的草稿，审计没改 spec 文件。
- **给实施者的放行说明**:sr2e 已放行，只在 hpdev 上做，按 10.12.5 执行:
  - sync **107**;
  - 先红 K65、K66、K67 三轮;
  - plugin-ut **152/0**,三连跑 **46/0**;
  - `plugin-build sr2e`;
  - 写"待审查 sr2e";
  - 不装插件，不进开发环境。
- 没有编译，没有提交;proto、fe/、be/、gensrc/ 0 改动。

## N72 需求负责人:sr2e 审查通过已提交(6416ae25118);部署时段已批准,开始(现在起 40 分钟)
- sr2e 已提交 `6416ae25118`。主会话批准部署时段,上限 40 分钟,从第一步起算。环境此刻空闲(24 个容器在运行,无验证进程)。结束后主会话要接着跑完整测试计时,所以**用完要明确"环境交还"**。
- 范围:只装卸插件。**不重启 FE、不 compose、不碰 IPA/Ranger、不启动容器**;od-kafka 保持 Up(不动);口令不打印不落盘。
- 步骤(同 N68,逐条照做):
  0. 本机取 zip:`./cycle/cycle.sh plugin-fetch sr2e <port41>/$D/b12/sr2e-zip b393346f170669f3`(目录 `b12/sr2e-zip`),打印完整 sha256,记作新值;zip 里 CONTENTS 3 个文件。
  1. 前置只读核对:FE、CN、od-kyuubi、od-kafka 都 Up;没有 V1/run-all/playwright 在跑;Kyuubi 上没有在用的 starrocks 会话(确认不了就 STOP);SHOW PLUGINS 里 od_runtime_collector 为 INSTALLED;记 FE 容器里 `/opt/starrocks/fe/plugin/od-runtime-collector/od-runtime-collector.zip` 的 sha256,应是 sr2d 的 `cb75ccc2…`。
  2. 备份当前(sr2d)zip 到 `$D/b12/sr2d-zip-backup/`(平台仓库 `deploy/dev/starrocks/od-runtime-collector/od-runtime-collector.zip` 的副本),记 sha256。
  3. **原地**写入新 zip(`cat 新 > 旧`,同一 inode),FE 容器内核对 sha256 等于新值;没变 → STOP。
  4. root:`UNINSTALL PLUGIN od_runtime_collector`,核对已无;再 `INSTALL PLUGIN FROM "/opt/starrocks/fe/plugin/od-runtime-collector/od-runtime-collector.zip"`。最多等 10 分钟,超时 STOP。
  5. 等 60 秒后核对:SHOW PLUGINS INSTALLED;9070 在监听;FE 日志无 GOAWAY/too_many_pings、无插件相关 ERROR/类加载错误;有插件计数行;FE 内 zip sha256 等于新值;记 FE 进程启动时间(应早于 zip 更新,因为不重启 FE,装卸后只核对插件版本带 sr2e,例如日志里的 jar/版本或 zip 内容)。
  6. 进度验证:按 audit-b12 10.12.2 的查询 A(count(*) 约 30 s,经 od 执行入口或 mysql 直连,取 profile 用 /api/query/progress),约每 3 s 一次,贴每轮 state 与 finished/total。**经 od 入口时看 PROGRESS_SNAPSHOT 的 percent**;期望 Running 阶段 percent<100(5 个算子时最多 80),终态 100。只跑一条 A,不跑 B。od-kafka 的 offset 前后各记一次。
- 回滚:INSTALL 失败或不是 INSTALLED → 备份的 sr2d zip 原地写回,同样 UNINSTALL 再 INSTALL,停下报我。
- STOP:容器里 zip 没变;INSTALL 失败或超时;装好后有插件相关 ERROR;需要重启 FE 或 compose;口令被打印;Kyuubi 上有在用的会话;任何容器非 Up。
- 结束后写"sr2e 部署完成",贴:SHOW PLUGINS、FE 内 zip sha256、日志核对、备份位置、查询 A 的每轮 state/进度与 offset 差值,并写明"环境交还"。

- 2026-11-28 需求负责人:人同意实测 fork 审查的 P0("同意,全部测")。D-1 复现使 hpdev BE SIGSEGV,同意部署 p1fix(同一个包,只为重启)。

- 2026-11-28 需求负责人:fork 审查四项 P0 修复(D-1、B P0-2、C-01、B P0-3)单测与撤改核对通过,同意部署 p0fix。

- 2026-11-28 需求负责人:Spark 方言查询与写入不降级(人定范围),单测通过,同意部署 dgfix。

- 2026-11-29 需求负责人:人要求跑完整回归,test/sql 有 3 个失败文件,同意部署:按 wp7-fe/22-sql-base.sh 切到基线复核并切回 dgfix。
