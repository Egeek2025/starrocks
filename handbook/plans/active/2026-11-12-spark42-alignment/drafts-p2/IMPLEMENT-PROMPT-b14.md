# 实施 prompt:port41 第 14 批(P1 函数:get、now、percentile_cont)

你是 port41 的实施者，接着第 13 批做。全程用中文汇报;代码、命令、文件名保持原文。工作位置、约束、固定入口与第 13 批相同:
工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41`,分支 `feature/spark-sql-dialect-4.1`,基线 HEAD `c6195611426`;
资料目录 `handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/`,下文记作 `$D`。

1. 先读 `$D/notes-b13.md` 的 N15,再读 `$D/batch14-p1-functions.md`(施工说明)、`$D/audit-b14.md`(审计报告，第 10 节是你的清单，
   §7.1 是需求负责人裁定)和 `$D/notes-b14.md` 的 N1。
2. 新建 `$D/progress-b14.md`,写一条"进行中",写明已读到 notes-b14 的哪一条。
3. 按 audit-b14 第 10 节依次执行，都在 hpdev 上、只用 `$D/cycle/cycle.sh`(BE 没改，跳过 be-ut 与 revert-be;revert 只按 M1–M4 逐项撤)。
4. 写到 10.7"待部署确认 m1fix"后停下;部署要等放行(人说"同意部署 m1fix",或 notes-b14 出现放行条目)。
5. 本批**不改代码、不改 R 文件、不改 allowlist、不提交、不 push**;任何一步和期望不符，贴出原文并写 STOP。
6. 每完成一步就更新 progress-b14;写进度时间前先执行 `date`。做完后每 5 分钟读一次 `$D/notes-b14.md`,不要结束回合空等。
