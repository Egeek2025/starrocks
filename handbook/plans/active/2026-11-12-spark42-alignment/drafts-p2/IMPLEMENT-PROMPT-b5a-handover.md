# 交接 prompt:Spark 方言 ANSI 对齐(二期)第 5a 批，中途接手

你接替上一位实施者，继续 StarRocks Spark 方言"二期 ANSI 对齐"第 5a 批。上一位因为上下文超限停了。全程用中文汇报;代码、命令、文件名保持原文。

## 工作位置
- 工作树:`/home/app/workspaces/starrocks/sr-worktrees/port41`
- 分支:`feature/spark-sql-dialect-4.1`
- 资料目录:`handbook/plans/active/2026-11-12-spark42-alignment/`,下文记作 `$PLAN`
- 构建在容器 `sr-port41-be-build` 里进行，做法见 progress-b5a 里前任的记录。
- `docs/zh`、`docs/ja`、`handbook/` 下别人的改动，以及未跟踪的 `BE/`,不要改，也不要提交。

## 先读(按顺序)
1. `$PLAN/drafts-p2/IMPLEMENT-PROMPT-b5a.md`:约束。提交拆分以第 3 项为准。
2. `$PLAN/drafts-p2/move-5a-README.md`:总览、对齐记录、调整后的提交拆分。
3. `$PLAN/drafts-p2/notes-b5a.md` 的 N6 到 N11:需求负责人的最新指令。**N11 是当前的执行顺序。**
4. `$PLAN/drafts-p2/progress-b5a.md`:前任的进度，最后一条是 01:16。
5. `$PLAN/drafts-p2/audit-b5a-hooks.md` §2(WP2 BE)和 `audit-b5a-conjuncts.md`(WP4)。

## 当前状态(需求负责人 02:16 核对)
- 已提交:
  - `2507953ccfb`:提交 1,搬家加简单钩子;
  - `104656babc1`:提交 3,FE 钩子。
- 工作树里还没提交的有两组，**互不重叠，各自提交**:
  - **WP2(BE 钩子)**:`be/src/exprs/{CMakeLists.txt, agg/array_agg.h, array_element_expr.cpp, case_expr.cpp, compound_predicate.cpp, condition_expr.cpp, expr.cpp, spark_dialect_hooks.h}`,新文件 `spark_array_access.cpp`、`spark_dialect_hooks.cpp`、`spark_lazy_eval.cpp`;测试 `be/test/CMakeLists.txt`、新文件 `be/test/exprs/spark_array_access_test.cpp`。
    - 前任最后在修 `spark_array_access_test.cpp` 的编译错误:`evaluate_checked` 取 status、嵌套 optional 用显式类型、补 `base_aggregate_test.h`、string 转换。修完后正在重编 BE。BE 能不能编过，请先确认。
  - **WP4(解法 A)**:`fe/.../spark/SparkDialectHooks.java`、`SparkRaisingFunctions.java`、`sql/plan/PlanFragmentBuilder.java`,新文件 `spark/plan/SparkConjunctGrouping.java`,测试 `SparkAnsiConjunctGroupingTest.java`。还没编译。

## 接下来做什么
按 notes-b5a 的 N11 顺序执行:
1. WP2:编译，跑 §2.5 的过滤器，加 `SparkArrayAccessTest.*`;按 §2.6 做撤改即失败的验证;提交 BE。
2. WP4:编译，跑测试，做撤改验证，作为提交 4。
3. 写 VALUES 探针，作为提交 5。
4. 部署本机和 c6-wn0,先 `--dry-run`。
5. 跑 harness 四组，只允许"误报错转为与 Spark 一致"这一类变化，逐条列出;再跑外表 SQL、B3b 原生核对、14 格。
6. 按 N10 修 `BusinessUdfAliasTest`,单独提交。
7. 在 progress-b5a 写"完成"。

## 文件通道
按 `$PLAN/drafts-p2/CHANNEL.md`:进度写进 `progress-b5a.md`,意见在 `notes-b5a.md`。等待期间每 5 分钟读一次 notes,不要结束回合空等。同一个问题修 3 次还不成，就停下来回报。
