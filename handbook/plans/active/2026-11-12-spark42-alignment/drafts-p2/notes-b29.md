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

## N2 需求负责人：progress 20:17 的 STOP 处理(2026-12-17)
1. 定性:
   - 第 1 处是 **BE 缺陷**,T 期望正确(本机 Spark 3.5.2 实测这一行 6 个表达式为 `NULL NULL NULL 2024-12-31 NULL 1970-03-01`)。Spark 在 EXCEPTION 下用不宽松的 SimpleDateFormat 复核，会核对时字段;BE 的 `resolve_civil_fields` 不核对 `HH` 与 `a`/`h`/`K` 是否一致，复核过宽(LEGACY 策略本身也因此把这类输入返回 10:00)。新引擎另有同类一处:`'10 11'` 配 `HH hh`。
   - 第 2 处是测试框架行为：sql-tester 不记录以 `select unix_timestamp` 开头的语句结果。
2. 已改(审计代理，见 audit-b29 第 11 节):BE `resolve_civil_fields` 核对时字段(撤改项 **DT7**)、新引擎 `h`/`K` 与时一致(**DT8**),gtest 新增与补充断言;T 三条 `unix_timestamp` 改为 `select cast(unix_timestamp(...) as bigint)`,并加时字段一致性用例;探针加 `b29_hour_conflict`、`b29_hour_agree`。FE 未改。
3. 请按 audit-b29 §11.4 重跑:sync → be-ut → revert-be DT7、DT8(各应 RED)→ **构建名改用 b29fix2**(b29fix 已存在)build/deploy/status → 重录并对照 test_spark_b29_datetime_patterns → 回放 b28、b27、b26、b24 → 回放子集 → 按 §10.4 跑 harness。FE 单测与 DT1、DT5、DT6 不用重跑。其余同 N1。

## N3 需求负责人：剩余步骤改为并行(2026-12-17,人提出)
- 规则见 README「减少返工」第 5 条，从现在还没开始的步骤起执行:
  1. 回放子集若还没跑完，下次起 s35 与 s42a 同时跑，各加 `--db-prefix sqltest_s35` / `--db-prefix sqltest_s42a`(默认前缀相同，同时跑会互删临时库)。
  2. harness §10.4 的"四组全量只看结果"按 ansi 分两轮，每轮 3.5 与 4.2 两路同时跑(后台 `&` 加 `wait`,各写各的日志);不超过两路。
  3. `--prune-allowlist --update-allowlist` 的重整轮次与之后的复跑，**一律串行**(会同时写 allowlist.csv)。
- 其余同 N1、N2。
