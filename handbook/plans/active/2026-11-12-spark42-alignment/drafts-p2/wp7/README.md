# WP7 BE 全量回归：照做的命令(需求负责人写，实施者只执行)

方法和原则见 `../wp7-be-runbook.md`。下面的命令按顺序执行，**不改脚本，不加参数，不换方法**。任何一步打印 `STOP`、`FAIL`,或者结果和这里写的预期不一致，就停在那一步，把输出原样贴进 progress,等需求负责人回复。

脚本都在 `drafts-p2/wp7/`,每个都很小(2KB 到 6KB)。

## A 在 dev03 上(本机)
```bash
cd /home/app/workspaces/starrocks/sr-worktrees/port41/handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/wp7
./00-local-sha.sh > /tmp/local-sha.txt && wc -l /tmp/local-sha.txt
ssh hpdev 'mkdir -p /tmp/r5b-final/bin'
scp *.sh *.py hpdev:/tmp/r5b-final/bin/ && scp /tmp/local-sha.txt hpdev:/tmp/r5b-final/local-sha.txt
```
如果分支树和本机不一致(B1 会报出来),先把本机工作树按 `--no-times` 同步到 hpdev 的 port41,再从 B1 重新开始。

## B 在 hpdev 上
先停掉之前的东西(runbook 第 1 步)。下面这条只用来列出进程，然后按 PID 逐个停本批的，每个 PID 都记下来。`r5b-ut-jdk`、`nifty_cannon`、`r5b-upstream-ut` 只 `docker stop`。
```bash
ps -eo pid,etime,args | grep -E 'starrocks_test|starrocks_dw_test|r5b-' | grep -v grep
```

0. 启动两个测试容器。按 N46 它们已经停了，`r5b-ut-jdk` 保持停止状态，其他容器不动。
```bash
docker start r5b-ut-branch r5b-ut-base && docker ps --format '{{.Names}}|{{.Status}}'
```
0b. 清理 root 属主的残留文件(2026-11-17 人定："先用docker清场，再默认使用app用户实施操作")。用一次性的 root 容器把以前 root 容器留下的文件改回 app 属主，只改属主，不删文件;`port41/output` 是集群在用的，跳过。从这一步起，所有脚本都以 app(1026)身份在容器里执行。预期每个目录最后都是 `-> 0`。
```bash
cd /tmp/r5b-final/bin && ./00b-chown.sh 2>&1 | tee /tmp/r5b-final/00b-chown.log
# 00b 会删掉两份 .r5b-env.sh:之后必须重新执行第 3 步 03-env.sh,才能执行 04 和 06
```
1. 检查，全部是只读操作。预期输出 `result: PASS`。
```bash
cd /tmp/r5b-final/bin && ./01-check.sh 2>&1 | tee /tmp/r5b-final/01-check.log
```
2. 构建，两侧串行。预期 `rc=0`,并打印冻结后的二进制清单。
```bash
./02-build.sh branch 2>&1 | tee /tmp/r5b-final/02-branch.log
./02-build.sh base   2>&1 | tee /tmp/r5b-final/02-base.log
```
3. 生成环境块。预期两侧都打印 `verbatim: ok` 和 `no build/run lines: ok`。
```bash
./03-env.sh branch && ./03-env.sh base
```
4. 冒烟。预期两侧都是 `SMOKE PASS`(run=98, failed=0)。
```bash
./04-smoke.sh branch && ./04-smoke.sh base
```
5. 用例清单和执行计划。预期打印两侧各类用例的数量;分支比基线多出来的就是本批新增的测试。
```bash
./05-list.py branch && ./05-list.py base
```
6. 驱动自检。两侧各跑计划里的前 3 个套件，然后核对 `results.tsv` 里的计数和对应日志一致，把这 3 行贴出来。
```bash
./06-run.sh branch plan.tsv --selftest && ./06-run.sh base plan.tsv --selftest
```
7. 主跑。两侧并行，每侧一个进程，用 `nohup`。脚本可以中断后重启，已经跑完的行会跳过。
```bash
nohup ./06-run.sh branch plan.tsv > /tmp/r5b-final/run-branch.log 2>&1 &
nohup ./06-run.sh base   plan.tsv > /tmp/r5b-final/run-base.log   2>&1 &
```
   每 20 分钟在 progress 里报一次进度，执行 `tail -1 /tmp/r5b-final/run-*.log` 并报两侧 `results.tsv` 的行数。日志出现 `STOP` 就立即停下来报告。
8. SLOW 用例，然后复核崩溃和超时。主跑结束后，两侧一起跑:
```bash
./06-run.sh branch plan-slow.tsv & ./06-run.sh base plan-slow.tsv & wait
./07-report.py recheck
./06-run.sh branch plan-recheck.tsv & ./06-run.sh base plan-recheck.tsv & wait
```
9. 出报告：把 `/tmp/r5b-final/report.md` 全文贴进 progress。"分支独有"一表的每一条，都写上原因，或者写明正在修复。
```bash
./07-report.py final
```

## 不能做的事(和 runbook 第 10 步相同)
- 删除容器、镜像或卷;批量停止进程;改 `run-be-ut.sh` 或这些脚本;第 2 步之后再构建;同一棵树上同时跑两个测试进程;加任何脚本以外的排除。
- 脚本出错时：把报错贴出来，不要自己修改脚本。由需求负责人改好，再交给你。
