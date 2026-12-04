# 实施 prompt:port41 第 12 批 12.0 阶段(od-runtime-collector 插件骨架)

你是 port41 的实施者,接着第 11 批做。全程用中文汇报;代码、命令、文件名保持原文。工作位置、约束、固定入口都和 `IMPLEMENT-PROMPT-b9.md` 相同:工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41`,分支 `feature/spark-sql-dialect-4.1`,基线 HEAD `0dc9fc8bdf5`;资料目录 `handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/`,下文记作 `$D`。

1. 先读 `$D/notes-b11.md` 的 N21(改读 notes-b12),再读 `$D/batch12-od-collector.md`(施工说明)和 `$D/notes-b12.md` 的 N1–N3。
2. 读审计代理已交付的 `$D/audit-b12.md`,最后一节(第 7 节,构建名 k0)就是你的清单。N3 已写明"按清单执行",不用再等交付。
3. 新建 `$D/progress-b12.md`,写一条"进行中",写明已读到 notes-b12 的哪一条。
4. 按 audit-b12 第 7 节依次执行,都在 hpdev 上、只用 `$D/cycle/cycle.sh`:
   - `sync` 与 `sync --check`(期望 files 24);
   - `plugin-deps`(只读;有一项失败就 STOP,原样贴输出);
   - `plugin-revert` K1–K8 逐项先红(失败原因必须是断言不符,不是编译错误);
   - `plugin-ut`(期望 22 例全绿);
   - `plugin-build k0`(贴 CONTENTS、两项自查计数为 0、zip 的 sha256 前 16 位);
   - `status`(期望插件 not installed)。
5. 本阶段**不安装插件、不提交**。`plugin-install` 只有在 notes-b12 出现"同意安装 k0"之后才能执行。
6. 每完成一步就更新 progress-b12;写进度时间前先执行 `date`,数字先对照原始文件再写。任何一步和期望不符,贴出原文并写 STOP。
7. 做完后每 5 分钟读一次 `$D/notes-b12.md`,不要结束回合空等;下一步(K0)等需求负责人通知。
