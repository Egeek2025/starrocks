# 第 30 批审计：发布前全量门禁的脚本与施工审计

审计代理写，2026-12-18。照做的命令在 `batch30-release-gate.md`;脚本在 `gate-b30/`;`tpcds/07-report.py` 已修并有测试;`cycle/cycle.sh` 与 `tpcds/config.sh` 有小改。本批按要求**没有编译、没有在 hpdev 跑测试、没有提交**;对 hpdev 只做了只读探查(核对树时在 hpdev 的 `/tmp/b30probe-<pid>` 放过一份脚本与清单，用完即删)。notes-b30 的 N1 由需求负责人写，本文不写 N 号。

## 1 交付物

| 文件 | 内容 |
|---|---|
| `batch30-release-gate.md` | 门禁 0、A(BE/FE/test/sql)、B、C、D 与收尾的命令、预期、STOP 条件、时间、结果位置 |
| `gate-b30/conf.sh` | 全部参数(版本、目录、容器、阈值、目录清单);dev03 与 hpdev 两边都 source |
| `gate-b30/lib-hp.sh`、`b30conf.py` | hpdev 侧共用函数(来源 wp7/lib.sh、wp7-fe/lib.sh);python 读 conf.sh |
| `gate-b30/tree-manifest.py` | git blob 清单的生成(提交 / 工作树)与逐文件核对(哈希、可执行位、软链接、多余源文件);hpdev 没有 git |
| `gate-b30/a0-ship.sh`、`a1-base-sync.sh`、`a2-base-container.sh` | dev03:送脚本与清单;在 hpdev `/home/app/b30-upstream` 建并核对 `19dcb0cfb24` 基线树;建基线 UT 容器(要"同意建容器") |
| `gate-b30/a3-prep.sh`、`a4-check.sh` | hpdev:root 文件改回 app、补 1026 用户条目、基线 CMakeCache 预置与 gensrc;只读总检查 |
| `gate-b30/be-build.sh`、`be-env.sh`、`be-smoke.sh`、`be-list.py`、`be-run.sh`、`be-report.py` | BE 全量(来源 wp7/02–07,只换参数;冒烟门槛见第 3 节) |
| `gate-b30/fe-smoke.sh`、`fe-run.sh`、`fe-report.py`、`fe-recheck.sh` | FE 全量(来源 wp7-fe/13–16;改为离线 `-o`) |
| `gate-b30/lib-dev.sh`、`s1-check.sh`、`s2-run.sh`、`s3-base.sh`、`s4-report.py` | test/sql(来源 wp7-fe/lib-sql.sh、20–23;制品按 MANIFEST 核对、加 `@sequential` 轮、基线改用 stage/v0) |
| `gate-b30/b-check.py` | 门禁 B 判定(harness 四组 RESULT、回放 TOTAL 下限与逐文件下降) |
| `gate-b30/c-run.sh` | 门禁 C 批量入口(28 个目录) |
| `gate-b30/d-check.sh`、`z-final.sh` | 门禁 D 开跑前检查;收尾与四个门禁结论汇总 |
| `tpcds/07-report.py` | 修:没有对照版本的模式不再判"通过";报告末行总判定 `GATE: PASS/FAIL/INCOMPLETE` |
| `tpcds/test_07_report.py`、`tpcds/testdata/run7-times.tsv` | 回归测试;样本是 hpdev run7 的真实计时(sha256 `b25f62d2c509...`,与 hpdev 原文件一致) |
| `tpcds/config.sh` | 本批版本组合:v0 / merge1 / v3,BASELINE v3,`RUN_NAME=run9`,12 个计时区块 |
| `cycle/cycle.sh` | `SYNC_RESTORED` 加 `AST2SQLVisitor.java`(第 2 节 F1) |

## 2 探查发现(都影响门禁)

**F1 已部署的 b29fix4 不是 HEAD 的代码(阻断，需重建部署)。** 用分支清单逐文件核对 hpdev 树(12266 个文件)得到 `1 differ`:`fe/fe-core/src/main/java/com/starrocks/sql/formatter/AST2SQLVisitor.java`。hpdev 上是第 23 批 U7 的 `quote()` 版(mtime 2026-12-16 13:47),本机是原样——notes-b23 第 40 行"U7 整体撤回:`AST2SQLVisitor.java` 已恢复到 HEAD"。`cycle.sh sync` 只传 `SYNC_BASE` 之后 git diff 列出的文件，改回原样的文件不再被列出，所以 hpdev 一直留着改过的版本，`sync --check` 也查不出(本机按 sync 清单的只读核对是 169 个文件全部一致)。制品证据:各 stage 的 `fe-core-4.1.jar` 里 `AST2SQLVisitor.class` 的常量池,merge1 只有 `backquote`、没有 "\`\`" 常量;b22fix、b23fix、b24fix、b29fix4 都有 `quote` 方法和 "\`\`" 常量。即 b22fix 起的每个构建都带着这处已撤回的改动(原生视图打印会把列名里的反引号双写)。处理:`cycle.sh` 的 `SYNC_RESTORED` 加上该文件(`bash -n` 通过;该文件自 SYNC_BASE 未改，确认不在 diff 列表里);门禁第 0 步 `sync` → 全树核对 → `build b30rc1` → "同意部署 b30rc1" → `deploy`。以后的核对一律用全树清单(`tree-manifest.py verify`,`s1-check.sh` 与 `a4-check.sh` 都做),不只用 `sync --check`。

**F2 hpdev 的 /tmp 被清空，5b 的基线树与制品都不在了。** `/tmp` 是 tmpfs(189G,已用 170G,剩 20G;`free` 里 shared 173G)。`/tmp/r5b-upstream-hp` 只剩空目录(`find -type f` 为 0,`run-be-ut.sh`、`env.sh` 都没有,`be/ut_build_Release` 为空),`/tmp/r5b-upstream-be` 不存在,`/tmp/r5b-final` 文件数 0,`/tmp/red` 不存在。hpdev 主机没有 git。受影响的:`tpcds/config.sh` 的 `ART[v0]`(stage/v0 已有，复用不受影响)、`wp7-fe/22-swap.sh`(基线制品路径失效;门禁改用 tpcds 的 `02-swap.sh v0`)。stage/v0 核对:`.commit` = `19dcb0cfb24`,`sha256sum -c MANIFEST` 全部通过(fe-core `908ccdbac392a5a5`、BE `4e0f59b9e6944d7d`)。基线树改建在 `/home/app/b30-upstream`(/home 剩 1.3T;`/usr/local/devstack` 只剩 67G,BE 盘 90.48%),方法见第 3 节 a1。容器 `r5b-ut-base` 挂的是 `/tmp/r5b-upstream-hp:/up`,所以要新建 `r30-ut-base`(Q2)。

**F3 07-report.py 的缺陷。** run7 `report.md` 第 501–503 行:`legacy: 版本间 DIFF = 0;总耗时比 ;门禁 通过`、`ansi: ... 总耗时比 (不含报错的 q84);门禁 通过`。原因：Spark 方言模式只有一个带方言的版本(v2)时 `others` 为空，比值字典为空,`all(x <= GATE for x in {})` 为真，于是空比值也判通过;性能节还印着"门禁:v2/其他版本 均 <= 1.02"。修法：没有对照版本的模式写"总耗时比 不适用(没有对照版本)",判"未判定";报告末行加总判定 `GATE: PASS | FAIL | INCOMPLETE`;性能节写"没有对照版本"。有对照版本时逻辑不变。

**F4 5b 的 test/sql 漏了 `@sequential` 用例。** run.py 只在 `-a sequential` 时选这些用例。5b 只给 `test_extract_range_predicate_from_scalar_apply` 补跑了一次;17 个原生目录里还有 test_agg 3、test_agg_function 2、test_function 3、test_join 10 个文件带 `@sequential` 用例，从没跑过。`s2-run.sh` 与 `s3-base.sh` 对有这类用例的目录、文件各加一轮 `-c 1 -a sequential`。门禁 C 的 28 个目录没有这类用例(`c-run.sh` 遇到会 STOP)。

**F5 20-sql-check.sh 已过期。** `BRANCH_FE_CORE=e6a15d30d0a83d20`(fix7);`/tmp/sr-sqltest.conf` 已不在(5b 生成的 `/tmp/r5b-final-sql/sr-sqltest-hpdev.conf` 还在，cycle.sh sql 一直在用)。新检查不写死 sha:集群 `output/fe/lib` 全部文件与 `starrocks_be` 逐个对 `stage/<名>/MANIFEST`(tpcds lib.sh 的 `cluster_manifest`),再核对构建日志晚于 hpdev 树上最新的源文件，以及 hpdev 树逐文件等于本机。

**F6 分支树有 2587 个 root 属主的文件。** 集中在 `be/ut_build_Release`(src 1442、test 843)、`java-extensions/*/target`、`be/output/tmp`;来自 `cycle.sh be-ut`(`docker exec` 没带 `-u`,以 root 跑)。`a3-prep.sh` 用一次性 root 容器只改属主。建议另立小项让 `cycle.sh be-ut` 也以 app 身份跑(本批不改)。

**F7 tpcds/config.sh 已不自洽。** `ART[v2]` 写的是 merge1 的 sha(`a925a70f…`),stage/v2 实际是 run7 的 376c553a535(`e70d380a…`),`.commit` 也不同;按原样跑 `stage` 会 STOP。本批 VERSIONS 不再含 v2;merge1 直接用 stage/merge1(`.commit` 9c0ebc018b0,MANIFEST 核对通过)。

**F8 "5b 驱动脚本丢失"的核对。** `/tmp/red/r5b-continue.sh`、`r5b-round-runbeut.sh` 确已不在，但它们是 5b 中途放弃的路线(N44–N46);5b 最终放行用的是 `drafts-p2/wp7/`(00b–07,含 N51 修过的 07-report.py)与 `wp7-fe/`(10–23),都还在本机仓库里。门禁 A 的脚本由它们改参数而来，判定逻辑不变。

**其他事实**:run8 只有 `swaps.log`(12-13 到 12-18 的 32 次 cycle.sh deploy 记录)和空的 `stages/`,没有计时结果，所以 D 用新的 run9;tpcds_sf100 数据完整(`03a-check-data.sh`:24 张表 StarRocks 与 Parquet 行数一致);集群当前 = stage/b29fix4(逐文件);两个 UT 容器空闲(`sleep infinity`),1026 用户条目还在,`.r5b-settings.xml` 还在;`run-be-ut.sh`、`run-fe-ut.sh`、`env.sh`、`bin/common.sh` 在 `19dcb0cfb24` 与 HEAD 之间相同;`run-be-ut.sh` 的环境块仍是 66–78、239–349 行(与 5b 相同);原生 TPC-DS 查询与 create.sql 在 19dcb0cfb24、9c0ebc018b0、HEAD 三处相同。

## 3 脚本说明(与 5b 的差别)

- **a1-base-sync.sh**:整个 `git archive 19dcb0cfb24` 约 70MB,超过 50MB 不能传。做法:hpdev 本机先按基线清单从分支树 rsync 同名文件，逐文件核对，只把不同或缺的文件 `git archive` 打包传过去(本机模拟：需要 867 个文件,5.0MB),解开后再完整核对(含多余源文件)才写 `.b30-verified`。TOPS = be fe gensrc java-extensions build-support bin conf thirdparty env.sh run-be-ut.sh run-fe-ut.sh build.sh(11911 个文件),docs 不要。
- **tree-manifest.py**:多余文件只算源文件(某层 `src/` 下、`be/test/` 下、gensrc 的 script/thrift/proto、pom.xml),测试运行留下的日志与 `pseudo_cluster_*` 不算(与 wp7-fe/12-check.sh 只看 `*/src/*` 的口径一致)。
- **a2-base-container.sh**:与 r5b-ut-base 相同镜像、bridge、三个挂载与 `MAVEN_OPTS`(`docker inspect r5b-ut-base` 取得),只是树换成 `/home/app/b30-upstream:/up`;已存在时只核对配置;只在 notes-b30 有"同意建容器 r30-ut-base"后建。
- **BE**:与 wp7 相同(环境块、每个进程一个套件、SLOW 单跑、崩溃复核、OK 行内匹配与 skipped)。改动：环境块文件名 `.b30-env.sh`;结果在 `/home/app/b30-gate`(不在 /tmp);`be-build.sh` 构建后核对 `starrocks_test` 与 `hadoop-lib` 存在;冒烟门槛从"恰好 98 个"改为"rc 0、至少 90 个、0 失败"(分支并入过上游，用例数可能变)。
- **FE**:与 wp7-fe 相同(`run-fe-ut.sh` + CUSTOM_MVN、每侧自己的反应堆、不 install、fork 超时 900)。改动：离线 `-o`,不往共享 `/m2` 下载或写入(5b 已把依赖都取到 /m2);离线缺依赖会 STOP 并提示(Q4);`fe-run.sh` 发现已有 run.log 就 STOP,防止重复覆盖。
- **test/sql**:与 wp7-fe 相同(目录 `-c 2`、失败文件单跑 `-c 1`、仍失败的切基线单跑)。改动见 F4、F5;切基线用 `tpcds/bin/02-swap.sh v0`,切回 `02-swap.sh b30rc1`,在 trap 里，切回后逐文件核对 MANIFEST;切之前检查没有 harness/回放/TPC-DS。
- **门禁 C**:`c-run.sh` 每个目录一个 `run.py -c 1`(与 cycle.sh sql 同样的跑法与 tester 配置),每个目录前核对集群制品，可中断续跑。
- **门禁 D**:脚本不变，只改 `config.sh`;`d-check.sh` 核对 stage(.commit、逐文件 sha、merge1 的 sha 与 ART 一致)、hpdev 上的 config.sh 与 07-report.py 已是本机版本、数据完整、磁盘、CPU 空闲、没有任何测试在跑。

## 4 本机验证证据

| 项 | 命令 | 结果 |
|---|---|---|
| 语法 | 全部 `gate-b30/*.sh` 用 `bash -n`;`*.py`、`07-report.py`、`test_07_report.py` 用 `py_compile`;`cycle.sh`、`config.sh` 用 `bash -n` | 全部通过 |
| 07-report 先红 | 原 `07-report.py` 跑 `test_07_report.py` | `Ran 6 tests`,`FAILED (failures=5)`:空比值判通过、性能节印门禁、末行无总判定(含三版本时的 GATE 行) |
| 07-report 后绿 | 修后同一测试(`-W error::ResourceWarning`) | `Ran 6 tests`,`OK`;换回原文件再跑仍是 `failures=5`(撤改即失败) |
| run7 真实计时的新报告 | 同一样本 | `native: ... v2/v0 = 1.0052;门禁 通过`;`legacy/ansi: 总耗时比 不适用(没有对照版本，本模式只有 v2);门禁 未判定`;末行 `GATE: INCOMPLETE (没有对照版本:legacy, ansi)` |
| 三版本比值 | 测试里由 run7 的 v2 行复制出 rel(时间乘 0.97 / 1.0) | `v2/rel = 1.0309` → 未通过、`GATE: FAIL`;乘 1.0 → 三个模式通过、`GATE: PASS` |
| 06-ab 新 ORDER | 把 tpcds 脚本拷到 scratch、W 指向 scratch、`DRY=1 ./06-ab.sh native` | 12 个区块按 v0 merge1 v3 v3 merge1 v0 ... 排,merge1/v3 区块含 native legacy ansi,v0 只 native,换版本时先 warm |
| tree-manifest | 本机工作树对自己的清单;构造缺文件、改内容、去可执行位、加源文件、构建目录里加文件 | 0/0/0/0,rc 0;MISSING/DIFF/MODE/EXTRA 各 1,构建目录的文件不报,rc 1,need 列出 3 个 |
| hpdev 分支树全量核对(只读) | 清单放到 hpdev 临时目录跑 verify | `1 differ`:AST2SQLVisitor.java(F1);0 missing、0 extra |
| a1 基线树流程(本机模拟) | 本机工作树当"分支树",rsync 同名文件 → 核对 → git archive 补 867 个文件(5,000,323 字节)→ 解开 → 完整核对 | rsync rc 23(分支没有的 2 个文件,正常);最终 `11911 files: 0 differ, 0 missing, 0 wrong mode, 0 extra`;软链接被换成文件、去掉的可执行位恢复;`--unlink-first` 会因删目录报错，已去掉(hpdev 是 GNU tar 1.32、rsync 3.1.3) |
| b-check.py | 用第 29 批 b29fix4 的 harness 结果与 b29fix 回放 | `GATE B PASS`(四组 PASS、1087/1255);把 TOTAL 改成 1086 → `FAIL 35`、列出下降文件;去掉 4.2 的日志 → 两条 FAIL |
| be-report / fe-report | 小样本(行内 `"1"[ OK ]`、分支独有失败、新增用例、新增无结果的类) | BE:branch only 1、new 1;FE:branch only 1、new not ok 1,recheck 清单 2 个类 |
| s1-check(scratch 里 BRANCH_STAGE=b29fix4,未送脚本) | 只读跑 | 集群 = stage/b29fix4 逐文件、构建晚于最新源文件(09:55:42 < 10:00:24)、BE 存活、副本数 3、目录 17+24+4、venv、8030、tester 配置均 ok;FAIL 只有 3 条，都是"还没跑 a0-ship.sh"造成的 |
| d-check(同上) | 只读跑 | stage/v0、merge1 的 .commit 与逐文件 sha、数据完整、67G、CPU 空闲 98% 均 ok;FAIL 3 条:stage/b30rc1 还没构建、hpdev 的 config.sh 与 07-report.py 还没 ship(都是预期) |
| 查询一致 | `git diff --quiet 19dcb0cfb24 HEAD`、`9c0ebc018b0 HEAD` 于 tpcds 查询与 create.sql | 都相同(00-ship 的检查会通过) |

没有在 hpdev 上执行任何测试、构建、chown、建容器、切集群;`03a-check-data.sh` 与 `cycle.sh status` 只读;没有写集群。

## 5 待需求负责人决定

- **Q1(阻断)**:按 F1 重建 `b30rc1` 并部署后再开门禁(推荐)。不重建的话，门禁测的 FE 带着已撤回的 U7,门禁 A 的分支树核对也会 FAIL。
- **Q2**:基线 UT 容器。推荐新建 `r30-ut-base`(树在 /home,r5b-ut-base 原样不动)。另一种：把空的 `/tmp/r5b-upstream-hp` 换成指向 /home 的软链接再 `docker restart r5b-ut-base`,要删 5b 留下的空目录且依赖 tmpfs 清理不碰软链接，不推荐。
- **Q3**:门禁 D 的版本。推荐 v0 / merge1(上一发布版 od-4.1-spark-internal-20261204)/ v3 三个版本：原生看 v3/v0 与 v3/merge1,Spark 方言模式看 v3/merge1,门槛都是 1.02;代价是多 4 个区块(约多 40 分钟)。只要 v0 与 v3 时 Spark 方言模式没有对照，修好的报告会判"未判定"(GATE: INCOMPLETE)。三版本时 Spark 模式 merge1 与 v3 的结果若有 DIFF(第 13–29 批有意改过的语义，例如 FLOAT 放宽、字符串除法、日期模式),报告会判未通过，需要逐条认定是否有意;是否把"认定后的 DIFF"算通过，请定口径。
- **Q4**:FE 全量离线跑(`-o`,不碰共享 /m2)。若冒烟报离线缺依赖，是否允许那一侧联网补一次(5b N54 那样)?推荐允许，只补冒烟那一次。
- **Q5**:spark-ref 对 run9 会重跑真 Spark(约 50 分钟)。也可以把 run7 的 `res/spark35`、`res/spark42` 拷进 run9 复用(同一份数据、同一 Spark);推荐重跑，结果自带本批时间戳。

## 6 风险与未验证项

- 基线 BE 是全新构建(新容器没有 ccache 缓存),预计 2–3 小时;-j 48 与 5b 相同。
- 基线构建期间并行跑分支 FE,CPU 争用可能让个别类撞上 900 秒 fork 超时;这类会进复核清单单独跑(脚本已有)。
- FE 离线构建能否一次通过、`a3-prep.sh` 的 gensrc make、`a2` 建容器，这些只能在 hpdev 上实际执行时验证;本机只验证了语法与逻辑。
- `/tmp` tmpfs 占着约 173G 内存,`a4-check.sh` 要求可用内存 ≥ 150G(当前 170G),若 tmpfs 再涨会 FAIL。
- 门禁 D 的 12 个区块、run9 全新的 spark-ref,总时长按 run7 外推约 3 小时;被别的负载打断时 `run-all.sh` 返回 3,原命令重跑可续。
