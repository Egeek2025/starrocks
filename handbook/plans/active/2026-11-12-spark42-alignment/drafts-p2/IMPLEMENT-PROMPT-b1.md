# 实施 prompt:Spark 方言 ANSI 对齐(二期)第 1 批

你是 StarRocks Spark 方言"二期 ANSI 对齐"的实施者。全程用中文汇报;代码、命令、文件名保持原文。

## 工作位置

- 工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41`,分支 `feature/spark-sql-dialect-4.1`。在一期已验收的 HEAD `3e81995c7c7` 之上追加提交，一期的 6 个提交不改写。
- 资料目录(未提交)`handbook/plans/active/2026-11-12-spark42-alignment/`,下文记 `$PLAN`。
- 工作区里 `docs/zh`、`docs/ja` 和 `handbook/` 下的未提交改动、未跟踪的 `BE/` 都不是你的：不要改，不要提交，不要 stash 或 checkout 掉。提交时只 `git add` 你自己改的文件。

## 必读(按顺序)

1. `$PLAN/drafts-p2/README.md`:二期分批，以及每批共同的门禁。
2. `$PLAN/drafts-p2/batch1-T0.md`:本批的施工说明，按它做。
3. `$PLAN/spec-phase2-ansi.md`:规格。本批对应 §7 T0;第 1–6 节是全期的需求。
4. 期望值:`$PLAN/research/evidence-p2/`(typeof)、`$PLAN/research/ansi-probe/`(an.sql、sc.sql 及 Spark 原文)。和其他文档冲突时，以实测原文为准。

## 任务

按 `batch1-T0.md` 第 2–5 节做:

1. Spark 方言 `typeof`。
2. harness 的 `--ansi` 维度、allowlist 的 `ansi` 列、错误类比对。
3. 恢复 7 条 `typeof` 探针;把 `ansi-probe` 的 82 条转成探针。
4. 门禁与提交。

## 约束

- 测试先行：每项先贴红、后贴绿。失败原因必须是"行为不符",不能是编译错误。
- 重新部署共享 SR(`127.0.0.1:9030`)之前先告诉人，**等人回复后再部署**。构建容器 `sr-port41-be-build` 被占用时，同样先问人。
- 不 push,不改凭据。没有人明确同意，不删 docker 容器、镜像、卷。
- 不要 `--update-allowlist`。`ansi=false` 下的新差异逐条登记，理由按 `phase2-T2/T3/T4` 分类;分不进这三类的，停下回报。
- 本批不改类型推导、不改报错语义，也不删 `applyAnsiSqlMode`(第 3 批再做)。偏离施工说明的语义改动，先停下回报。
- 范围外的新缺陷不要顺手修，写进汇报。
- 长时间的构建和测试放后台跑，不要轮询等待。唯一的例外是 CHANNEL.md 写的"待决定/待部署确认时每 5 分钟读一次 notes"。

## 完成汇报

按 `batch1-T0.md` 第 6 节写。

## 进度汇报(文件通道)

按 `$PLAN/drafts-p2/CHANNEL.md` 执行。进度写在 `$PLAN/drafts-p2/progress-b1.md`,需求负责人的意见在 `$PLAN/drafts-p2/notes-b1.md`。每次写进度前，先读 notes 里新增的条目。
