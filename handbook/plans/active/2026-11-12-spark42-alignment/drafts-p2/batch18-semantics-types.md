# 第 18 批施工说明：计算语义与结果类型对齐(第 17 批盘点的 M、S 两组)

需求负责人 2026-12-15 写。基线 HEAD `a6863bd9be3`,集群当前部署 b16fix2。构建名 `b18fix`(stage 里没有同名目录;重建时用 `b18fix2`、`b18fix3`……)。

## 0 已定事项

- 人原话:"先做语义差异和类型问题"。即第 17 批 `audit-b17.md` 第 4.2、4.3 节的计算语义组和类型组;视图打印器一组
  (V1–V8)排在之后的批次。
- M5(`CAST(DATE/TIMESTAMP AS DOUBLE)` 静默错值)审计归在计算语义组，需求负责人一并纳入本批。
- 期望值以 `research/evidence-b17/` 的 Spark 3.5.2 / 4.2.0 实测为准(matrix-3.5、matrix-4.2、strict-3.5、strict-4.2);
  探针在 `tools/spark-compat/diff/probes/matrix_edges.sql` 和现有各组。需要补探针时在本机用 run.py 的 `--spark-only` 实测。
- 文档：英文 `docs/en/sql-reference/Spark_sql_dialect.md` 跟着改;中、日文发版时补。

## 1 范围(编号沿用 audit-b17)

### 1.1 计算语义
- **M1** `NaN = NaN` 在 Spark 为 true(Spark 规定 NaN 等于 NaN,且大于其他所有值)。核对 `=`、`<=>`、`!=`、`<`、`>`、
  `IN`、`ORDER BY`、`GROUP BY`、`DISTINCT`、`JOIN` 键、`min/max` 里的 NaN,与 Spark 对齐;要动的范围由审计实测后确定，并写明
  哪些已经一致。第 16 批 `map(...)[k]` 的 NaN 查找(audit-b16 第 7 节)随本条一起修。
- **M2** `greatest(NaN, 0)` 在 Spark 为 NaN(NaN 最大);`least` 两边已一致。
- **M4** Spark 拒绝、SR 接受的类型:`abs(DATE/TIMESTAMP/BOOLEAN)`、BOOLEAN 的一元负号与 `+ - * / %`,分析期按 Spark 的
  错误类与文案报错(参考 `errors` 组里 pmod 的做法)。
- **M5** `CAST(DATE AS DOUBLE)` 在 Spark 为 NULL,`CAST(TIMESTAMP AS DOUBLE)` 为纪元秒(会话时区);同类的 DATE/TIMESTAMP
  转 FLOAT、DECIMAL、整数也要实测核对(Spark 3.5 与 4.2、LEGACY 与 ANSI 可能不同)。
- **S4** `least(-0.0, 0.0)` 丢负零(Spark 取第一个参数);同时核对 `greatest`。
- **S5** 字符串列的一元负号 `-('0')` 丢负零(第 16 批只改了浮点列;字符串先转 DOUBLE 的路径仍走乘法)。
- **S6** `percentile_cont` 插值结果丢负零。

### 1.2 结果类型
- **M3/S1** FLOAT 的一元负号、`+`、`-`、`*`(以及 `/`、`%` 实测后决定)结果是 DOUBLE,Spark 保持 FLOAT。
- **S2** 常量 `CAST('0' AS BIGINT)` 参与运算折叠成 INT。
- **S7** `year/month/day/hour/minute/second/dayofweek/...` 与 `extract` 结果类型:Spark 是 INT。
- **S8** `row_number/rank/dense_rank` 等排名函数:Spark 是 INT(`ntile` 等其余窗口函数一并核对)。
- **S9** `grouping(...)`:Spark 是 TINYINT;`grouping_id` 一并核对。
- **S10** `size(null)` 常量折叠后的类型:Spark 是 INT。
- 改结果类型可能影响下游：视图列类型、CTAS 建表类型、溢出行为、计划文本。审计要列出影响面，并按 Spark 的溢出规则核对
  (例如排名函数改成 INT 后的上限)。

### 1.3 工具与登记
- 工具误报改 harness:**M7**(SparkDiff 用 `LocalDate`,公元前年份)、**S11**(严格映射里 SR 的 NULL 列不当类型差异)、
  **V10**(DOUBLE 求和顺序不定，数值列按类型比较)。
- **M6**(DATE 越界)记为已知差异;**M8**(Spark 4.2 对 DECIMAL(38,0) 极值取负、取绝对值报溢出)按需求负责人推荐不跟随
  Spark 4.2,记为已知差异：审计先查 Spark 源码确认是不是 Spark 自身的问题，在报告里写明。
- 本批做完后,matrix_edges 剩下的差异由需求负责人登记进 allowlist,并把它从 `OPT_IN_GROUPS` 里拿掉，变成默认组。
- 顺带处理 allowlist 里两条过期条目 `v42_natural_join_*`(b16fix2 上 SR 的报错文本变短了):由需求负责人在 harness 后更新。

## 2 测试与运行

- 先写测试、撤改后必须变红：FE 单测、BE gtest(若改 BE)、test/sql 新建 `test_spark_b18_semantics`(R 由实施者跑出)。
- harness:`matrix_edges`(普通、`--strict`)、`--view-check` 全组各跑一次(3.5、4.2);回归组按审计清单。
- 撤改 `toggle-fixes-q.py`(Q1 起)。

## 3 分工与顺序

- 审计代理：读本说明、audit-b17 与 evidence-b17,写代码、测试、T 文件、toggle、文档，写 `audit-b18.md`(第 10 节为实施者清单，
  构建名 b18fix)。不编译、不提交。
- 实施者：按 audit-b18 第 10 节跑 cycle.sh,写 `progress-b18.md`;部署默认放行。harness 由实施者在 hpdev 跑(含新的
  `--strict`、`--view-check`;探针要先 `hpd.sh sync`)。
- 需求负责人：审查、补 allowlist、放行拆分提交。
