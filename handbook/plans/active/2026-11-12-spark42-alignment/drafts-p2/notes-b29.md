# 第 29 批需求负责人与实施者的沟通(只在末尾追加 N 编号条目;汇报一律用中文)

## N1 需求负责人：第 29 批开工(2026-12-17,构建名 b29fix)
- 内容:Spark 方言日期模式按 Spark 默认(3.5 EXCEPTION、4.2 CORRECTED)以 DateTimeFormatter 规则解析与格式化(新 BE 实现 `spark_datetime_formatter`,LEGACY 与原生不动);一参 `unix_timestamp(string)` 按策略;harness 的 SR 侧按每个策略各跑一次。施工说明 `batch29-datetime-patterns.md`(第 4 节人定),审计报告 `audit-b29.md`,**按第 7 节、再接第 10.4 节执行**。代码已由需求负责人移到 port41(文档冲突已手工合并),**FE、BE 都没编译过**。cycle.sh 已支持 DT 项:FE 项用 `revert`,BE 项(DT2–DT4 及 DT5 的 BE 部分)用 `revert-be`。
- 补充:
  1. 本批有 BE 改动：先 be-ut(gtest `SparkDateTimeFormatterTest*` 等按第 7 节),再 fe-ut;部署默认放行。
  2. DT1–DT6 逐项撤改都要变红，失败方法与 audit 一致;看 `rc=`。
  3. test/sql 新用例 sql-record,R 与 T 注释逐条对照;另回放 b28、b27、b26、b24 四组(日期默认策略变了，旧用例如有变化贴出来 STOP)。
  4. harness:先跑 `test_allowlist.py` 单测;按 10.4 先跑四组全量只看结果(LEGACY 结果必须与 b28fix 相同),再 `--prune-allowlist --update-allowlist` 重整，**删掉的键数、新增行、漂移条目全部贴出来停下等我**,不要自己写 reason。
  5. 回放子集一致条数不得低于 b28fix(3.5 1065、4.2 1233);日期相关文件若下降，贴差异 STOP。
- 停在拆分提交前，等我审查。
