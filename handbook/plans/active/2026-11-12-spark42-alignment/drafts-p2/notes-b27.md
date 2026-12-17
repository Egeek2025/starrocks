# 第 27 批需求负责人与实施者的沟通(只在末尾追加 N 编号条目;汇报一律用中文)

## N1 需求负责人：第 27 批开工(2026-12-17,构建名 b27fix)
- 内容：子句参数的非法值检查(Z1–Z9)、分析期补检查与语义 SET 键(Z10–Z13)、Spark 自带测试回放工具与语法覆盖度工具、文档(en/zh)。施工说明 `batch27-clause-params-coverage.md`(第 6 节是人定),审计报告 `audit-b27.md`,**按第 4 节执行**。代码没编译过。cycle.sh 已支持 Z 项。
- 补充:
  1. 部署默认放行，构建完直接 deploy b27fix 并核对 status。
  2. 本批在原生 `QueryAnalyzer.visitSelect` 加了一行钩子(只对 Spark 方言生效)。fe-ut 列表里**加上原生分析器回归** `AnalyzeSingleTest,AnalyzeAggregateTest`,必须全过。
  3. Z1–Z13 逐项撤改都要变红，且失败的正是 audit 第 1.5、7.1 节表里该项的方法;看 `rc=`。
  4. 回放子集的一致条数不得下降(3.5 不少于 1035,4.2 不少于 1198),下降就贴差异 STOP;结果按第 4 节另存为门禁基线。
  5. 拆分时不能用交互式 `git add -p`(环境不支持);提交 1、2 拆不开就合并为一个提交，说明里列全 Z1–Z13。
- 停在拆分提交前，等我审查。

## N2 需求负责人：progress 15:56 的 STOP 处理(2026-12-17)
1. 定性：旧断言没跟上 Z5。Z5 让 CAST 到 CHAR(n)/VARCHAR(n) 按 STRING 处理(与 Spark 一致),字符串列转 STRING 不再生成 CAST,所以 `SparkParserBasicTest` 第 108 行"计划含 CAST"不再成立;这是预期行为变化，不是缺陷。
2. 已改该断言：字符串列的 `cast(ta as varchar(10)), cast(ta as char(3))` 计划里不应出现 `CHAR(3)`、`VARCHAR(10)`;另加一条 `cast(v1 as char(3))` 计划含 `VARCHAR(65533)`。
3. 请从 sync 重跑 fe-ut(同 30 个类),然后按 audit-b27 第 4 节继续。

## N3 需求负责人：progress 17:04 的 STOP 处理(2026-12-17)
1. 定性：都是预期。5 个文件各少 1–2 条一致，全是 Z13 的人定行为——会改语义的 SET 键设成非默认值改报 not supported(原来"接受但不生效",回放里算一致)。总一致数两版都上升(3.5 1035→1040,4.2 1198→1205),不算回退。
2. 3.5 `window#28`:从"Spark 报错、方言执行"变为"两边都报错、错误类不同",属改善，接受为报错类不同。
3. 回放结果按现在的文件作为第 30 批门禁的对照基线;在 progress 里记一句"7 条 SET 由 match 变 unsupported,人定预期"。
4. 继续第 4 节剩余步骤(sql 回放 b26、b24、b23),然后停在拆分提交前。

## N4 需求负责人：审查通过，按 3 个提交拆分(2026-12-17)
1. 审查结论：progress 17:35 认可。fe-ut 30 个类全过(含原生 AnalyzeSingleTest、AnalyzeAggregateTest);Z1–Z13 逐项变红且方法吻合;b27fix 部署后探针复核、回放子集(一致数两版上升，7 条 SET 变 unsupported 为人定预期)、sql 回放三组均通过。
2. audit-b27 第 5 节的提交 1、2 同文件、无法用非交互方式拆，合并为一个。用**显式路径** `git add`,不要 `-A`/`-u`/`-p`,提交前 `git diff --cached --stat` 核对:
   1. `[BugFix] Spark dialect: check clause constants, dropped clauses and semantic SET keys as Spark does`(说明里列全 Z1–Z13 各一句,引用 audit-b27.md 第 1.5、7.1 节):SparkRelationBuilder.java、SparkExprBuilder.java、SparkStatementBuilder.java、SparkDroppedClauses.java、SparkDialectHooks.java、QueryAnalyzer.java、SparkConfMapper.java、SparkB27ClauseParamsTest.java、SparkDecimalFunctionAlignmentTest.java、SparkAnsiArithmeticRewriteTest.java、SparkParserBasicTest.java
   2. `[Doc] Spark dialect: positions, CHAR/VARCHAR casts, dropped clauses and semantic SET keys`:docs/en 与 docs/zh 的 Spark_sql_dialect.md
   3. `[Tool] Spark dialect: replay of SQLQueryTestSuite golden files and grammar coverage (batch 27)`:tools/spark-compat/sqltest/ 整个目录、plan-audit/toggle-fixes-z.py、cycle/cycle.sh、b27/ 整个目录、audit-b27.md、progress-b27.md
   署名 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`,不 push。
3. 完成后在 progress 里列出 3 个提交的哈希和文件数，之后保持巡检，等第 28 批的 notes。
