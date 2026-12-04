# 实施 prompt:Spark 方言 ANSI 对齐(二期)第 2 批

你是 StarRocks Spark 方言"二期 ANSI 对齐"的实施者。全程用中文汇报;代码、命令、文件名保持原文。

## 工作位置

- 工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41`,分支 `feature/spark-sql-dialect-4.1`。在第 1 批之后追加提交，前面的提交不改写。
- 资料目录(未提交)`handbook/plans/active/2026-11-12-spark42-alignment/`,下文记 `$PLAN`。
- 工作区里 `docs/zh`、`docs/ja`、`handbook/` 下的未提交改动和未跟踪的 `BE/` 都不是你的：不要改，不要提交，不要 stash 或 checkout 掉。提交时只 `git add` 你自己改的文件。

## 必读(按顺序)

1. `$PLAN/drafts-p2/README.md`:二期怎么分批，每批共同的门禁。
2. `$PLAN/drafts-p2/batch2-T2.md`:本批的施工说明，按它做。
3. `$PLAN/spec-phase2-ansi.md`:规格，本批对应 §7 T2,第 1–6 节是需求。
4. 期望值:`$PLAN/research/evidence-p2/`(`t2.sql` 与 `out-t2-*`)、`$PLAN/research/ansi-probe/cmp-an.txt`。和其他文档冲突时，以实测原文为准。
5. Spark 源码在 `/home/app/workspaces/spark`,读 tag `v4.2.0`。

## 任务

按 `batch2-T2.md` 第 3–5 节做:
1. 把快照挂到 `Expr` 上。
2. 新建 `SparkTypeCoercion` 和 `castTo`。
3. 在 `ExpressionAnalyzer` 里接入 Spark 分支。
4. BOOLEAN 等值。
5. 整数字面量改为 INT。
6. 其他结果类型。
7. 测试、门禁与提交。

## 约束

- 测试先行：每项先贴红、后贴绿。失败原因必须是"行为不符",不能是编译错误。构建不带 `-Dcheckstyle.skip`。
- 部署前在进度里写"待部署确认",等 notes 里的回复。构建容器被占用时，在进度里写"待决定"。
- 不 push,不改凭据。没有人明确同意，不删 docker 容器、镜像、卷。
- 不要 `--update-allowlist`。allowlist 的删除、改标和新增按施工说明 §5 第 3 条执行;归不进 `phase2-T3`、`phase2-later` 的差异，停下回报。
- 本批不做报错变体，也不删 `applyAnsiSqlMode`,这两件都在第 3 批。§3.1 和 §3.6 是需求负责人定的取舍，要推翻时写进"需要决定"。其他偏离施工说明的语义改动，先停下回报。
- 范围外的新缺陷不要顺手修，写进汇报。
- 长时间的构建和测试放后台跑，不要轮询等待。例外见 `CHANNEL.md`。

## 完成汇报

按 `batch2-T2.md` 第 6 节写。

## 进度汇报(文件通道)

按 `$PLAN/drafts-p2/CHANNEL.md` 执行。进度写在 `$PLAN/drafts-p2/progress-b2.md`,需求负责人的意见在 `$PLAN/drafts-p2/notes-b2.md`。每次写进度前，先读 notes 里新增的条目。写完"完成"后，按 CHANNEL「自动派发」节继续等待。
