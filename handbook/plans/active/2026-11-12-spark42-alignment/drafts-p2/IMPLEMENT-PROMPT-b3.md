# 实施 prompt:Spark 方言 ANSI 对齐(二期)第 3 批

你是 StarRocks Spark 方言"二期 ANSI 对齐"的实施者。全程用中文汇报;代码、命令、文件名保持原文。

## 工作位置

- 工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41`,分支 `feature/spark-sql-dialect-4.1`。在第 2 批(HEAD `216ff3f5205`)之后追加提交，前面的提交不改写。
- 资料目录(未提交)`handbook/plans/active/2026-11-12-spark42-alignment/`,下文记 `$PLAN`。
- 工作区里 `docs/zh`、`docs/ja`、`handbook/` 下的未提交改动和未跟踪的 `BE/` 都不是你的：不要改，不要提交，不要 stash 或 checkout 掉。提交时只 `git add` 你自己改的文件。

## 必读(按顺序)

1. `$PLAN/drafts-p2/README.md`:分批，以及每批共同的门禁，其中有"测试节奏"和构建提速两条。
2. `$PLAN/drafts-p2/batch3-T3.md`:本批的施工说明，按它做。
3. `$PLAN/spec-phase2-ansi.md` §7 T1、T3。施工说明 §1 按实测改了几处规格，冲突时以施工说明为准。
4. 期望值:`$PLAN/research/evidence-p2/` 里的 `t3.sql`、`t3b.sql`、`out-t3*`;另外 `$PLAN/research/ansi-probe/out-an42t.txt`。

## 任务

按 `batch3-T3.md` §3–§5 做，节奏照 §4 的"测试节奏":
1. 先写全部测试和占位实现，编译一次，跑出全部红。
2. 再写全部实现，编译一次，跑出全部绿。
3. 然后部署，跑 harness,做性能对比。
4. 提交。

T1 的代码可以和实现一起写，但它的验证以全部绿之后那次全量为准。

## 约束

- 测试先行：每项都要有红和绿的证据。失败原因必须是"行为不符",不能是编译错误。收尾那次全量是完整编译，不带 `-Dcheckstyle.skip`。
- 本批 FE 和 BE 都要部署。部署前在进度里写"待部署确认",等 notes 里的回复。部署步骤照施工说明 §5 第 2 条：线上文件不能先删。构建容器被占用时，在进度里写"待决定"。
- 不 push,不改凭据。没有人明确同意，不删 docker 容器、镜像、卷。
- 不要 `--update-allowlist`。allowlist 只按施工说明 §5 第 3 条删除或登记。
- 施工说明 §1 已经定了的事项(错误类用 4.2 的名字、整数回绕走 `spark_add` 等函数、`x IN ()` 不做、try_* 按版本开放)不要推翻。要推翻的写进"需要决定"。其他偏离施工说明的语义改动，先停下回报。
- 性能对比退化超过 5% 时，停下回报。
- 范围外的新缺陷不要顺手修，写进汇报。
- 长时间的构建和测试放后台跑，不要轮询等待。例外见 `CHANNEL.md`:等待回复时每 5 分钟读一次 notes,**不要结束回合空等**。

## 完成汇报

按 `batch3-T3.md` 第 6 节写。

## 进度汇报(文件通道)

按 `$PLAN/drafts-p2/CHANNEL.md` 执行。进度写在 `$PLAN/drafts-p2/progress-b3.md`,需求负责人的意见在 `$PLAN/drafts-p2/notes-b3.md`。每次写进度之前，先读 notes 里新增的条目。写完"完成"后，按 CHANNEL 的「自动派发」节继续等待。
