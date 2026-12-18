# 第 31 批:Spark 自带测试(SQLQueryTestSuite)全量移植

需求负责人:2026-12-18。发布里程碑第 6 条(人 2026-12-17 定"发布后持续做")。本文是计划;实施提示词见 `PROMPT-b31.md`。

## 0 现状(2026-12-18 评估，实测)

- **以前做到哪**:第 27 批只做了工具(`tools/spark-compat/sqltest/replay.py`、`grammar-coverage/`)和 48 个文件的子集回放(`subset:b27`);
  第 28 批修了子集里抓到的 R1–R11 与约 60 条函数参数检查。**全量一直没跑过，也没有逐条分诊、没有门禁**:现在的门禁只看子集
  一致条数不下降(3.5 1087、4.2 1255)。
- **全量基线**(b30rc1,hpdev 对照容器，`cycle.sh replay <模式> '*'`,每组 2–4 分钟;结果在 `b31-assess/`,jsonl 为 gzip):

| 模式 | 文件 | 语句 | 一致 | 不一致 | 不支持 | 跳过 | 一致/已发送 |
|---|---|---|---|---|---|---|---|
| s35(3.5 非 ANSI) | 241 | 11 180 | 5 957 | 2 146 | 1 907 | 1 170 | 59.5% |
| s42a(4.2 ANSI) | 328 | 17 761 | 7 113 | 3 643 | 5 022 | 1 983 | 45.1% |
| s35a(3.5 ANSI) | 22 | 1 280 | 607 | 144 | 510 | 19 | 48.1% |
| s42(4.2 非 ANSI) | 21 | 1 523 | 702 | 161 | 645 | 15 | 46.6% |

- 四种模式合并、按(文件, 语句)去重后，非一致 10 267 条:超范围 3 585(4.2 新功能与测试 UDF,见第 2 节);范围内 6 682 条:
  **P0 结果不同 336**、**P1 该报错却执行 450**、P2 方言报错而 Spark 有结果 1 343、P3 错误类不同 790、不支持 2 887、跳过 876。
- 范围内 171 个目录，最大的:postgreSQL 909、typeCoercion 699、subquery 532、interval 280、identifier-clause 219、timestampNTZ 194、
  join-lateral 145、datetime-legacy 142、order-by-and-having-on-top-of-aggregate-with-join 142、extract 129、string-functions 109。
- 不支持的大头(3.5 / 4.2):日期加减以外的 INTERVAL 值 310 / 388、`range()` 表值函数 86 / 98、LATERAL 子查询与连接 150 / 192、
  NATURAL JOIN 44 / 200、`INTERVAL '...'` 类型构造 44、DISTINCT 聚合带 FILTER 42、`TRANSFORM` 39、`IDENTIFIER(` 38 / 112。

## 1 目标与"移植完成"的定义

1. **逐条有归属**:范围内每条语句都归入下面一类，写进期望文件，带理由:
   `match` 一致 / `fixed:<批>` 本计划修好 / `known:<文档锚点>` 已知差异(写进 docs/en 已知差异)/ `unsupported:<文档锚点>` 方言不支持
   (文档有说明)/ `tool:<原因>` 回放工具局限 / `open:<编号>` 已确认缺陷、排了期 / `oos:<功能>` 超范围。
2. **有门禁**:`replay.py --check <期望文件>` 对比期望：任何语句变差(一致 → 不一致、换了不一致的种类、新报错)判 FAIL;期望不一致
   却变一致的判 STALE(要求更新期望);黄金文件变了判 DRIFT。四种模式都进 `cycle.sh` 的固定子命令，每批门禁与发布门禁都跑。
3. **静默错值清零**:P0、P1 全部修掉或逐条给出"有意差异"的理由并写进文档;P2、P3、不支持按第 4 节的口径处理。
4. **不复制黄金文件**:Spark 的 `inputs/` 与 `results/` 原样读(hpdev `/usr/local/devstack/sparkcompat/src`),不搬进 test/sql;
   只有修复时为钉住行为另写 FE 单测、test/sql 用例或 harness 探针(第 5 节)。

## 2 范围

- 四种模式都做:s35、s42a 为主，s35a、s42 跟随(文件少，多与主模式同源)。
- **超范围(只归类为 `oos`,不修，不进已知差异)**:`udf/`、`udaf/`、`udtf/`(要 Scala 测试类);4.2 新功能 `pipe-operators`(`|>`)、
  `sql-udf`、`scripting`、`execute-immediate`、`collations*`、`variant*`、`time`(TIME 类型)、`tuplesketch`/`thetasketch`/
  `kllquantiles`/`hll`、`st-functions`、`sql-session-variables`、`cte-recursion`;以及 `nonansi/`、`ansi/` 这类只换配置重跑的副本
  (按它们的主文件归类)。**这份清单需要人确认**(第 7 节 Q1);确认前 R0 先按此标注，可改。
- 范围内的修复只改 Spark 方言专属代码;要改原生 FE/BE 时 STOP,由需求负责人与人定(沿用第 13 批以来的口径)。

## 3 工具改造(R0)

1. **期望文件** `tools/spark-compat/sqltest/expected/<模式>.tsv`:列 = 文件、序号、语句 sha1(前 12 位)、类别、种类(kind)、理由、
   Spark 侧摘要、SR 侧摘要。键用(文件, 语句 sha1),序号只作参考(黄金文件改了序号也能对上)。
2. `replay.py --check <期望>`:输出 PASS / FAIL(变差)/ STALE(变好)/ DRIFT(黄金文件或语句变了)四类与逐条清单，末行
   `RESULT: PASS|FAIL`;`--update-expected` 只追加新出现的语句(类别 `todo`,不得留到提交),`--prune-expected` 删掉黄金文件里
   已不存在的键(串行，同 harness allowlist 的纪律)。
3. **自动预分类**:`classify.py` 按规则批量给建议类别(超范围目录;SR 报错文本里的 `not supported` 归 `unsupported` 并按文本聚类;
   错误类只差映射的归 P3 候选;`rows differ` 只差浮点尾数或时间戳精度的归 `tool` 候选),输出聚类报告(每类数量、样本 3 条),
   人工逐类确认后落盘。**聚类结果只是建议，落盘前逐类过目**。
4. `cycle.sh` 新子命令 `replay-check <模式> [--files ...]`(在对照容器里跑 `--check`,拉回清单),以及四模式并行入口；第 30 批
   门禁脚本 `gate-b30/b-check.py` 改为调用 `--check`(子集计数门禁保留作参考)。
5. 回放工具已知局限先修(见 audit-b27 §2.2 末):Spark 输出里换行字符串拆行;浮点/DECIMAL 显示精度不比较(保持，记为 `tool`)。
6. 测试先行:`--check` 的 PASS/FAIL/STALE/DRIFT 各有单测，样本用 `b31-assess/` 里真实的 jsonl 行。

R0 交付：四种模式的期望文件(范围内全部有类别，没有 `todo`)、聚类报告、`cycle.sh replay-check`,且在 b30rc1 上 `RESULT: PASS`。

## 4 分诊口径

| 类 | 处理 |
|---|---|
| P0 结果不同 | 逐条复现(本机 Spark 3.5/4.2 + 对照容器),修;确属有意差异的写进 docs/en 已知差异 |
| P1 该报错却执行 | 修(加 Spark 的检查，报 Spark 的错误类);批量同类(函数参数类型检查)按函数成组修 |
| P2 方言报错，Spark 有结果 | 先按原因聚类：缺函数/缺语法 → 评估实现成本，低成本的实现，其余归 `unsupported` 并在文档列出;误报错(本应支持)→ 修 |
| P3 错误类不同 | 默认接受(`known:error-class`);只有错误类映射表能一处改好的成组修 |
| 不支持 | 归 `unsupported`,文档已有就引用锚点，没有就补文档条目;高频功能(INTERVAL 值、range()、LATERAL、NATURAL JOIN)单列评估，见第 7 节 Q2 |
| 跳过 | 核对原因(依赖的建表失败要修工具或补表;静态跳过保持) |

## 5 每轮的固定流程

每轮选一组目录(第 6 节),在同一构建上:
1. `cycle.sh replay-check` 四模式 → 取本轮目录的非一致清单 → 聚类 → 逐类定性(写 `audit-b31-R<n>.md`);
2. 缺陷：本机 Spark 3.5/4.2 实测期望 → 先写失败的 FE 单测 / BE gtest / test/sql / harness 探针 → 修(只改方言代码)→ 撤改项
   (`toggle-fixes-p<n>.py`,接入 cycle.sh,同 DT 项)证明能红;
3. `cycle.sh` 固定流程：sync → fe-ut/be-ut → revert → checkstyle → build → deploy(自动 compat-deploy)→ test/sql → harness 四组 →
   `replay-check` 四模式(本轮修好的条目变 STALE,更新期望为 `fixed:R<n>`;其余必须 PASS);
4. 文档:docs/en 已知差异与不支持清单增补，zh、ja 同步;
5. 停在拆分提交前，需求负责人审查放行;按提交拆分落地，不 push。

## 6 轮次与估算

| 轮 | 内容 | 估计 |
|---|---|---|
| R0 | 第 3 节工具、四模式期望文件、超范围标注、聚类报告 | 2–3 天 |
| R1 | 查询语义:subquery、join 系列(using/natural/lateral/outer)、group-by*/grouping/having、window、cte、集合运算、order-by*、limit、`order-by-and-having-on-top-of-aggregate-with-join` | 4–5 天 |
| R2 | 类型与转换:typeCoercion、cast、try_*、decimal*、literals、charvarchar、ansi 相关 | 3–4 天 |
| R3 | 日期时间:date、timestamp、timestampNTZ、datetime-legacy、datetime-formatting、interval、extract(含发布后清单里的 `timestamp_seconds` 等 P2) | 3–4 天 |
| R4 | 函数:string、json、array/map/struct/higher-order、mask、math、bitwise、url、xml、random、table-valued-functions、其余 | 3–4 天 |
| R5 | postgreSQL 目录(909 条，移植自 PG 的回归) | 3–4 天 |
| R6 | 收尾:剩余目录、超范围清单复核、文档总表、发布门禁式全量(harness 四组 + replay-check 四模式 + 全部 Spark test/sql) | 1–2 天 |

合计约 3.5–4.5 周(分诊为主;每轮按实际 P0/P1 量调整)。R1–R5 的顺序按 P0+P1 数量可调;同一轮内 FE 与 BE 修复可并行。

## 7 需要人定(2026-12-18 人已定：三项都按推荐;Q2 的 range() 与 NATURAL JOIN 放进 R1,见 notes-b31 N2)

- **Q1 超范围清单**(第 2 节):推荐按清单，理由是这些是 4.2 新功能或需 Scala 测试类，与方言对齐目标无关。
- **Q2 高频不支持功能是否本计划实现**:INTERVAL 值(310/388 条)、`range()` 表值函数(86/98)、LATERAL(150/192)、NATURAL JOIN
  (44/200)、DISTINCT 聚合带 FILTER(42)。推荐:`range()`、NATURAL JOIN 实现(改写成现有语法即可，成本低);LATERAL、INTERVAL 值
  归 `unsupported` 写进文档，另立需求评估。
- **Q3 P3 错误类不同默认接受**:推荐接受，只修能一处映射改好的。

## 8 风险

- 期望文件的键用语句 sha1:同一文件里重复语句要加出现次数区分(R0 单测覆盖)。
- 回放在对照容器里跑，构建必须先 `compat-deploy`(cycle.sh 已在 deploy 后自动做);`replay-check` 发现容器构建与共享集群不一致会 STOP。
- 修复多在 `SparkFunctionRewriter` 等热点文件，轮内串行改同一文件;跨轮不留未提交改动。
- 原生方言回归：每轮至少跑受影响 FE 单测;R6 再跑一次第 30 批式原生全量回归(`gate-b30/`)。
