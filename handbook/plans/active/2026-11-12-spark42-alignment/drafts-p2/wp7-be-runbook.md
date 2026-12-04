# WP7 BE 全量回归跑法(需求负责人定稿,2026-11-17 人确认下发)

目标:在 hpdev 上用同一套方法跑分支和基线 `19dcb0cfb24` 的 BE 全量 UT,只报分支独有的失败、崩溃和超时。实施者**逐步照做,不自行改方法**;任何一步的结果和预期不符,就停在那一步写进 progress,等需求负责人回复。

## 0 原则(前几轮出问题的地方,都对应一条)
1. 只用项目自己的环境:`run-be-ut.sh` 的环境块原样照抄,不另写 runner,不另加环境变量。
2. 每棵树同一时刻只有一个测试进程。分支树和基线树之间可以并行。
3. 每个测试套件单独一个进程,外面套 `timeout`。一个套件崩了或挂了,只影响它自己,不需要"崩溃点续跑"的逻辑。
4. 构建只做一次。之后二进制的 sha 不允许再变。
5. 排除只按项目脚本自己的规则来,不按"看起来是环境问题"来排除。
6. 每一步都留下可核对的证据,包括命令、日志路径和计数。

## 1 清场(只读核对 + 停自己的东西)
1. `docker ps -a --format '{{.Names}}|{{.Status}}|{{.Networks}}'`,把输出贴进 progress。
2. 停掉所有 BE 驱动和测试进程。用 `ps -eo pid,args | grep -E "r5b-|starrocks_test"` 列出来,逐个按 PID 停,每个 PID 都记下来。只停本批起的进程。
3. 保留的容器只有两个:`r5b-ut-branch`(把 port41 挂到 `/workspace`)和 `r5b-ut-base`(把基线树挂到 `/up`)。`r5b-ut-jdk`、`nifty_cannon`、`r5b-upstream-ut` 一律只 `docker stop`,不删。集群容器 `hpdev-be`、`hpdev-fe` 不动。
4. 完成标准:`docker top r5b-ut-branch` 和 `docker top r5b-ut-base` 里只剩 `sleep infinity`。

## 2 核对两个容器的配置完全一致
1. 对两个容器各执行一次 `docker inspect <名> --format '{{json .Mounts}} {{.HostConfig.NetworkMode}} {{json .Config.Env}}'`,贴出来。
2. 必须满足四条:
   - 网络是 `bridge`;
   - 没有挂宿主机 JDK,`JAVA_HOME=/lib/jvm/java-17-openjdk`(镜像自带的);
   - 挂载只有三项:源码树、`/m2/repository`、`settings.xml`;
   - 镜像是 `starrocks/dev-env-ubuntu:4.1.7`。
   不满足的,先停下报给我，不要自己重建容器。

## 3 核对两棵树
1. **分支树**:hpdev 上的 port41 必须和本机工作树一致，包括 5b 还没提交的改动。对本机 `git diff --name-only 86116f0b415` 列出的文件和 `be/` 下的全部改动文件，两边各算一次 sha256 并比对，结果贴出来。
2. **基线树** `/tmp/r5b-upstream-hp`:
   - 核对它的提交确实是 `19dcb0cfb24`,看裁剪时留下的版本标记，或者对 5 个 BE 核心文件做 sha 比对;
   - `be/test` 下的非代码文件清单和分支逐一 `diff`,必须完全一致(N33);
   - `java-extensions/hadoop-lib/target/hadoop-lib` 存在。
3. 两棵树的 `be/ut_build_Release/CMakeCache.txt` 里都要有 `CMAKE_EXE_LINKER_FLAGS:STRING=-Wl,--strip-debug`。

## 4 构建(每棵树只做一次)
1. 在各自容器里执行:`cd <树根> && BUILD_TYPE=Release ./run-be-ut.sh -j 48 --without-debug-symbol-split --gtest_filter=NoSuchTest.NoSuchCase`。这一步只是为了把构建和准备做完,0 个用例是正常的。
2. 两棵树一前一后串行构建,不要同时编,避免互相抢 CPU、拖慢彼此。
3. 构建完成后,记下 `be/ut_build_Release/test/` 下每个可执行 `*test` 文件的 sha256 和 mtime(至少包括 `starrocks_test`、`starrocks_dw_test`,以及其余的 `*test`),写进 `/tmp/r5b-final/<branch|base>/bin.sha`。
4. 从这一刻起,不再调用 `run-be-ut.sh`,也不再执行 make 或 cmake。

## 5 运行环境:只用环境块
1. 在每棵树的根目录生成 `.r5b-env.sh`,内容依次是:
   - `run-be-ut.sh` 第 66–78 行(`append_negative_case`),原样照抄;
   - `jdk_version() { echo 17; }`;
   - 第 239–356 行,原样照抄。
   生成后执行 `diff <(sed -n '239,356p' run-be-ut.sh) <(sed -n '<对应行>p' .r5b-env.sh)`,输出必须为空,贴出来。
2. 测试一律这样启动:`docker exec <容器> bash -c 'cd <树根> && export STARROCKS_HOME=<树根> && . ./env.sh && . ./.r5b-env.sh && <二进制> --gtest_filter=<过滤串>'`。不开 `set -u`;二进制用 `STARROCKS_TEST_BINARY_DIR` 下的绝对路径。
3. 冒烟：两侧都跑 `starrocks_test --gtest_filter='FileReaderTest*:PosixFileSystemTest*'`,都必须是 98 个 `[ RUN ]`、0 个 FAILED,和 21:20 用 `run-be-ut.sh` 跑的结果一致。对不上就停。

## 6 用例清单与排除(两侧同一规则)
1. 对每个二进制,用环境块执行 `--gtest_list_tests`,把输出整理成"套件 → 用例"清单,存到 `/tmp/r5b-final/<side>/<bin>.suites`。
2. 排除只按项目脚本的两条规则，并贴出依据:
   - `WITH_AWS` 默认是 `OFF`(`run-be-ut.sh:117`),所以排除全名(`套件.用例`)匹配 `*S3*` 的用例(对应 `run-be-ut.sh:332`,项目原有的规则)。一个套件只要有用例被这条规则排除，这个套件就改为逐个用例运行，只跑没被排除的那些。
   - 两棵树都有 `hadoop-lib`,所以**不排除** `HdfsFileSystemTest*`。
   除此之外一律不排除。
3. 套件名或用例名带 `SLOW_` 的,放进单独的 SLOW 清单，第 8 步再跑，不进第 7 步。
4. 两侧的清单都贴总数。分支比基线多出来的套件或用例(本批新增的测试)单独列出来，它们只在分支上跑，必须全部通过。

## 7 主跑(按套件,每个进程一个套件)
1. 每棵树一个驱动脚本，存放在 `/tmp/r5b-final/<side>/run.sh`,两侧同时跑。驱动按清单逐个套件执行:
   `timeout 600 <二进制> --gtest_filter='<套件>.*'`,过滤串里不带 `-`,也不带别的通配。
2. 每个套件记一行，写进 `/tmp/r5b-final/<side>/result.tsv`,字段是:二进制、套件、退出码、`[ RUN ]` 数、`[       OK ]` 数、FAILED 的用例名、最后一条 `[ RUN ]`、耗时。每个套件的完整输出存为 `log/<套件>.log`。
3. 判定:
   - 退出码 0:通过;
   - 退出码 1 且有 FAILED:失败;
   - 退出码 124:超时;
   - 其他退出码，或者有 `Segmentation fault`/`Aborted`:崩溃;
   - 清单里有这个套件，但日志里一个 `[ RUN ]` 都没有：驱动故障，立刻停下报给我。
4. 驱动本身的自检:先用 3 个已知会通过的套件试跑，核对 `result.tsv` 的统计和日志一致，再放全量。

## 8 SLOW 与异常复核
1. SLOW 清单两侧都按套件跑一次,`timeout 900`,判定方法同第 7 步。
2. 第 7 步和第 8 步里，分支或基线有崩溃、超时的套件，两侧都改为逐个用例单独跑(`timeout 300`),找出到底是哪个用例出的问题。
3. 每跑完一个阶段，核对一次 `bin.sha`,值不能变。

## 9 结果与汇报
1. 出三张表，写进 progress:
   - **分支独有**：失败、崩溃或超时，只出现在分支一侧的用例，每条写原因;
   - **两侧一致**：两侧同样失败、崩溃或超时的用例;
   - **本批新增测试**：全部通过的清单。
2. 汇报里写明这些信息:
   - 两侧的用例总数、排除了多少及依据;
   - 二进制 sha 在开始和结束时各是多少;
   - 容器配置;
   - 总耗时。
3. "分支独有"一表里，每一条都要么修复，要么给出理由交需求负责人判断，达不到这一点不算放行。

## 10 不能做的事
- 删除容器、镜像或卷;按 cgroup 或 PID 范围批量停止;改 `run-be-ut.sh`;第 4 步之后再构建;在同一棵树上同时跑两个测试进程;往过滤串里加第 6 步规则以外的排除。
- 中途出现第 1–9 步没覆盖到的情况，就停在那一步报给我，不要自己换方法。
