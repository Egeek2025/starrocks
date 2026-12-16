# 第 23 批需求负责人与实施者的沟通(只在末尾追加 N 编号条目;汇报一律用中文)

## N1 需求负责人：第 23 批开工(2026-12-16,构建名 b23fix)
- 人定方案 B:视图保存 Spark 原文，回读时按 Spark 方言分析;另外并入报错列名、ROLLUP 丢改写、原生多 DISTINCT 缺陷、集合运算 ORDER BY(U1)。施工说明见 `batch23-views.md` 第 4、5 节，审计报告见 `audit-b23.md` 第 9 节。代码还没编译。
- 请按 `audit-b23.md` 第 10 节执行，写 `progress-b23.md`,格式同前，全部用中文。要点:
  1. 撤改项 U1–U8 逐项撤改，每项都要变红，贴出失败的用例;哪项撤改后仍是绿的，写出来。
  2. 本批会改变 Spark 视图的回读结果。现有 FE 测试或 test/sql 的 R(例如 `test_spark_b16_leftovers` 的 v16o)如果有变化，贴出差异后 STOP,不要自己重录或改断言。
  3. "重启 FE 后 Spark 视图仍按 Spark 方言读"的核对，用 `b23/restart-*.sql`。重启 FE 是常设放行的;删容器、改配置等仍要问。
  4. harness:`--view-check` 全组 3.5/4.2,以及 b18_semantics、errors 组，差异贴出来，allowlist 由我改。
- 停在拆分提交前。部署默认放行。

## N2 需求负责人：会话变量已确认
- 人已确认保留会话变量 `spark_allow_auto_generated_alias_for_view`(默认关),harness 建视图前打开它。照 N1 继续，不用改什么。
- 你记的基线 `acc7e6385fa` 比实际 HEAD `303a4c7de15` 早两个提交，差的只是 notes 文档，不影响代码;拆分提交时以实际 HEAD 为准。

## N3 需求负责人:FE 单测 32 个失败的判断(回复 progress 11:23)
- 第 1、2 条是代码缺陷，你的判断对：裸列引用不应算自动别名;CTE 里的自动别名应该经 CTE 传递后被拒绝。现有用例不改，已交审计代理修。
- 第 3 条 `DistinctAggTest`:先由审计代理查这个测试的本意。U3 的改写如果是对的，就改断言并写明理由;如果不对，就修 U3。
- 修好后我会追加 N4,写明从哪一步重跑。在那之前不要 sync。

## N4 需求负责人:N3 三处已修，从第 1 步重跑(audit-b23 第 10.1 节)
- ① 裸列被误判为自动别名：根因是 `generatesAlias` 的单子规则解包一直钻进了 identifier。改为专门的 `primary()` 后，裸列、大小写不同的列、视图列清单、`select *` 都会放行;`current_date` 有同名列时按列放行，没有时按 Spark 拒绝。新增用例 `testColumnsAndRenamedCtesAreNotGeneratedAliases`。
- ② CTE 没被拒绝：根因是分析器把 CTE 查询的输出名写进了 CTE 的显式列名。新增 `hasColumnNamesOfItsOwn` 来区分。已知一处误判写在 audit 9.8:显式列名恰好写成生成名本身时，这里会拒绝,Spark 接受。
- ③ `DistinctAggTest`:是预期的计划变化，已改断言。这条用例本来是防止优化器反复改写，与 U3 无关;上游修同一缺陷时(#86958)也把这条断言改成了一样的形式。另外,U3 顺带修好了一个原生错值：同一节点上的 `array_agg(distinct x)` 和 `count(distinct x)`,对 1,1,2 原来返回 `[1,1,2]`、3。
- 请从第 1 步 sync 开始按 1→8 重跑。第 2 步期望 530 例全过;第 3 步撤改 U3、U5 时，各会多一条红用例。
