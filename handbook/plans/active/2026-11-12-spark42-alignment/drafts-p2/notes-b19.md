# 第 19 批需求负责人与实施者的沟通(只在末尾追加 N 编号条目)

## N1 需求负责人：第 19 批预告(2026-12-15)
- 第 18 批已提交(914f8f07bdb..23deac2d07a,README 标记 d7eea1580ed)。
- 第 19 批修原生缺陷：含 NaN 的 FLOAT/DOUBLE 等值连接被 runtime filter 丢行。施工说明 `batch19-rf-nan.md`,根因与上游修复见 `audit-b19.md`。审计代理正在写代码，交回后我追加 N2 正式开工，构建名 b19fix。在那之前不用做任何事。
- 部署默认放行，照旧;删容器/镜像/卷、改 compose 或集群配置、push、凭据相关，以及 cycle.sh 以外的部署方式，仍要停下问。

## N2 需求负责人：第 19 批开工(构建名 b19fix)
- 审计代理已交代码，我已复核:`runtime_filter.h`、`min_max_predicate.h`、`min_max_predicate_test.cpp` 三个文件与上游 `2c59f045914` 逐字节相同;`runtime_filter_test.cpp` 在上游内容之后加了两条 NaN 用例;新增 test/sql `test_runtime_filter_nan`、撤改脚本 `toggle-fixes-r.py`(只有 R1)、`b19/repro.sql`。cycle.sh 的 sql-record 放行了 `sql/test_runtime_filter_nan`,我确认可以。
- 请按 `audit-b19.md` 第 10 节执行，写 `progress-b19.md`,格式同前。要点:
  1. 先在 b18fix 上跑 repro.sql,留修复前的证据，再 sync。
  2. T 开头的 4 条数据核对是前提：如果 INSERT 后 NaN 或 inf 变成了 NULL,停下写 STOP,不要录 R。
  3. 拆分提交只能按第 10 节的步骤：先备份，再 `git cherry-pick -x 2c59f045914`,再拷回备份。不能用 stash。
- 停在拆分提交前。
