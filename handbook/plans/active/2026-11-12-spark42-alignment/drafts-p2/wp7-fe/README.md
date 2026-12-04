# WP7 FE、test/sql 与 Trino 回归:照做的命令(需求负责人写，实施者只执行)

BE 部分已在 N51 放行(`../wp7/`)。本目录覆盖 batch5b §9 剩下的三项:fe-core 全量(实际是整个 fe 反应堆的单测)、`test/sql` 原生子集、Trino 那一条。规则和 BE 那次相同：按顺序执行，**不改脚本，不加参数，不换方法**。任何一步打印 `STOP`、`FAIL`,或者结果和这里写的预期不一致，就停在那一步，把输出原样贴进 progress,等需求负责人回复。

## 为什么这样跑(11-17 那次 fe-core 全量的 1952 个错误都是环境造成的)

`/tmp/b5b-wp7-fe-branch5.log` 有 21934 个测试,1952 个错误、28 个失败，原因有三条:
1. JVM 是 Ubuntu 的 **JDK 21**(日志里 `JVM version: 21.0.12`),项目要求 17。1545 个 `Mockito cannot mock this class`、76 个 `class redefinition failed` 都和 JDK 不对有关。
2. 容器里的 uid 1026 **没有用户条目**,Hadoop 取不到当前用户:`Unable to determine current user` 有 108 个,`Invalid UID` 有 136 个。
3. 直接用 `mvn -pl fe-core test` 跑，没有走 `run-fe-ut.sh`(它会清 `fe/mocked`、建 `fe/ut_ports`,并排除 QueryDump);fe-core 用的还是 `/m2` 里装好的 fe-parser(报告脚本从测试类路径里读出来的是 `/m2/repository/com/starrocks/fe-parser/4.1/...`),正是 N19 担心的那种情况。

这次的做法:
- 用和 BE 同一对容器 `r5b-ut-branch`、`r5b-ut-base`,镜像自带 JDK 17,以 app(1026)身份执行，并给 1026 补上用户条目。
- 直接用项目自带的 `run-fe-ut.sh`。只通过它本来就有的 `CUSTOM_MVN` 加三个 maven 属性：离线、失败不中断、每个测试类的 fork 超时 900 秒。
- 每侧都在自己的 fe 反应堆里构建，不 install,fe-core 用的就是本侧的 fe-parser,报告里会打印出类路径作证据。
- 两侧都只跑一次全量。全量里崩溃、超时、无结果的类，以及只有分支失败的类，两侧各单独再跑一次(N34)。
- Trino 那一条不用另跑:`connector/parser/trino/*` 和 `SqlParserInternalTest` 都在全量里，报告单列一张两侧对照表。
- `test/sql` 在 hpdev 集群上跑(就是跑 14 格性能的那套集群，现在跑的是 5b 候选制品);用例来自本机工作树，测试工具用第 3 批在本机装好的 venv。失败的文件先单独重跑，仍然失败的再切到基线(FE 整个 lib 目录加 BE 一起换)复核。

脚本放在 `drafts-p2/wp7-fe/`。需求负责人 11-18 01:30 已经只读核对过一遍：两棵 hpdev 树的 FE 输入和本机分支、`19dcb0cfb24` **逐文件相同**(0 处差异,0 个多余源文件);`20-sql-check.sh` 的结果是 PASS。

## A 在 dev03 上
```bash
cd /home/app/workspaces/starrocks/sr-worktrees/port41/handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/wp7-fe
./10-sync.sh 2>&1 | tee /tmp/r5b-fe-sync.log
ssh hpdev 'mkdir -p /tmp/r5b-final/fe/bin' && scp lib.sh manifest.py 1[1-6]-* 22-swap.sh hpdev:/tmp/r5b-final/fe/bin/
```
预期：两份清单都没有 `MISSING`,`changed:` 两侧都是 0(已经核对过是一致的)。

## B 在 hpdev 上:FE 单测
先确认两个 UT 容器里没有在跑的东西:`ps -eo pid,etime,args | grep -E 'surefire|classworlds|starrocks_test' | grep -v grep` 应该没有输出;如果有，按 PID 逐个停掉，并把 PID 记下来。
```bash
cd /tmp/r5b-final/fe/bin
./11-prep.sh                      # 给 1026 补用户条目，复制 maven settings
./12-check.sh 2>&1 | tee /tmp/r5b-final/fe/12-check.log        # 预期 result: PASS
./13-smoke.sh branch 2>&1 | tee /tmp/r5b-final/fe/13-branch.log  # 预期 SMOKE PASS
./13-smoke.sh base   2>&1 | tee /tmp/r5b-final/fe/13-base.log    # 预期 SMOKE PASS(两侧串行，不能同时跑)
nohup ./14-run.sh branch > /tmp/r5b-final/fe/14-branch.out 2>&1 &
nohup ./14-run.sh base   > /tmp/r5b-final/fe/14-base.out   2>&1 &
```
- 13 会先 `clean` 整个 fe 反应堆再构建，一侧大约要几十分钟;两侧必须串行，因为这一步会在线往共享的 `/m2` 里下载依赖。
- 14 两侧并行，每侧 16 个 fork,预计 2–4 小时。每 20 分钟在 progress 里报一次：两侧各执行 `grep -c 'Tests run:.* -- in ' /tmp/r5b-final/fe/<side>/run.log`。全量最后打印 `BUILD SUCCESS` 或 `BUILD FAILURE` 都正常(有测试失败或 fork 超时就会是 FAILURE,由报告来判);只有 `14-*.out` 打印 `rc=124`(8 小时总超时)或者日志里出现 `STOP`,才停下来报告。

全量跑完以后(两个 `14-*.out` 都打印了 `end ... rc=`):
```bash
./15-report.py                                   # 先保存两侧的 XML 报告，再生成清单和待复核的类
./16-recheck.sh branch & ./16-recheck.sh base & wait
./15-report.py                                   # 生成最终报告
```
把 `/tmp/r5b-final/fe/report.md` 全文贴进 progress。"branch only"和"new tests that are not ok"两张表里的每一条，都要写上原因，或者写明正在修复;复核一列是 `ok / ok` 的，写"单独跑通过，全量里不稳定"。

## C 在 dev03 上:test/sql(可以和 B 的第 14 步同时跑)
```bash
cd /home/app/workspaces/starrocks/sr-worktrees/port41/handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/wp7-fe
./20-sql-check.sh                                # 预期 result: PASS
nohup ./21-sql-run.sh > /tmp/r5b-final-sql/21.out 2>&1 &
```
- 21 会把 `default_replication_num` 改成 1(集群只有一个 BE,第 3 批也是这样做的),结束时改回 3,并打印改回后的值。
- 21 跑完以后，看 `/tmp/r5b-final-sql/branch/alone.tsv`:如果每一行的第 4 列都是 `OK`,直接跑 `./23-sql-report.py`。否则在 progress 写"待部署确认:hpdev 集群切到基线复核 test/sql",等 notes 里回复"同意部署"后再跑:
```bash
scp 22-swap.sh hpdev:/tmp/r5b-final/fe/bin/   # 已在 A 拷过，可以跳过
./22-sql-base.sh 2>&1 | tee /tmp/r5b-final-sql/22.out     # 切到基线，单独跑失败的文件，再切回分支
./23-sql-report.py
```
  22 的最后必须打印 `branch artifacts restored: identical to before the switch`;没有打印就停下来报告。把 `/tmp/r5b-final-sql/report.md` 全文贴进 progress。

## 门禁
- FE:最终报告的 "branch only" 加上 "new tests that are not ok",两张表单独复核后还是 `not ok / ok`(或 `not ok / absent`)的条目数为 0,或者每一条都有理由。
- Trino 一表：两侧的"不通过数"相同。分支独有的 `SqlParserInternalTest` 必须全部通过。
- test/sql:报告最后一行 `branch only: 0`,或者每一条都有理由。

## 不能做的事
- 删除容器、镜像或卷;批量停止进程;改 `run-fe-ut.sh`、`env.sh` 或这些脚本;同一棵树上同时跑两个 maven;第 13 步之后再构建;在脚本以外另加排除。
- 22 只用 `docker restart` 重启集群，不删除也不新建容器。脚本出错时把报错贴出来，不要自己修改脚本，由需求负责人改好再交给你。
