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
