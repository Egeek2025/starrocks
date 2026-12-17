# 第 28 批需求负责人与实施者的沟通(只在末尾追加 N 编号条目;汇报一律用中文)

## N1 需求负责人：第 28 批开工(2026-12-17,构建名 b28fix)
- 内容:B0(Spark 方言 percentile 的非字面量百分比在 FE 折叠或拒绝，不再交给 BE;此前曾致 BE 段错误)与 B1–B7(bool_or 等全 NULL 组、整数转 BINARY、contains 等参数、split、mod、count()、窗口里的 any_value)。施工说明 `batch28-replay-defects.md`,审计报告 `audit-b28.md`,**按第 5 节执行**。另含发布里程碑的文档(docs/en、docs/zh 的已知差异与中文补齐)与探针 `known_diffs.sql`。代码已由需求负责人从并行 worktree 移到 port41,没编译过;cycle.sh 已支持 B 项(含 B0a 这类名字)。
- 补充:
  1. 部署默认放行。
  2. B0a–B0d、B1–B7 逐项撤改都要变红，且失败方法吻合;看 `rc=`。
  3. **安全**:只在 b28fix 部署并核对制品之后，才可跑 `percentile_cont(pi() / 2)` 这一条(应在 FE 报 VALUE_OUT_OF_RANGE);不要跑其他非字面量百分比写法，原生方言一律不跑。
  4. 回放子集结果另存 `b28/replay/`,一致条数不得低于 b27fix 基线(3.5 1040、4.2 1205),下降就贴差异 STOP。
  5. harness:`--only known_diffs,b28_replay_defects`,3.5、4.2 × ansi 关/开。`nz_nan_mul_zero` 是已知差异(Spark NaN、SR 0.0),用 `--update-allowlist` 补，diff 只应新增该探针的行，reason 写:`NaN * 0 and inf * 0 are 0.0 in StarRocks (the native multiplication returns 0 for a zero operand), NaN in Spark: accepted, documented in Known differences (release milestone, audit-b25.md section 6)`;`b28_replay_defects` 应全部一致，不加 allowlist。补完各再跑一次应全 PASS。
  6. 拆分：按 audit-b28 第 6 节，但提交 1、2 拆不开就合并为一个(不能用 `git add -p`);另加一个提交 `[Doc] Spark dialect: known differences and the Chinese page`:docs/en、docs/zh 两个文件与 `probes/known_diffs.sql`、allowlist.csv。全部用显式路径 `git add`。
- 停在拆分提交前，等我审查。

## N2 需求负责人：progress 18:07 的 STOP 处理(2026-12-17)
1. 定性:(1) 测试写法问题——Spark 方言不支持 `cast(... as largeint)`,查询在到达 B0d 检查前就报错;(2) 既有缺口——不带 OVER 的 `any_value(x)` 在 b28 之前就不支持(语法 `#any_value` 备选没有 visitor)。
2. 已改(审计代理，见 audit-b28 第 2.9 节):B0d 的测试改用本类 `@BeforeAll` 建的 `tb28_wide`(LARGEINT、DECIMAL(50,10) 列);新增 **B8** `visitAny_value`(聚合用原生 any_value),新测试 `testAnyValueAggregateIsParsed`;`IGNORE NULLS` 聚合形式仍报 window only,列已知差异。撤改项现为 B0a–B0d、B1–B8。
3. 请从 sync 重跑 audit-b28 第 5 节全流程(撤改循环含 B8),其余同 N1。

## N3 需求负责人：progress 18:50 的 STOP 处理(2026-12-17)
1. 定性：测试写法问题。T 末尾停在 Spark 方言，sql-tester 收尾在同一会话里建 `t_r_table`(StarRocks 语法)失败，所以没生成 R。
2. 已在 T 末尾补 `set sql_dialect = 'starrocks';` 与 `drop table t28;`(与 b24/b26 一致)。
3. 请重跑 sql-record,然后按 N1 继续(对照 T 注释 → 回放子集 → harness 与 allowlist)。

## N4 需求负责人：审查通过，按 4 个提交拆分(2026-12-17)
1. 审查结论：progress 19:04 认可。fe-ut 239 例全过;B0a–B8 逐项变红且方法吻合;b28fix 上 R 与 T 注释逐条一致(含 `pi()/2` 在 FE 报 VALUE_OUT_OF_RANGE,BE 未崩);回放一致数两版上升(1040→1065、1205→1233),无文件下降;harness 全 PASS,allowlist 只新增 8 行 `nz_nan_mul_zero`。
2. 拆 4 个提交，用**显式路径** `git add`,不要 `-A`/`-u`/`-p`,提交前 `git diff --cached --stat` 核对:
   1. `[BugFix] Spark dialect: percentile percentages, boolean aggregates, binary casts, string predicates, split, mod, count() and any_value as Spark does`(说明里列全 B0a–B0d、B1–B8 各一句，并写明 B0 修的是曾致 BE 段错误的路径):SparkExprBuilder.java、SparkConstantDouble.java、SparkFunctionAlignment.java、SparkFunctionRewriter.java、SparkMathAggFunctions.java、SparkStringFunctions.java、SparkB28ReplayDefectsTest.java
   2. `[UT] SQL test and harness probes for batch 28`:test/sql/test_spark_b28_replay_defects(T 与 R)、probes/b28_replay_defects.sql
   3. `[Doc] Spark dialect: known differences and the Chinese page`:docs/en 与 docs/zh 的 Spark_sql_dialect.md、probes/known_diffs.sql、diff/allowlist.csv
   4. `[Tool] Spark dialect: batch 28 revert items and replay results`:plan-audit/toggle-fixes-b.py、b28/ 整个目录、audit-b28.md、progress-b28.md
   署名 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`,不 push。
3. 完成后在 progress 里列出 4 个提交的哈希和文件数，之后保持巡检，等第 29 批的 notes。
