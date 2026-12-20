# 第 31 批:发布前全量门禁(照做的命令)

需求负责人写，实施者只执行。脚本在 `drafts-p2/gate-b31/`(参数全在 `gate-b31/conf.sh`),TPC-DS 用 `drafts-p2/tpcds/`(参数在 `tpcds/config.sh`),其余步骤用 `cycle/cycle.sh`。规则沿用 batch30:按顺序执行，**不改脚本，不加参数，不换方法，不自拼命令**;任何一步打印 `STOP`、`FAIL`、`result: FAIL`,或者结果和这里写的预期不一致，就停在那一步，把输出原样贴进 progress-b31,等需求负责人回复。

下文 `P` = `/home/app/workspaces/starrocks/sr-worktrees/port41/handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2`,`G` = `$P/gate-b31`。

## 基线口径(batch31 相对 batch30 的唯一变化)

- **主基线 = b30rc1**(第 30 批发布候选,commit `2e1405bac53`,stage `b30rc1`):A 的 BE/FE/test/sql 都以它为基线，构造 `branch only`。源码树为 `GATE` 新建的 `/home/app/b31-base`(由 `a1-base-sync.sh` 按 commit `2e1405bac53` 生成)，UT 容器为新建 `r31-ut-base`(挂 `/home/app/b31-base:/up`)。
- **上游对照 = b30-upstream**(上游原版 commit `19dcb0cfb24`,树 `/home/app/b30-upstream`,第 30 批 A 建好并跑过):本门禁 `a0-ship.sh` 生成 `upstream.manifest`,`a4-check.sh` 只读核对树未变；不重跑上游单测。第 30 批已证明 b30rc1 相对上游 `branch only = 0`(b30rc1 的失败集合是上游失败集合的子集)；本批只要 b31rc1 相对 b30rc1 `branch only = 0`，传递得到相对上游 `branch only = 0`(新增用例须全部通过)。
- B 的回放计数基线 = 第 31 批 R0 在 b30rc1 上的四模式全量(`$P/b31-assess/full-<模式>.summary.tsv`)。D 的版本组合沿用 v0 / merge1 / v3，其中 v3 = 本批候选 `b31rc1`。

## 门禁一览

| 门禁 | 内容 | 判定 | 结果在哪 |
|---|---|---|---|
| 0 | 制品与源码一致:hpdev 树逐文件等于本机工作树，重建 `b31rc1` 并部署 | `s1-check.sh` 打印 `result: PASS` | progress |
| A-BE | 分支与基线 `b30rc1`(2e1405) 的 BE 全量单测(非 SLOW 全量 + SLOW 单跑 + 崩溃复核) | `be-report.md` 的 "branch only" 为 0 或逐条有理由;新增用例 not ok 为 0 | hpdev `/home/app/b31-gate/be-report.md` |
| A-FE | 两侧 `run-fe-ut.sh` 全量 + 单类复核 | `fe/report.md` 的 "branch only" 与 "new tests that are not ok" 复核后仍 `not ok / ok` 或 `not ok / absent` 的为 0 或逐条有理由;Trino 表两侧不通过数相同 | hpdev `/home/app/b31-gate/fe/report.md` |
| A-sql | `test/sql` 17 个原生目录(含 `@sequential` 用例)在分支集群跑，仍失败的文件切基线 `b30rc1` 复核 | 报告末行 `branch only: 0`,`not rechecked on the baseline: 0` | dev03 `/home/app/workspaces/starrocks/b31-gate/sql/report.md` |
| B | harness 四组 + `replay-check-all` 四模式 + 回放计数对比(b30rc1 基线) | `b-check.py $P/b31/replay-check` 打印 `GATE B PASS` | 本机 `tools/spark-compat/diff/results/hp-35|hp-42/b31/`、`$P/b31/replay-check/*.check.log` |
| C | 35 个 `test_spark_*`(含 11 个 `test_spark_b31_*`) + 4 个 NaN/常量目录 | `c-run.sh` 打印 `GATE C PASS`(39/39 OK) | dev03 `/home/app/workspaces/starrocks/b31-gate/c/dirs.tsv` |
| D | TPC-DS SF100:v0 / merge1 / b31rc1(v3),原生 + LEGACY + ANSI | `run10/report.md` 末行 `GATE: PASS`;`variants.md` DIFF = 0 | hpdev `/usr/local/devstack/tpcds-ab/run10/` |
| 收尾 | 集群回到 `b31rc1`、环境还原、汇总 | `z-final.sh $P/b31/replay-check` 打印 `result: PASS` | progress |

## 需要需求负责人先回复的(写进 notes-b31,脚本只认 notes-b31 里的原话)

1. **"同意部署 b31rc1"**:第 0 步重建后部署到共享集群。
2. **"同意建容器 r31-ut-base"**:基线 UT 容器(挂 `/home/app/b31-base:/up`;不动 r30-ut-base、b30-upstream)。
3. **"同意部署 b30rc1"**:只用于 A-sql 第 3 步把共享集群切到基线 b30rc1 复核失败文件，复核完立即切回 b31rc1。
4. D 的版本组合默认 v0 / merge1 / v3(v3=b31rc1，RUN_NAME=run10)。若只要 v0 与 v3，请需求负责人回复并改 `tpcds/config.sh`(不改其他 tpcds 脚本)。

## 时间预估(按第 30 批实测)

| 段 | 预计 |
|---|---|
| 第 0 步(同步、全树/上游核对、重建、部署、检查) | 30–40 分钟 + 等"同意部署 b31rc1" |
| A 准备(基线树 b30rc1、容器、prep、检查) | 30 分钟 + 等"同意建容器 r31-ut-base" |
| BE 构建:分支增量 / 基线 b30rc1 全新 | 20–40 分钟 / 2–3 小时(新树没有增量缓存) |
| BE 主跑(两侧并行)+ SLOW + 复核 + 报告 | 60 分钟 |
| FE 冒烟两侧 + 全量两侧(串行)+ 复核 | 1.5–2 小时 |
| A-sql 分支 / 基线复核 | 45 分钟 / 15–20 分钟 |
| B(harness 四组约 15 分钟；replay-check-all 四模式约 15 分钟；计数核对) | 30 分钟内，与 A 的单测并行 |
| C(39 个目录约 10–15 分钟) | 与 A 的单测、B 并行 |
| D(spark-ref 约 50 分钟、12 个计时区块约 80 分钟、变体约 25 分钟) | 3 小时，独占 hpdev |
| 合计(墙钟) | 约 9–11 小时 |

## 执行顺序

```
第 0 步 ──► A 准备 ──► BE 构建(分支 → 基线) ──► BE 主跑/SLOW/复核/报告 ──► FE(基线侧)
               │            │ 基线构建期间:分支 FE 冒烟+全量;B;C;A-sql 第 2 步
               └────────────┴──► 全部单测、B、C、A-sql 第 2 步结束 ──► A-sql 第 3、4 步 ──► D ──► 收尾
```

- 同一棵树同一时刻只跑一路(BE 或 FE),脚本里有 `assert_idle`;两侧的 BE 构建必须串行。
- **并行**:B 的两个 harness(3.5/4.2)可并行、replay-check-all 内部先 s35/s42a 再 s35a/s42;两只 Spark 对照容器各跑一路。**C 与 A-sql 第 2/3 步、D 都会改共享集群 FE 的 `default_replication_num`,必须串行(不能同时跑；第 31 批实测并行会让单跑阶段副本数变回 3，产生假失败)**;它们都可以与 B(对照容器)、A 的单测并行。另外 **A-sql 第 3 步(切换基线 b30rc1)和 D 会切共享集群**，开始前 B、C、A-sql 第 2 步必须都已结束。
- D 要独占 hpdev:所有单测、harness、回放、test/sql 都结束后才开始(`d-check.sh` 检查)。

---

## 第 0 步 发布候选与源码一致(dev03)

```bash
cd $P/cycle
./cycle.sh sync                       # 预期:files N,SYNC OK(第 31 批改动均在本机工作树/已提交)
cd $G
./a0-ship.sh                          # 预期:三份清单(branch/base=2e1405/upstream=19dcb)、shipped ... scripts
ssh hpdev "python3 /home/app/b31-gate/bin/tree-manifest.py verify /usr/local/devstack/workspaces/starrocks/port41 /home/app/b31-gate/branch.manifest"
                                      # 预期:0 differ, 0 missing, 0 wrong mode, 0 extra
cd $P/cycle && ./cycle.sh build b31rc1     # 预期:打印 fe-core / fe-grammar-spark / starrocks_be 三行 sha
```
在 progress 写"待部署确认 b31rc1",等 notes-b31 里"同意部署 b31rc1":
```bash
./cycle.sh deploy b31rc1              # 02-swap.sh + compat-deploy;预期 on b31rc1 ... BE_ALIVE true,两个对照容器重装成功
cd $G && ./s1-check.sh                # 预期最后一行 result: PASS
```
STOP:`sync` 不是 `SYNC OK`;树核对有任何 differ/missing/extra;`build` 失败;`s1-check.sh` 任何 FAIL。

## A 准备

dev03:
```bash
cd $G
./a1-base-sync.sh                     # 预期:files to take from git 约百级内(第31批改动)、archive <50MB,最后 BASE TREE OK: /home/app/b31-base = 2e1405bac53
```
等 notes-b31 里"同意建容器 r31-ut-base":
```bash
./a2-base-container.sh                # 预期:created r31-ut-base: bridge starrocks/dev-env-ubuntu:4.1.7 /home/app/b31-base:/up ...;docker top 只有 sleep infinity
```
hpdev(以 app 身份,`cd /home/app/b31-gate/bin`):
```bash
./a3-prep.sh                          # 预期:每个目录 root-owned N -> 0;两容器 r31app 条目;基线 strip-debug 预置与 gensrc;prep done
./be-env.sh branch && ./be-env.sh base     # 预期两侧 verbatim: ok、no build/run lines: ok
./a4-check.sh 2>&1 | tee /home/app/b31-gate/a4-check.log      # 预期最后一行 result: PASS(含 upstream 树仍=19dcb)
```
STOP:`a1` 打包超过 50MB(脚本会 STOP 并给出交人传的文件);任何 `-> 0` 以外的属主结果;`a4-check` 任何 FAIL。

## A-BE(hpdev,`cd /home/app/b31-gate/bin`)

```bash
./be-build.sh branch 2>&1 | tee /home/app/b31-gate/be-build-branch.log    # 预期 rc=0、Built target starrocks_test、冻结清单
nohup ./be-build.sh base > /home/app/b31-gate/be-build-base.log 2>&1 &    # 全新构建 2–3 小时;只能在分支构建结束后开始
```
基线构建期间可以做(同一棵树一次一路):分支的 `be-smoke.sh branch`、`be-list.py branch`、`be-run.sh branch plan.tsv --selftest`,以及下面 A-FE 的分支侧，和 B、C、A-sql 第 2 步。
基线构建结束(`be-build-base.log` 打印 `rc=0` 和冻结清单)后:
```bash
./be-env.sh base
./be-smoke.sh branch && ./be-smoke.sh base              # 预期两侧 SMOKE PASS(rc=0、run>=90、failed=0)
./be-list.py branch && ./be-list.py base                # 预期打印两侧 suites/cases;分支多出来的是本批新增用例
./be-run.sh branch plan.tsv --selftest && ./be-run.sh base plan.tsv --selftest   # 预期各 3 行 pass、binaries unchanged: ok
nohup ./be-run.sh branch plan.tsv > /home/app/b31-gate/run-branch.log 2>&1 &
nohup ./be-run.sh base   plan.tsv > /home/app/b31-gate/run-base.log   2>&1 &
```
每 20 分钟在 progress 报一次:`tail -1 /home/app/b31-gate/run-*.log` 与两侧 `results.tsv` 行数。两侧都打印 `done: ... lines` 后:
```bash
./be-run.sh branch plan-slow.tsv & ./be-run.sh base plan-slow.tsv & wait      # SLOW 用例每个一个进程，超时 900 秒
./be-report.py recheck
./be-run.sh branch plan-recheck.tsv & ./be-run.sh base plan-recheck.tsv & wait
./be-report.py final            # 把 /home/app/b31-gate/be-report.md 全文贴进 progress
```
预期:分支 `branch only` 为 0；新增用例 not ok 为 0；both sides 两侧相同可接受。STOP:日志出现 `STOP`(`nothing-ran`、`env-failed`、`binaries changed`);"branch only" 或"new in the branch"的 not ok 不为 0(逐条写原因后等回复)。

## A-FE(hpdev,同一目录;每侧在它的 BE 跑完之后，或在基线 BE 构建期间先做分支侧)

```bash
./fe-smoke.sh branch 2>&1 | tee /home/app/b31-gate/fe-smoke-branch.log   # 预期 SMOKE PASS(clean 后离线构建，约 5 分钟)
./fe-run.sh branch > /home/app/b31-gate/fe-run-branch.out 2>&1           # 约 17 分钟;BUILD SUCCESS 或 FAILURE 都正常
./fe-smoke.sh base 2>&1 | tee /home/app/b31-gate/fe-smoke-base.log       # 基线 BE 全部跑完之后
./fe-run.sh base > /home/app/b31-gate/fe-run-base.out 2>&1
./fe-report.py                                                          # 先保存两侧 XML,再出清单与待复核的类
./fe-recheck.sh branch & ./fe-recheck.sh base & wait
./fe-report.py                  # 把 /home/app/b31-gate/fe/report.md 全文贴进 progress
```
预期:两侧类路径各自的 fe-parser;`branch only` 与 `new tests that are not ok` 每一条写原因;复核 `ok / ok` 的写"单独跑通过，全量里不稳定"。
STOP:`SMOKE FAIL`(离线缺依赖时脚本会提示，等需求负责人决定是否联网补一次);`fe-run` 打印 `rc=124`;`fe-run.sh` 发现已有 `run.log`(先报告)。

## A-sql(dev03,`cd $G`)

```bash
./s1-check.sh                   # 第 0 步已跑过;这里再跑一次，预期 result: PASS
nohup ./s2-run.sh > /home/app/workspaces/starrocks/b31-gate/sql/s2.out 2>&1 &
```
`s2` 跑 17 个目录(`-c 2`),其中 test_agg、test_agg_function、test_function、test_join、test_extract_range_predicate_from_scalar_apply 再各跑一轮 `@sequential`(行名带 `@seq`);失败的文件单独重跑。结束时打印 `default_replication_num back to: 3`。
- `branch/alone.tsv` 每行第 4 列都是 `OK`:直接 `./s4-report.py`。
- 否则在 progress 写"待部署确认:hpdev 集群切到基线 b30rc1 复核 test/sql",等 notes-b31 里"同意部署 b30rc1",并确认 B、C 已结束:
```bash
./s3-base.sh 2>&1 | tee /home/app/workspaces/starrocks/b31-gate/sql/s3.out   # 最后必须打印 branch artifacts restored: identical to stage/b31rc1/MANIFEST
./s4-report.py                  # 把 /home/app/workspaces/starrocks/b31-gate/sql/report.md 全文贴进 progress
```
STOP:`s3` 没有打印 `branch artifacts restored`;报告 `branch only` 不为 0 或 `not rechecked on the baseline` 不为 0。

## B(dev03,与单测并行)

```bash
cd $P/cycle
./cycle.sh harness 3.5 false --tag b31 & ./cycle.sh harness 4.2 false --tag b31 & wait
./cycle.sh harness 3.5 true  --tag b31 & ./cycle.sh harness 4.2 true  --tag b31 & wait
./cycle.sh replay-check-all --out $P/b31/replay-check
cd $G && ./b-check.py $P/b31/replay-check     # 预期 GATE B PASS
```
预期:四组 harness `RESULT: PASS`;四个 `$P/b31/replay-check/<模式>.check.log` 均 `RESULT: PASS`;`b-check.py` 打印每模式 TOTAL match/mismatch/unsupported/skipped 与 b30rc1 基线(`P/b31-assess/full-<模式>.summary.tsv`)的计数差，且各模式 match 不低于基线(batch31 修复后应上升;T1 使 s35 PostgreSQL 口径改为 ANSI)。
STOP:任何 `RESULT` 不是 PASS;任何模式 match 低于基线;`cycle.sh` 打印 `STOP`(例如对照容器集群不是共享集群的构建)。

## C(dev03,与单测并行;不能与 A-sql 第 3 步、D 同时)

```bash
cd $G && ./c-run.sh 2>&1 | tee /home/app/workspaces/starrocks/b31-gate/c/c-run.out   # 预期最后 gate C: 39/39 OK 与 GATE C PASS
```
`conf.sh` 的 `C_SPARK_COUNT=35`(含 `test_spark_b31_*` 11 个) + `C_EXTRA` 4 个 = 39 个目录。
STOP:`GATE C FAIL`(把 `NOT OK` 行和对应日志 `/home/app/workspaces/starrocks/b31-gate/c/<目录>.log` 的失败段贴出来)。

## D TPC-DS(独占 hpdev;所有单测、B、C、A-sql 都结束后)

先按下面只改 `$P/tpcds/config.sh`(不改其他 tpcds 脚本；commit 取 fix11 提交后的 HEAD，本门禁放行时由需求负责人确认):
```bash
# config.sh 中:
# RUN_NAME=${RUN_NAME:-run10}
# COMMIT[v3]=<b31rc1 的 HEAD commit>
# NAME[v3]="第 31 批发布候选(HEAD <commit>,stage/b31rc1)"
# ART[v3]="dirs|/usr/local/devstack/tpcds-ab/stage/b31rc1/fe-lib|/usr/local/devstack/tpcds-ab/stage/b31rc1/starrocks_be"
```
然后:
```bash
cd $P/tpcds
./run-all.sh ship               # 预期 queries: 103 statements、shipped to hpdev:...
cd $G && ./d-check.sh           # 预期 result: PASS(stage/v3 一行会写 "will be copied from .../stage/b31rc1/fe-lib")
cd $P/tpcds
nohup ./run-all.sh all > /home/app/workspaces/starrocks/b31-gate/tpcds-run10.log 2>&1 &
```
`all` = stage(把 b31rc1 拷成 stage/v3,v0 与 merge1 复用并核对)→ ddl/data(复用)→ prep → spark-ref(新 RUN_NAME 重跑真 Spark)→ native-ab(12 区块:v0 merge1 v3 v3 merge1 v0 v0 merge1 v3 v3 merge1 v0,merge1 与 v3 的区块含 LEGACY、ANSI)→ variants → report → restore(切回 v3 = b31rc1 并逐文件核对)。被别的负载打断(rc 3)时等 hpdev 空闲后原命令重跑，做完的轮会跳过。
预期:`run10/report.md` 门禁结论 native `v3/v0`、`v3/merge1` ≤ 1.02,legacy/ansi `v3/merge1` ≤ 1.02,原生版本间 DIFF = 0,末行 `GATE: PASS`;`variants.md` DIFF 全 0;restore 打印 `IDENTICAL`。
STOP:任何阶段 `STOP`;`GATE: FAIL` 或 `GATE: INCOMPLETE`;Spark 方言模式 merge1 与 v3 之间有 DIFF(逐条列出，由需求负责人判断);被标记"较慢且超出噪声"的语句逐条报告。

## 收尾(dev03)

```bash
cd $G && ./z-final.sh $P/b31/replay-check   # 预期最后一行 result: PASS
```
检查集群是 `stage/b31rc1`、BE 存活、`default_replication_num = 3`、hpdev 上没有门禁的进程在跑，并汇总 A/B/C/D 的结论行。把全文贴进 progress-b31。

## 不能做的事

- 删除或停止容器、镜像、卷(新建 `r31-ut-base` 只在"同意建容器 r31-ut-base"之后由 `a2-base-container.sh` 做);批量停进程(要停只按 PID 停本批自己起的);改 `run-be-ut.sh`、`run-fe-ut.sh`、`env.sh`;改 `gate-b31/` 脚本或加参数;在脚本以外另加排除。
- 同一棵树同时跑两路;两侧 BE 同时构建;在 D 计时期间跑任何测试或构建。
- 不碰 `b30-upstream` 树与第 30 批的 b30-gate 结果(只读核对 upstream.manifest);不碰 `/opt/cluster/spark` 配置与 5b 的 `/tmp/r5b-*` / `r5b-ut-base`。
- 脚本出错时贴出报错，不要自己修改，由需求负责人改好再交给你。
