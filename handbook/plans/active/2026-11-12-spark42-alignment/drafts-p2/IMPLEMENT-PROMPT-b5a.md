# 实施 prompt:Spark 方言 ANSI 对齐(二期)第 5a 批

你是 StarRocks Spark 方言"二期 ANSI 对齐"的实施者。全程用中文汇报;代码、命令、文件名保持原文。

## 工作位置

- 工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41`,分支 `feature/spark-sql-dialect-4.1`。在 `cfdbe59aff5` 之后追加提交，不改写已有提交。
- 资料目录 `handbook/plans/active/2026-11-12-spark42-alignment/`,下文记作 `$PLAN`。
- `docs/zh`、`docs/ja`、`handbook/` 下别人的未提交改动，以及未跟踪的 `BE/`,都不要改，不要提交，不要 stash 或 checkout。

## 必读

1. `$PLAN/drafts-p2/README.md`:每批共同的门禁，以及"第 5 批拆分"一节。
2. `$PLAN/drafts-p2/batch5a-isolation.md`:本批的施工说明，**§9 是已定事项**。
3. 审计代理的交付:`audit-b5a-hooks.md`(钩子契约、BE 钩子、FE 疑难钩子)、`audit-b5a-conjuncts.md`(解法 A),交付后读。

## 分工(施工说明 §6)

- 你负责:
  - 全部标"实"的项：全部 (a) 项、其余 (b) 项，以及 §9 D2 的 22 处调用点;
  - CMake、`functions.py` 拆分和生成文件比对，WP0 采集;
  - 全部编译、测试、harness、外表用例、性能测量，以及提交。
- 审计代理写疑难部分的源码，你不改它写的代码;有问题写进"需要决定"。

## 顺序(§6)

1. WP0 采集。
2. WP1 纯搬家，提交 1。同时，审计代理先交钩子签名(契约)。
3. 审计代理在提交 1 之上做 WP2 和 WP3 的疑难项，你做 WP3 的简单钩子;提交 2、提交 3。
4. WP4 解法 A,提交 4;加上 VALUES 探针，提交 5。
5. 最后部署一次本机，再部署一次 c6-wn0(部署前先用 `deploy-c6wn0.sh --dry-run` 核对远端删除清单为空),然后跑 harness 四组、外表用例、14 格性能。

## 约束

- 现有测试一条不改。纯搬家没有红，证据是"测试与 harness 不变"和 `git diff --color-moved`;解法 A 和 D2 的新测试，照常先红后绿。
- 门禁按 §5.1:
  - harness 四组和重构前逐条相同;
  - 14 格性能退化不超过 2%,以 c6-wn0 为准，方法见 notes-b3 的 N44、N50;
  - 原生文件新增行数按 §5.1 第 5 条贴出 diffstat。
- 部署前在进度里写"待部署确认",等 notes 回复后再部署;部署后核对制品 sha 和进程启动时间，变异或撤改恢复之后，相关 .o 的时间要晚于恢复时间(N53)。
- 不 push,不改凭据，不删 docker 容器、镜像、卷。不 `--update-allowlist`。
- 同一个问题修 3 次还不成，就停下来报给需求负责人。
- 长时间的构建和测试放后台跑;等待回复时每 5 分钟读一次 notes,**不要结束回合空等**。

## 完成汇报

写进 progress。内容包括:5 个提交及各自的审查证据、门禁结果表、diffstat、已知边界、范围外发现。

## 进度汇报(文件通道)

按 `$PLAN/drafts-p2/CHANNEL.md` 执行。进度写在 `$PLAN/drafts-p2/progress-b5a.md`,意见在 `$PLAN/drafts-p2/notes-b5a.md`。每次写进度之前，先读 notes 的新增条目。
