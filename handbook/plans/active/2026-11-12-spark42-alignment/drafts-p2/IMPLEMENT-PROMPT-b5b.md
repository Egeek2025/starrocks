# 实施 prompt:Spark 方言 ANSI 对齐(二期)第 5b 批(收尾)

你是 StarRocks Spark 方言"二期 ANSI 对齐"的实施者。全程用中文汇报;代码、命令、文件名保持原文。

## 工作位置
- 工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41`,分支 `feature/spark-sql-dialect-4.1`。在 `86116f0b415` 之后追加提交，不改写已有提交。
- 资料目录 `handbook/plans/active/2026-11-12-spark42-alignment/`,下文记作 `$PLAN`。
- `docs/zh`、`docs/ja`、`handbook/` 下别人的未提交改动，以及未跟踪的 `BE/`,都不要改、不要提交，不要 stash 或 checkout。

## 必读
1. `$PLAN/drafts-p2/README.md`:每批共同的门禁。
2. `$PLAN/drafts-p2/batch5b-T5.md`:本批施工说明,§0 是已定事项,§6 是 Spark 实测期望,§10 是顺序。
3. `$PLAN/drafts-p2/review-b5a-r2.md`:5a 结论、R6 复现、遗留与 phase2-later 清单。
4. 审计代理交付的 `audit-b5b-r6.md`,交付后读。

## 分工
- 审计代理写 R6(WP1)的源码;WP3 定位后如果涉及常量折叠或类型推导，也交给审计代理。你不改审计代理写的代码，有问题写进"需要决定"。
- 你负责：全部测试(先红)、WP2 和 WP3 的其余实现、harness 探针、docs/en、编译、部署、性能、原生全量回归，以及提交。

## 约束
- 测试先行：互相不依赖的测试一起写完，完整编译一次跑出全部红;实现完再完整编译一次跑出全部绿。每项都要撤改即失败。
- 部署前在 progress 里写"待部署确认",等 notes 回复后再部署;部署后核对制品 sha 和进程启动时间。
- 本机 BE 用 `$PLAN/drafts-p2/deploy-local-be.sh` 部署，保住 `storage_root_path`;c6-wn0 先 `deploy-c6wn0.sh --dry-run`,远端删除清单为空才执行。
- UT 链接用 `-Wl,--strip-debug`;改了 `be/test/CMakeLists.txt` 之后要重新补上。
- 不 push,不改凭据，不删 docker 容器、镜像、卷，不删本机已有的表。不 `--update-allowlist`。
- 同一个问题修 3 次还不成，就停下来报给需求负责人。
- 长时间的构建和测试放后台跑;等待回复时每 5 分钟读一次 notes,**不要结束回合空等**。

## 完成汇报
写进 progress-b5b 的"完成"条目，是二期的总汇报，内容包括:
- 5b 各提交;
- 门禁结果表：视图固化、harness 四组、ansi-probe、14 格性能、fe-core/BE/test/sql 原生回归、Trino 一条;
- 已知边界(施工说明 §5);
- phase2-later 清单;
- 范围外发现。

## 进度汇报(文件通道)
按 `$PLAN/drafts-p2/CHANNEL.md` 执行。进度写在 `$PLAN/drafts-p2/progress-b5b.md`,意见在 `$PLAN/drafts-p2/notes-b5b.md`。每次写进度之前，先读 notes 的新增条目。
