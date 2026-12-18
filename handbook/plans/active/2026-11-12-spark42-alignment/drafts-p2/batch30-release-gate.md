# 第 30 批:发布前全量门禁(照做的命令)

需求负责人写，实施者只执行。脚本在 `drafts-p2/gate-b30/`(参数全在 `gate-b30/conf.sh`),TPC-DS 用 `drafts-p2/tpcds/`(参数在 `tpcds/config.sh`),其余步骤用 `cycle/cycle.sh`。规则与 5b 相同:按顺序执行，**不改脚本，不加参数，不换方法，不自拼命令**;任何一步打印 `STOP`、`FAIL`、`result: FAIL`,或者结果和这里写的预期不一致，就停在那一步，把输出原样贴进 progress-b30,等需求负责人回复。脚本说明与本机验证证据见 `audit-b30.md`。

下文 `P` = `/home/app/workspaces/starrocks/sr-worktrees/port41/handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2`,`G` = `$P/gate-b30`。

## 门禁一览

| 门禁 | 内容 | 判定 | 结果在哪 |
|---|---|---|---|
| 0 | 制品与源码一致:hpdev 树逐文件等于本机工作树，重建 `b30rc1` 并部署 | `s1-check.sh` 打印 `result: PASS` | progress |
| A-BE | 分支与基线 `19dcb0cfb24` 的 BE 全量单测(非 SLOW 全量 + SLOW 单跑 + 崩溃复核) | `be-report.md` 的 "branch only" 为 0 或逐条有理由;新增用例 not ok 为 0 | hpdev `/home/app/b30-gate/be-report.md` |
| A-FE | 两侧 `run-fe-ut.sh` 全量 + 单类复核 | `fe/report.md` 的 "branch only" 与 "new tests that are not ok" 复核后仍 `not ok / ok` 或 `not ok / absent` 的为 0 或逐条有理由;Trino 表两侧不通过数相同 | hpdev `/home/app/b30-gate/fe/report.md` |
| A-sql | `test/sql` 17 个原生目录(含 `@sequential` 用例)在分支集群跑，仍失败的文件切基线复核 | 报告末行 `branch only: 0`,`not rechecked on the baseline: 0` | dev03 `/home/app/workspaces/starrocks/b30-gate/sql/report.md` |
| B | harness 四组 + 回放两组 | `b-check.py` 打印 `GATE B PASS` | 本机 `tools/spark-compat/diff/results/hp-35|hp-42/b30/`、`$P/b30/replay/` |
| C | 24 个 `test_spark_*` + 4 个 NaN/常量目录 | `c-run.sh` 打印 `GATE C PASS`(28/28 OK) | dev03 `/home/app/workspaces/starrocks/b30-gate/c/dirs.tsv` |
| D | TPC-DS SF100:v0 / 上一发布版 merge1 / 候选 v3,原生 + LEGACY + ANSI | `run9/report.md` 末行 `GATE: PASS`;`variants.md` DIFF = 0 | hpdev `/usr/local/devstack/tpcds-ab/run9/` |
| 收尾 | 集群回到 `b30rc1`、环境还原、汇总 | `z-final.sh` 打印 `result: PASS` | progress |

## 需要需求负责人先回复的(写进 notes-b30,脚本只认 notes-b30 里的原话)

1. **"同意部署 b30rc1"**:第 0 步重建后部署到共享集群(`b29fix4` 不能当发布候选，原因见 audit-b30 第 2 节)。
2. **"同意建容器 r30-ut-base"**:基线 UT 容器(5b 的 `/tmp/r5b-upstream-hp` 里文件已全部被 tmpfs 清理删掉，`/tmp` 只剩 20G;新树放 `/home/app/b30-upstream`)。
3. **"同意部署 v0"**:A-sql 第 3 步把共享集群临时切到基线(只有第 2 步留下仍失败的文件时才需要)。
4. 门禁 D 的版本组合(audit-b30 第 5 节 Q3):本文按推荐写的是 v0 / merge1 / v3 三个版本;如果只要 v0 与 v3,需求负责人回复后由需求负责人改 `tpcds/config.sh`(Spark 方言模式那时没有对照，报告判"未判定")。

## 时间预估(按 5b 与第 29 批实测)

| 段 | 预计 |
|---|---|
| 第 0 步(同步、重建、部署、检查) | 30–40 分钟 + 等"同意部署" |
| A 准备(基线树、容器、prep、检查) | 30 分钟 + 等"同意建容器" |
| BE 构建:分支增量 / 基线全新 | 20–40 分钟 / 2–3 小时(新容器没有 ccache) |
| BE 主跑(两侧并行)+ SLOW + 复核 + 报告 | 60 分钟 |
| FE 冒烟两侧 + 全量两侧(串行)+ 复核 | 1.5–2 小时(5b:每侧全量 17 分钟,复核 1 小时) |
| A-sql 分支 / 基线复核 | 45 分钟 / 15–20 分钟 |
| B(harness 四组约 15 分钟,回放两组约 30 分钟)、C(约 10 分钟) | 1 小时内，与 A 的单测并行 |
| D(spark-ref 约 50 分钟、12 个计时区块约 80 分钟、变体约 25 分钟) | 3 小时,独占 hpdev |
| 合计(墙钟) | 约 9–11 小时 |

## 执行顺序

```
第 0 步 ──► A 准备 ──► BE 构建(分支 → 基线) ──► BE 主跑/SLOW/复核/报告 ──► FE(基线侧)
               │            │ 基线构建期间:分支 FE 冒烟+全量;B;C;A-sql 第 2 步
               └────────────┴──► 全部单测、B、C、A-sql 第 2 步结束 ──► A-sql 第 3、4 步 ──► D ──► 收尾
```

- 同一棵树同一时刻只跑一路(BE 或 FE),脚本里有 `assert_idle`;两侧的 BE 构建必须串行。
- B 与 C 只用 Spark 对照容器和共享集群，可以与单测同时跑;**A-sql 第 3 步和 D 会切共享集群**,开始前 B、C、A-sql 第 2 步必须都已结束(脚本会检查)。
- D 要独占 hpdev:所有单测、harness、回放、test/sql 都结束后才开始(`d-check.sh` 检查)。

---

## 第 0 步 发布候选与源码一致(dev03)

查出的问题(audit-b30 第 2 节):hpdev 树上的 `fe/fe-core/src/main/java/com/starrocks/sql/formatter/AST2SQLVisitor.java` 还是第 23 批 U7 的 `quote()` 版本(本机已在 U7 撤回时还原),`cycle.sh sync` 不传"改回原样"的文件，所以 `b22fix` 起到 `b29fix4` 的 FE 都带着它。`cycle.sh` 的 `SYNC_RESTORED` 已加上这个文件。

```bash
cd $P/cycle
./cycle.sh sync                 # 预期:files N,SYNC OK(会把 AST2SQLVisitor.java 传过去)
cd $G && ./a0-ship.sh           # 预期:两份清单(branch 约 12266 个文件、base 11911 个)、shipped ... scripts
ssh hpdev "python3 /home/app/b30-gate/bin/tree-manifest.py verify /usr/local/devstack/workspaces/starrocks/port41 /home/app/b30-gate/branch.manifest"
                                # 预期:0 differ, 0 missing, 0 wrong mode, 0 extra
cd $P/cycle && ./cycle.sh build b30rc1     # 预期:打印 fe-core / fe-grammar-spark / starrocks_be 三行 sha
```
在 progress 写"待部署确认 b30rc1",等 notes-b30 里"同意部署 b30rc1":
```bash
./cycle.sh deploy b30rc1        # 02-swap.sh + compat-deploy;预期 on b30rc1 ... BE_ALIVE true,两个对照容器重装成功
cd $G && ./s1-check.sh          # 预期最后一行 result: PASS
```
STOP:`sync` 不是 `SYNC OK`;树核对有任何 differ/missing/extra;`build` 失败;`s1-check.sh` 任何 FAIL。

## A 准备

dev03:
```bash
cd $G
./a1-base-sync.sh               # 预期:files to take from git: 约 870,archive 约 5MB,最后 BASE TREE OK: /home/app/b30-upstream = 19dcb0cfb24 (11911 files)
```
等 notes-b30 里"同意建容器 r30-ut-base":
```bash
./a2-base-container.sh          # 预期:created r30-ut-base: bridge starrocks/dev-env-ubuntu:4.1.7 /home/app/b30-upstream:/up ...;docker top 只有 sleep infinity
```
hpdev(以 app 身份,`cd /home/app/b30-gate/bin`):
```bash
./a3-prep.sh                    # 预期:每个目录 root-owned N -> 0;两容器 r5bapp 条目;基线 strip-debug 预置与 gensrc;prep done
./be-env.sh branch && ./be-env.sh base     # 预期两侧 verbatim: ok (lines 66-78, 239-349)、no build/run lines: ok
./a4-check.sh 2>&1 | tee /home/app/b30-gate/a4-check.log      # 预期最后一行 result: PASS
```
STOP:`a1` 打包超过 50MB(脚本会 STOP 并给出交人传的文件);任何 `-> 0` 以外的属主结果;`a4-check` 任何 FAIL。

## A-BE(hpdev,`cd /home/app/b30-gate/bin`)

```bash
./be-build.sh branch 2>&1 | tee /home/app/b30-gate/be-build-branch.log    # 预期 rc=0、Built target starrocks_test、冻结清单
nohup ./be-build.sh base > /home/app/b30-gate/be-build-base.log 2>&1 &    # 全新构建 2–3 小时;只能在分支构建结束后开始
```
基线构建期间可以做(同一棵树一次一路):分支的 `be-smoke.sh branch`、`be-list.py branch`、`be-run.sh branch plan.tsv --selftest`,以及下面 A-FE 的分支侧，和 B、C、A-sql 第 2 步。
基线构建结束(`be-build-base.log` 打印 `rc=0` 和冻结清单)后:
```bash
./be-env.sh base                                        # 构建后再生成一次也可以，内容相同
./be-smoke.sh branch && ./be-smoke.sh base              # 预期两侧 SMOKE PASS(rc=0、run>=90、failed=0)
./be-list.py branch && ./be-list.py base                # 预期打印两侧 suites/cases;分支多出来的是本分支新增用例
./be-run.sh branch plan.tsv --selftest && ./be-run.sh base plan.tsv --selftest   # 预期各 3 行 pass、binaries unchanged: ok
nohup ./be-run.sh branch plan.tsv > /home/app/b30-gate/run-branch.log 2>&1 &
nohup ./be-run.sh base   plan.tsv > /home/app/b30-gate/run-base.log   2>&1 &
```
每 20 分钟在 progress 报一次:`tail -1 /home/app/b30-gate/run-*.log` 与两侧 `results.tsv` 行数。两侧都打印 `done: ... lines` 后:
```bash
./be-run.sh branch plan-slow.tsv & ./be-run.sh base plan-slow.tsv & wait      # SLOW 用例每个一个进程，超时 900 秒
./be-report.py recheck
./be-run.sh branch plan-recheck.tsv & ./be-run.sh base plan-recheck.tsv & wait
./be-report.py final            # 把 /home/app/b30-gate/be-report.md 全文贴进 progress
```
预期(5b 参照):分支 `ok` 约 10700、`crash` 与 `failed` 两侧相同(5b:`HdfsFileSystemTest` 17 个用例复核后两侧都是 1 pass/8 fail/9 crash、`KVStoreTest.calc_rocksdb_write_buffer_size_test`、`LakeDataSourceTest.test_warmup_pk_index_sst_files`、`ParquetCLIReaderTest.SLOW_ReadArrowFuzzingParquetFiles`),"branch only" 为 0。
STOP:日志出现 `STOP`(`nothing-ran`、`env-failed`、`binaries changed`);"branch only" 或"new in the branch"的 not ok 不为 0(逐条写原因后等回复)。

## A-FE(hpdev,同一目录;每侧在它的 BE 跑完之后，或在基线 BE 构建期间先做分支侧)

```bash
./fe-smoke.sh branch 2>&1 | tee /home/app/b30-gate/fe-smoke-branch.log   # 预期 SMOKE PASS(clean 后离线构建，约 5 分钟)
./fe-run.sh branch > /home/app/b30-gate/fe-run-branch.out 2>&1           # 约 17 分钟;BUILD SUCCESS 或 FAILURE 都正常
./fe-smoke.sh base 2>&1 | tee /home/app/b30-gate/fe-smoke-base.log       # 基线 BE 全部跑完之后
./fe-run.sh base > /home/app/b30-gate/fe-run-base.out 2>&1
./fe-report.py                                                          # 先保存两侧 XML,再出清单与待复核的类
./fe-recheck.sh branch & ./fe-recheck.sh base & wait
./fe-report.py                  # 把 /home/app/b30-gate/fe/report.md 全文贴进 progress
```
预期(5b 参照):分支 `Tests run` 约 22200 以上、基线约 21565;两侧类路径各自的 fe-parser(`/workspace/...`、`/up/...`)。"branch only" 与 "new tests that are not ok" 每一条写原因;复核 `ok / ok` 的写"单独跑通过，全量里不稳定"。
STOP:`SMOKE FAIL`(尤其是离线缺依赖：脚本会提示，等需求负责人决定是否联网补一次);`fe-run` 打印 `rc=124`;`fe-run.sh` 发现已有 `run.log`(说明重复跑，先报告)。

## A-sql(dev03,`cd $G`)

```bash
./s1-check.sh                   # 第 0 步已跑过;这里再跑一次，预期 result: PASS
nohup ./s2-run.sh > /home/app/workspaces/starrocks/b30-gate/sql/s2.out 2>&1 &
```
`s2` 跑 17 个目录(`-c 2`),其中 test_agg、test_agg_function、test_function、test_join、test_extract_range_predicate_from_scalar_apply 再各跑一轮 `@sequential`(行名带 `@seq`;5b 只补了最后一个);失败的文件单独重跑。`test_extract_range_predicate_from_scalar_apply` 的目录轮是 `no-summary`(0 个非 sequential 用例)属正常，看它的 `@seq` 行。结束时打印 `default_replication_num back to: 3`。
- `branch/alone.tsv` 每行第 4 列都是 `OK`:直接 `./s4-report.py`。
- 否则在 progress 写"待部署确认:hpdev 集群切到基线 v0 复核 test/sql",等 notes-b30 里"同意部署 v0",并确认 B、C 已结束:
```bash
./s3-base.sh 2>&1 | tee /home/app/workspaces/starrocks/b30-gate/sql/s3.out   # 最后必须打印 branch artifacts restored: identical to stage/b30rc1/MANIFEST
./s4-report.py                  # 把 /home/app/workspaces/starrocks/b30-gate/sql/report.md 全文贴进 progress
```
5b 参照:`test_jodatime_format`(集群 UTC)、`test_named_argments`、`test_invalid_json`(缺 100-continue 头)两侧都失败;`test_array` 目录内不稳定、单跑通过。
STOP:`s3` 没有打印 `branch artifacts restored`;报告 `branch only` 不为 0 或 `not rechecked on the baseline` 不为 0。

## B(dev03,与单测并行)

```bash
cd $P/cycle
./cycle.sh harness 3.5 false --tag b30 & ./cycle.sh harness 4.2 false --tag b30 & wait
./cycle.sh harness 3.5 true  --tag b30 & ./cycle.sh harness 4.2 true  --tag b30 & wait
mkdir -p $P/b30/replay
./cycle.sh replay s35  subset:b27 $P/b30/replay/s35-b30
./cycle.sh replay s42a subset:b27 $P/b30/replay/s42a-b30
cd $G && ./b-check.py $P/b30/replay/s35-b30 $P/b30/replay/s42a-b30     # 预期 GATE B PASS
```
预期:四组 `RESULT: PASS`;回放 TOTAL 3.5 ≥ 1087、4.2 ≥ 1255(第 29 批 b29fix 的数);`b-check.py` 还会列出比 b29fix 下降的文件(总数达标时只提示)。
STOP:任何 `RESULT` 不是 PASS;总数低于下限;`cycle.sh` 打印 `STOP`(例如对照容器的集群不是共享集群的构建：第 0 步的 deploy 没跑 compat-deploy)。

## C(dev03,与单测并行;不能与 A-sql 第 3 步、D 同时)

```bash
cd $G && ./c-run.sh 2>&1 | tee /home/app/workspaces/starrocks/b30-gate/c/c-run.out   # 预期最后 gate C: 28/28 OK 与 GATE C PASS
```
STOP:`GATE C FAIL`(把 `NOT OK` 行和对应日志 `/home/app/workspaces/starrocks/b30-gate/c/<目录>.log` 的失败段贴出来)。

## D TPC-DS(独占 hpdev;所有单测、B、C、A-sql 都结束后)

`07-report.py` 已修(Spark 方言模式没有对照版本时不再判"通过",报告末行给总判定 `GATE: PASS|FAIL|INCOMPLETE`),`config.sh` 已改成本批的版本组合与 `RUN_NAME=run9`(不复用 run8:run8 只有 cycle.sh deploy 的切换日志)。
```bash
cd $P/tpcds
./run-all.sh ship               # 预期 queries: 103 statements、shipped to hpdev:...
cd $G && ./d-check.sh           # 预期 result: PASS(stage/v3 一行会写 "will be copied from .../stage/b30rc1/fe-lib")
cd $P/tpcds
nohup ./run-all.sh all > /home/app/workspaces/starrocks/b30-gate/tpcds-run9.log 2>&1 &
```
`all` = stage(把 b30rc1 拷成 stage/v3,v0 与 merge1 复用并核对)→ ddl/data(复用)→ prep → spark-ref(新的 RUN_NAME 会重跑真 Spark)→ native-ab(12 个区块:v0 merge1 v3 v3 merge1 v0 v0 merge1 v3 v3 merge1 v0,merge1 与 v3 的区块含 LEGACY、ANSI)→ variants → report → restore(切回 v3 = b30rc1 并逐文件核对)。被别的负载打断(rc 3)时等 hpdev 空闲后原命令重跑，做完的轮会跳过。
预期:`run9/report.md` 门禁结论 native `v3/v0`、`v3/merge1` ≤ 1.02,legacy/ansi `v3/merge1` ≤ 1.02,原生版本间 DIFF = 0,末行 `GATE: PASS`;`variants.md` DIFF 全 0;restore 打印 `IDENTICAL`。把报告的"门禁结论"与第 1–3 节的 x.2 性能表贴进 progress。
STOP:任何阶段 `STOP`;`GATE: FAIL` 或 `GATE: INCOMPLETE`;Spark 方言模式 merge1 与 v3 之间有 DIFF(逐条列出，由需求负责人判断是否为第 13–29 批有意的语义变化，见 audit-b30 第 5 节 Q3);被标记"较慢且超出噪声"的语句逐条报告。

## 收尾(dev03)

```bash
cd $G && ./z-final.sh $P/b30/replay/s35-b30 $P/b30/replay/s42a-b30   # 预期最后一行 result: PASS
```
检查集群是 `stage/b30rc1`、BE 存活、`default_replication_num = 3`、hpdev 上没有门禁的进程在跑，并汇总 A/B/C/D 的结论行。把全文贴进 progress。

## 不能做的事

- 删除或停止容器、镜像、卷(新建 `r30-ut-base` 只在"同意建容器"之后由 `a2-base-container.sh` 做);批量停进程(要停只按 PID 停本批自己起的);改 `run-be-ut.sh`、`run-fe-ut.sh`、`env.sh`;改脚本或加参数;在脚本以外另加排除。
- 同一棵树同时跑两路;两侧 BE 同时构建;在 D 计时期间跑任何测试或构建。
- 碰 `/opt/cluster/spark` 的配置、hpdev 上 `diff/results/hp-35|42/b29-recheck*`、5b 的 `/tmp/r5b-*` 与 `r5b-ut-base`。
- 脚本出错时贴出报错，不要自己修改，由需求负责人改好再交给你。
