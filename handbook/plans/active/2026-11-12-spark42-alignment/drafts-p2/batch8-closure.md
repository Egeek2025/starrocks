# 第 8 批施工说明：收尾(视图其余隐式类型、D4 报错、TPC-DS run5、准确性方案 A)

需求负责人 2026-11-19,基线 HEAD `16fc90a9d73`(hpdev 集群上部署的 f1fix 就是它)。

## 0 已定事项(人原话:"按推荐",2026-11-19)
- **D4 改为报错**:Spark 会话里，下面三种情况不再静默改用原生分析，而是报错:
  - 同步物化视图(`CREATE MATERIALIZED VIEW ... ` 不带 REFRESH,即 rollup 形式);
  - `refresh_mode = incremental`;
  - Spark 解析不了的物化视图查询。
  
  错误消息要写明原因和改法(例如"切到 `sql_dialect='starrocks'` 再建")。原生会话不变。
- **D3 保持现状**:Spark 物化视图的 `SHOW CREATE` 显示存下的 StarRocks SQL。docs/en 写明这一点。
- **D5 不修**:`select distinct typeof(count(*))` 的报错登记为已知差异，写进 docs/en 的已知差异表。
- **准确性**:先做方案 A(按会话变量换执行计划做差分，见 `accuracy/plan-options.md` 第 1 节),再做 B;C 单独立项，不在二期。
- **push**:本批跑完后再问人。

## 1 规则
### R1 视图里其余隐式 CAST 承载的 Spark 类型(第 7 批审计第 9 节登记的后续项)
- **问题**:Spark 重写用 `castTo` 产生的隐式 CAST 承载了 Spark 类型，但写进视图 SQL 时这些 CAST 会丢，重新分析得到原生类型。已知的有 `%`、`pmod` 的 DECIMAL128 加宽，`ceil`/`floor` 以及 rectify 定型的返回类型。
- **要求**:
  - 审计代理把 Spark 重写里所有"类型只由隐式 CAST 或 rectify 承载"的形状逐个列出，写进报告，附代码位置;
  - 每个形状在视图里的类型和值都要与 Spark 一致。期望值见 `b8/spark-expected.md`,是需求负责人实测的结果;
  - 修法沿用第 7 批的 `storedCastTo` 或钉类型，由审计代理选，但要说明理由。
- **不改**:原生方言的行为、原生优化器文件(钩子除外，要写理由)。

### R2 D4 报错
- 位置在第 7 批的 `SparkMaterializedViews` 和 MaterializedViewAnalyzer 钩子附近，由审计代理定。
- 三种情况各一个 FE 测试，断言错误类和消息。
- test/sql 加一段。
- docs/en 第 88 行一带改成"会报错"。

### R3 文档
docs/en 需要写明三点:
- D3:`SHOW CREATE` 显示的是什么;
- D5:写进已知差异表;
- R1:所修的形状，以及旧视图要重建。

### R4 TPC-DS run5 和准确性方案 A(需求负责人负责脚本和配置，实施者只执行)
- **run5**:只测 v0 和 v2,v2 换成本批的最终制品。规则同 run4:原生门禁 v2/v0 ≤ 1.02;Spark 两种模式对真 Spark 的不一致为 0。
- **方案 A**:在 v2 上，对 Spark 两种模式和原生各跑 5 个变体(`accuracy/plan-options.md` 第 1 节的表),每个变体的结果都要和基线逐条一致(数值容差同 07-report)。
  - FE 常量折叠这一格只能盯住原生，Spark 的折叠不读这个变量，本批不加开关。
  - 脚本由需求负责人写进 `tpcds/` 的固定入口，实施者只用 `run-all.sh` 执行。

## 2 测试(先写，撤改后必须变红)
- **FE**:R1 每个形状一条视图类型断言(LEGACY 和 ANSI);R2 三条报错断言。
- **test/sql**:新建 `test_spark_b8_closure`,把 `b8/spark-expected.md` 的视图表跑一遍，加上 R2 的三种报错。
- **撤改脚本**:`plan-audit/toggle-fixes-g.py`,用 `cycle.sh revert` 调用。
- **harness**:四组全量，新增的不一致为 0。

## 3 分工与顺序
1. **审计代理**:写 R1–R3 的代码、测试、文档和 `toggle-fixes-g.py`,交付 `audit-b8-closure.md`(最后一节是实施者清单)。不编译、不提交。
2. **需求负责人**:同时写 run5 配置和方案 A 的脚本。
3. **实施者**:清单顺序同第 7 批，为 sync → revert(先红)→ fe-ut 和 be-ut → wide → checkstyle → build g1fix → 待部署确认 → deploy → test/sql → harness → run5 → 方案 A → 拆分提交，不 push。

## 4 验收
- 第 2 节的测试全部先红后绿;
- harness 新增的不一致为 0;
- run5 满足 R4;
- 方案 A 的各变体与基线逐条一致，有不一致的逐条分诊;
- 本批结束后，由需求负责人问人是否 push。
