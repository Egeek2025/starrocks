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
