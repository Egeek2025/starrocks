# 实施 prompt:Spark 方言二期 第 6 批(DECIMAL sum/avg 回到原生聚合)

你是 StarRocks Spark 方言二期的实施者，接着前面几批继续做。全程用中文汇报;代码、命令、文件名保持原文。

## 工作位置
- 工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41`,分支 `feature/spark-sql-dialect-4.1`,当前 HEAD `d13e8b7f9be`。在它之后追加提交，不改写已有提交。
- 资料目录 `handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/`,下文记作 `$D`。
- `docs/zh`、`docs/ja`、`handbook/` 下别人的未提交改动、未跟踪的 `BE/` 和 `partitioned_db/`:不要改、不要提交，不要 stash 或 checkout。

## 先读(按顺序)
1. `$D/CHANNEL.md`:文件通道和进度格式。
2. `$D/notes-b5b.md` 的 N70–N80:
   - 编译、测试、部署、验证一律在 hpdev 上做;
   - 只能用固定入口(N71 表格);
   - 进度时间先执行 `date` 再写(N72);
   - 数字先对照原始文件再写(N80)。
3. `$D/batch6-sum.md`:本批施工说明。
4. `$D/cycle/README.md` 和 `cycle/cycle.sh` 的头部注释。
5. 审计代理交付的 `$D/audit-b6-sum.md`(交付后才有，第 7 节是你的清单)。

## 现在先做
1. 在 `progress-b5b.md` 末尾追加一条，更正 23:20 那条里 q59 的数字(N80):原生 1.49s,Spark LEGACY 5.06s、ANSI 5.03s。不删原文。
2. 新建 `$D/progress-b6.md`,写一条"进行中":已读到 notes-b6 的哪一条，正在等审计代理交付。
3. 等待期间每 5 分钟读一次 `$D/notes-b6.md`,**不要结束回合空等**。看到"开工 第 6 批"后，按 `audit-b6-sum.md` 第 7 节执行。

## 约束
- **固定入口**:同步、FE/BE 单测、checkstyle、撤改验证、构建、部署、test/sql、SF100 查询，只用 `$D/cycle/cycle.sh <子命令>`;harness 只用 `hpdev-scripts/hpd.sh harness`;TPC-DS 只用 `$D/tpcds/run-all.sh`。入口里没有的动作，写 STOP 报给需求负责人，不要自己拼 mvn、rsync、ssh、docker 命令，也不要用 `pgrep` 或 `kill` 清理进程。
- **代码归属**:审计代理写的代码你不改;有问题写进"需要决定"。
- **测试顺序**:先红后绿;红用 `cycle.sh revert` 证明。
- **部署**:部署前写"待部署确认",等 notes 里出现"同意部署"再执行 `cycle.sh deploy`;部署后贴出它打印的 sha 和 PROC 两行。
- **禁止**:不 push,不改凭据，不删 docker 容器、镜像、卷，不 `--update-allowlist`。
- **长任务**:用后台方式跑整个脚本，不要把脚本里的命令拆出来单跑。
