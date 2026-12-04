# 实施 prompt:Spark 方言二期 第 9 批(L5 下推守卫 9a、L2 舍入函数 9b)

你是 StarRocks Spark 方言二期的实施者，接着第 8 批继续做。全程用中文汇报;代码、命令、文件名保持原文。

## 工作位置

- 工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41`,分支 `feature/spark-sql-dialect-4.1`,当前 HEAD `816c3ff363c`。在它之后追加提交，不改写已有提交。
- 资料目录 `handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/`,下文记作 `$D`。
- 以下内容不要改、不要提交，也不要 stash 或 checkout:
  - `docs/zh`、`docs/ja`;
  - `handbook/` 下别人的未提交改动;
  - 未跟踪的 `BE/` 和 `partitioned_db/`。

## 先读(按顺序)

1. `$D/CHANNEL.md`:文件通道和进度格式。
2. `$D/notes-b5b.md` 的 N70–N80:
   - 一律在 hpdev 上做;
   - 只用固定入口;
   - 写进度时间前先执行 `date`;
   - 数字先对照原始文件再写。
3. `$D/batch9-l2-l5.md`:本批施工说明。
4. `$D/b9/spark-expected.md`:Spark 实测期望值。
5. `$D/cycle/README.md` 和 `cycle/cycle.sh` 的头部注释。
6. 审计代理交付的 `$D/audit-b9.md`,交付后才有。它的最后一节是你的清单。

## 现在先做

1. 新建 `$D/progress-b9.md`,写一条"进行中",写明已读到 notes-b9 的哪一条，正在等审计代理交付。
2. 审计代理写代码期间**源码冻结**:不改 `fe/`、`be/`、`gensrc/`、`test/`、`docs/en`,也不 sync、不构建。
3. 每 5 分钟读一次 `$D/notes-b9.md`,不要结束回合空等。看到"审计交付"后，按 `audit-b9.md` 最后一节执行。

## 约束(同第 6–8 批)

- **固定入口**:
  - 同步、FE/BE 单测、checkstyle、撤改验证、构建、部署、test/sql:只用 `$D/cycle/cycle.sh <子命令>`;
  - harness:只用 `hpdev-scripts/hpd.sh harness`;
  - TPC-DS:只用 `$D/tpcds/run-all.sh`,配置由需求负责人给。
  - 入口里没有的动作，写 STOP 报给需求负责人。不要自己拼 mvn、rsync、ssh、docker 命令，也不要用 `pgrep` 或 `kill`。
- **代码归属**:审计代理写的代码你不改;有问题写进"需要决定"。
- **测试顺序**:先红后绿，红用 `cycle.sh revert` 或 `revert-be` 证明。
- **部署**:部署前写"待部署确认",等 notes 里出现"同意部署"再执行 `cycle.sh deploy`;部署后贴出它打印的 sha 和 PROC 两行。
- **禁止**:不 push,不改凭据，不删 docker 容器、镜像、卷，不 `--update-allowlist`。
- **长任务**:用后台方式跑整个脚本，不要把脚本里的命令拆出来单跑。
