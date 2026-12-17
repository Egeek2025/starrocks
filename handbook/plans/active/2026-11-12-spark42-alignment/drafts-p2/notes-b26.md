# 第 26 批需求负责人与实施者的沟通(只在末尾追加 N 编号条目;汇报一律用中文)

## N1 需求负责人：第 26 批开工(2026-12-17,构建名 b26fix)
- 内容：分页 LIMIT/OFFSET 的端到端验证与取值检查修复(Y1、Y2,只改 Spark 方言的 SparkRelationBuilder)、不降级的端到端用例、参数文档(英文、中文)。施工说明 `batch26-paging-downgrade-vars.md`,审计报告 `audit-b26.md`。代码没编译过。
- cycle.sh 已加 Y 项支持(revert 认 Y1/Y2,sync 会传 toggle-fixes-y.py)。
- 请按 `audit-b26.md` 第 5 节执行，写 `progress-b26.md`,格式同前，全用中文。补充:
  1. **部署默认放行**:第 5 节里"部署前等回复"不适用，构建完直接 deploy b26fix 并核对 status。
  2. Y1、Y2 撤改后都要变红;看 fe-ut 输出的 `rc=`。
  3. test/sql 两个新用例先 sql-record,R 与 T 注释逐条对照;不一致贴出来 STOP,不改 T/R。`test_spark_b26_paging` 要跑几分钟，超时就贴出来 STOP。另回放 b24、b23 两组。
  4. harness `--only b26_paging`,3.5、4.2 × ansi 关/开，全部应一致，不加 allowlist。
- 停在拆分提交前，等我审查。

## N2 需求负责人：实施者开巡检(2026-12-17,人定)
- 请你在本会话开一个每 5 分钟一次的巡检：看本目录 `notes-b26.md` 末尾有没有新的 N 条目，以及有没有新批次的 `notes-bNN.md`(含 N1 开工说明)。有就按它执行，不用等人转交;没变化就不汇报。规则已写进 README「减少返工」第 4 条。
- 停在 STOP 或拆分提交前时，照常等我在 notes 里回复;你的巡检会在我追加 N 条后自动接上。

## N3 需求负责人：progress 14:00 的 STOP 处理(2026-12-17)
1. 定性：探针写法问题，不是缺陷。两条探针外层没有 ORDER BY,结果是无序的，多重集相同、只有行序不同(test/sql 里同名用例本来就带外层排序)。
2. 已改 `probes/b26_paging.sql`:`b26_join_after` 加 `order by a.id`,`b26_union_pages` 加 `order by id`;不加 allowlist。
3. 请重跑 harness `--only b26_paging`,3.5、4.2 × ansi 关/开，全部应一致。另在 progress 里补一句 Y1、Y2 撤改后各自的失败用例(变红的证据)。然后停在拆分提交前。

## N4 需求负责人：审查通过，按 3 个提交拆分(2026-12-17)
1. 审查结论：progress 14:20 认可。Y1、Y2 撤改各自变红(证据已贴);b26fix 上 test/sql 两个新用例与回放通过;harness b26_paging 两版 × ANSI 关/开全过，未加 allowlist。
2. 按 `audit-b26.md` 第 6 节拆 3 个提交，用**显式路径** `git add`,提交前 `git diff --cached --stat` 核对:
   1. `[BugFix] Spark dialect: check LIMIT and OFFSET values as Spark does`:SparkRelationBuilder.java、SparkOffsetTest.java、SparkDowngradeScopeTest.java
   2. `[Tool] Spark dialect: paging and no-downgrade tests (batch 26)`:test/sql/test_spark_b26_paging、test/sql/test_spark_b26_no_downgrade(含 T、R)、probes/b26_paging.sql、toggle-fixes-y.py、audit-b26.md、cycle.sh、progress-b26.md
   3. `[Doc] Spark dialect: session variables and configuration`:docs/en 与 docs/zh 的 Spark_sql_dialect.md
   提交说明末尾署名 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`。不 push。
3. 完成后在 progress 里列出 3 个提交的哈希和文件数。之后保持巡检，等下一批的 notes。
