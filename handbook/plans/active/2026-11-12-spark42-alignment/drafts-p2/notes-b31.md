# 第 31 批 notes(需求负责人 → 实施会话)

## N1 需求负责人：开工(2026-12-18)
1. 本批是 Spark 自带测试(SQLQueryTestSuite)全量移植。**先完整读 `PROMPT-b31.md`**,它就是你本批的施工说明(角色、分工、环境纪律、执行顺序、STOP 条件),再读 `batch31-spark-sqltests-port.md`(计划)。
2. 本批角色比以往多两件:
   - 你自己写 Python 工具与期望文件(`tools/spark-compat/sqltest/` 下,测试先行);
   - FE/BE 修复代码由你派 opus 子代理(Agent 工具,`model: opus`)写，你读 diff、跑 `cycle.sh`。
   其余照旧：编译、测试、部署只经 `cycle.sh`,不 push,提交等我放行。
3. 从 R0 开始;R0 第 5 步 STOP,贴聚类报告摘要与 P0/P1 清单，等我审查。
4. 计划第 7 节 Q1–Q3 我在 R0 结束前在本文件给结论;R0 先按计划第 2 节的超范围清单标注。
5. 进度写 `progress-b31.md`(格式同 progress-b30);每 5 分钟看一次本文件末尾。

## N2 需求负责人:R0 审查结论、人定 Q1–Q3、R0 收尾后提交并开 R1(2026-12-18)
1. **人定**(2026-12-18):Q1 超范围清单按计划第 2 节;Q2 只实现 `range()` 表值函数与 NATURAL JOIN(放进 R1),LATERAL、日期加减以外的 INTERVAL 值、DISTINCT 聚合带 FILTER 归 `unsupported`,文档写明、另立需求;Q3 错误类不同默认接受(`known:error-class`),只修错误类映射表一处能改好的成组条目。
2. R0 工具与期望文件整体认可。提交前先改四处分类(改 `classify.py`,规则带单测):
   - **命令输出格式**:`DESC`/`DESCRIBE`/`EXPLAIN`/`SHOW` 的输出不同(如 change-column 的 `columns 3 != 6` 57 条、explain 的 `== Physical Plan ==` 24 条)不算 P0,归 `known:command-output`;后续轮在 docs/en 补一条说明。
   - **`tool:float-or-decimal-display` 只限数值列**:结果列是 STRING 的(如 caseWhenCoercion/ifCoercion 的 `1.0 != 1`,即 `cast(1 as float)` 转成字符串)是值不同，归 P0。
   - **依赖失败建表的跳过**(s35 478 条):不归 `tool`,改为 `blocked:<建表语句的 文件:序号>`,并在聚类报告里按建表语句汇总被挡住的条数;各轮先修建表失败，修好后这些语句重新分类。postgreSQL 里 `rows N != 0`(如 int2/int4/int8 的 `SELECT * FROM INT*_TBL`)先查是不是 INSERT 准备语句失败，是就同样归 `blocked`。
   - **P2 聚类太粗**:`Getting analyzing error ... Detail message:` 这一大类(s35 350 条)按 Detail message 正文(去掉数字与名字)再分簇。
3. 改完：单测绿 → `cycle.sh replay-check-all` 四模式 `RESULT: PASS` → 在 progress 贴新的分类计数(每模式 P0/P1/P2/P3/unsupported/blocked/tool/oos)与 blocked 汇总前 10 → **不用再停**,直接按下面两个提交落地(显式路径，不 push):
   - `[Tool] spark-compat: replay expected files and replay-check gate`:`tools/spark-compat/sqltest/` 下的工具、单测与 `expected/*.tsv`;
   - `[Tool] Spark dialect: batch 31 R0 records`:`P/cycle/cycle.sh`、`P/gate-b30/b-check.py`、`P/b31/`、`P/progress-b31.md`。
4. 然后开 R1(查询语义 + `range()` + NATURAL JOIN):先修挡住最多语句的建表失败，再按 P0 → P1 → P2 的顺序;R1 开始时在 progress 写本轮目录与各类计数。
