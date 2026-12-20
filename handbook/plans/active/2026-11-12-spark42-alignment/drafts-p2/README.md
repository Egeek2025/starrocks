# 二期(ANSI)交接说明

- 2026-11-12 人定:分 5 批交接，不写参考补丁。每批给施工说明、Spark 实测期望和实施提示词，实施者在 port41 上先红后绿地实现。每批由需求负责人审查通过后，再发下一批。
- 规格:`../spec-phase2-ansi.md`(状态已改为"已确认",人说"开始二期")。行号以规格写的 `37dc17ce0cf` 为准，每批施工说明会按当时的 HEAD 重新核对。
- 分支:`feature/spark-sql-dialect-4.1`,接在一期 6 个提交(HEAD `3e81995c7c7`)之后追加新提交。一期提交已验收，不再改写。

## 分批

| 批 | 内容 | 依赖 | 施工说明 |
|---|---|---|---|
| 1 ✅ 通过(2026-11-13,`review-b1-r2.md`,HEAD `258a11c9a70`) | T0:Spark 方言 `typeof`;harness 加 `--ansi`、比对错误类;`ansi-probe` 82 条转成探针;恢复一期删掉的 7 条 `typeof` 探针 | — | `batch1-T0.md` |
| 2 ✅ 通过(2026-11-13,`review-b2-r1.md`,HEAD `216ff3f5205`) | T2:类型推导 `SparkTypeCoercion`、快照挂到表达式基类、显式转换、BOOLEAN 等值 | 1(用 `typeof` 与 ansi 维度验证) | `batch2-T2.md` |
| 3 ✅ 通过(2026-11-15,`review-b3-r1.md` 及补记,HEAD `cfdbe59aff5`;`ansi:gsum` 1.099 经人接受为已知边界) | T3:BE 报错变体与 `eval_mode`、`try_*`、数组越界、`x IN ()`;**加上 T1 开关统一** | 1;FE 改写与 2 有交叉,2 之后做 | `batch3-T3.md` |
| 4 ✅ 并入第 3 批，同上通过 | T4:惰性求值(BE 按行求值、可能报错属性、JIT 排除、FE 公共子表达式) | 3 的函数名单 | `batch4-T4.md` |
| 5a ✅ 通过(2026-11-17,`review-b5a-r2.md`,HEAD `86116f0b415`) | 隔离重构(方案 2):一期和二期写进 BE/FE 原生文件的 Spark 代码，搬进 Spark 包，原生文件只留注册行和一行钩子;**解法 A 覆盖所有扫描**:合并的 AND 加守卫复制，合并范围扩到从第一项到最后一个报错项 | 3+4 已提交 | `batch5a-isolation.md`、`move-5a-*.md` |
| 5b | T5:视图双向固化、docs/en ANSI 一节、四组 harness 全量;**原生方言全量回归门禁**(在最终代码上跑一次，按差异比对基线 `19dcb0cfb24`) | 5a | ✅ 审查通过(2026-11-18,`review-b5b-r1.md`;提交 `1dcb6ad6f92..0d00fd86370`,未 push) |
| 6 ✅ 通过(2026-11-19,`review-b6-r1.md`;提交 `c8d9b00a6cc`、`6f1bbe86a86`,未 push) | DECIMAL sum/avg 在 p ≤ 28 时回到原生聚合(方案③),含 try_/DISTINCT/窗口;让聚合下推、rollup 等原生规则生效 | 5b | `batch6-sum.md` |
| 7 ✅ 通过(2026-11-19,`review-b7-r1.md`;提交 `db078d3534d`、`6d04b6d186d`、`6dcf003e225`、`16fc90a9d73`,未 push) | 修复第 6 批发现的既有缺陷:P9 typeof 套聚合的行数、P10 Spark 会话里的 CREATE MATERIALIZED VIEW 降级、P3 视图里钉住的返回类型丢失 | 6 | `batch7-fixes.md` |
| 8 ✅ 通过(2026-11-19,`review-b8-r1.md`;提交 `4de90b92493`、`76bdf1777c6`、`88be14e960b`、`0f10d522d21`,未 push;run5 与方案 A 均通过) | 收尾:视图里其余隐式 CAST 的 Spark 类型(R1)、D4 在 Spark 会话里报错、D3/D5 文档、TPC-DS run5 和准确性方案 A | 7 | `batch8-closure.md` |
| 9 ✅ 通过(2026-11-20,`review-b9-r1.md`;提交 `257bb1d2b19`、`c0435ef4c05`、`488af68e769`、`ed0583bc69c`,未 push;run6、四组 harness 均通过;里程碑标签 `spark-p2-b9-done`) | L2 舍入函数(bround、ceil/floor 带 scale、round(DOUBLE) 按十进制表示)、L5 下推守卫、L9 报错丢失(改原生两处) | 8 | `batch9-l2-l5.md` |
| 10 ✅ 通过(2026-11-21,`review-b10-r1.md`;提交 `6777338ff1c`、`37ce02b04bb`,未 push;外表 21 条、四组 harness 均通过) | 外表惰性重试读不到懒读列(A3,BE 缺陷);外表 Parquet 字典过滤与表函数回落写入 docs/en(B1/B4、FILES) | 9 | `batch10-ext.md` |
| 11 ✅ 通过(2026-11-21,`review-b11-r1.md`;提交 `292ec99a2fa`、`0dc9fc8bdf5`,未 push;test/sql 六个、四组 harness 均通过) | Databricks 临时表(方案 B):`CREATE [OR REPLACE] TEMP TABLE`、`DROP TEMP`,禁用子句报错,DELETE/UPDATE 报错,带库名引用和视图展开都不解析到临时表(Q6),自引用 REPLACE 报错 | 10 | `batch11-temp-table.md` |
| 12 进行中(2026-11-21 起) | od-runtime-collector:运行采集插件与 od 执行入口(平台需求 engine-run-metrics 的 SR 侧，spec-sr.md);12.0 插件骨架与 cycle 子命令 → K0b/K0a → SR1(C1)→ SR2(C2) | 11 | `batch12-od-collector.md` |
| 13 ✅ 通过(2026-12-14,需求负责人审查加独立 BE 评审，见 audit-b13.md §7.1;提交 `50d331bd1fa`、`63f49a7dddf`、`9bb4dd6b174`、`34f4543a22b`,未 push;l1fix4 上 test/sql 与 harness 均通过) | P0 函数四个新增 BE `spark_*`:to_json、format_number、encode、map_from_entries(人定"四个都走 BE") | 12 | `batch13-p0-functions.md` |
| 14 ✅ 通过(2026-12-14,需求负责人审查，见 notes-b14 N8;提交 `2b427d6bb80`、`7d5f60201cf`、`6ae0d2fbbe0`,未 push;m1fix 上 test/sql 与 harness 均通过;遗留 R1 列名、R2 非字面量 p 越界报错时机) | P1 函数:get、now、percentile_cont(`WITHIN GROUP`,只改 FE;窗口与 percentile_disc 报错) | 13 | `batch14-p1-functions.md` |
| 15 ✅ 通过(2026-12-14,需求负责人审查，见 notes-b15 N6、N7;提交 `afae9c8e354`、`c3bb3700be9`、`ba889b3a968`、`56902b51aee`,未 push;n1fix2 上 test/sql 与 harness 均通过;新遗留：算术负零、视图顶层字面量类型(R5 同根)、ARRAY/MAP 转 STRING、map()/map_from_arrays 的 -0.0) | 修遗留:14-R1 列名、14-R2 percentage 分析期检查、13-R4 map_from_entries 的 -0.0、13-R5 视图里 struct 的 DOUBLE 字面量、撤改脚本 F2/J5;另修 NaN percentage 致 BE 段错误(B1) | 14 | `batch15-leftovers.md` |
| 16 ✅ 通过(2026-12-15,需求负责人审查，见 notes-b16 N7、N8;提交 `e4219d1eb02`、`83ab7a630bb`、`05d9ff8f464`、`ae21182c160`,未 push;b16fix2 上 test/sql 与 harness 均通过;浮点乘法保留负零因慢 12.8% 按人定方案退回，只修一元负号;接受的差异：乘积负零、INTERVAL 元素、NaN 键查找、子查询取下标) | 修第 15 批新遗留：算术负零、视图里顶层字面量的类型、map()/map_from_arrays 的重复键与 -0.0、ARRAY/MAP/STRUCT 转 STRING | 15 | `batch16-leftovers.md` |
| 17 ✅ 完成(2026-12-15,工具批，见 audit-b17.md;提交 `da74eeb3573`、`5674e24d48b`,未 push) | harness 加 `--view-check`、`--strict` 和 1680 条 matrix_edges 探针(需用 --only 显式指定);盘点出视图回读 10 类(V1–V10)、严格比较 7 类、矩阵 M1–M8/S1–S5,待分诊 | — | `batch17-harness.md` |
| 18 已完成(2026-12-15,提交 914f8f07bdb..23deac2d07a,共 7 个) | 第 17 批盘点的计算语义(M1 NaN 相等、M2 greatest、M4 缺少分析期报错、M5 日期转 DOUBLE、S4–S6 负零)与结果类型(M3/S1 FLOAT、S2、S7–S10),外加工具误报 M7/S11/V10;视图打印器一组排在之后 | 17 | `batch18-semantics-types.md` |
| 19 已完成(2026-12-15,提交 98422f5a0a8..fe3a016c46d,共 3 个) | 原生缺陷：含 NaN 的 FLOAT/DOUBLE 等值连接被 min/max runtime filter 错误过滤而丢行;上游已修(branch-4.1 `2c59f045914`),第 18 批提交后 cherry-pick 并补测试 | 18 之后 | `batch19-rf-nan.md`、`audit-b19.md` |
| 20 已完成(2026-12-15,提交 cdfd75cf79b..b1b4a162473,共 4 个;人定修法 A2+C"一起做") | 原生疑点:zonemap 用 `std::minmax_element` 遇 NaN 算错页最大值，普通谓词可能错误跳页;先用 gtest 证实，再修 | 19 之后 | 待写 |
| 23 已完成(2026-12-16,提交 59aee94386a..9d3733cc1f1,共 4 个;方案 B:Spark 视图按 Spark 原文回读;并入报错列名、ROLLUP、原生多 DISTINCT、集合运算 ORDER BY) | 视图回读 V1–V9、第 21 批在视图里丢失的浮点键规范化、报错列名带库表名;顺带修 QueryAnalyzer 第 1572 行附近丢弃分析返回值 | 21 | `batch23-views.md` |
| 22 已完成(2026-12-16,提交 6c1fa03f287..7cdee33933c,共 5 个;方案 B:新增 spark_array_* 按 3.5/4.2 分别对齐，只放开浮点元素;嵌套元素是已知差异 b22_nested) | 数组集合函数(array_distinct/union/except/contains 等)遇 NaN 与 -0 的处理，按 Spark 3.5/4.2 分别对齐 | 23 之后 | `batch22-array-sets.md` |
| 24 已完成(2026-12-17,提交 4744b7ec7c9..139e19eb362,共 4 个;分析期按真实类型判定，人定剩余差异接受) | size(array/map 构造器) 只在键值都无副作用时折叠(Spark ConstantFolding 的 hasNoSideEffect),否则照常构造，重复键按 Spark 报错 | 22 之后 | `batch24-size-constructor.md` |
| 25 已完成(2026-12-17,证实不存在问题，不改代码，见 audit-b25.md:浮点列条件不生成 ColumnExprPredicate) | ColumnExprPredicate 的 zonemap 过滤用 min/max 端点求表达式，含 NaN 的页可能被误跳(原生方言);先证实，再修 | 20 之后 | `batch25-expr-predicate-nan.md` |
| 26 已完成(2026-12-17,提交 5e30919cfc6..38a71808d08,共 3 个;分页结果准确，修 LIMIT/OFFSET 取值检查;补不降级端到端用例;参数写进 en/zh 文档) | 分页 LIMIT/OFFSET 结果准确性的端到端验证、Spark 方言不降级的端到端测试、方言对齐以来全部参数写进英文与中文文档(日文不更新) | 25 之后 | `batch26-paging-downgrade-vars.md` |
| 27 已完成(2026-12-17,提交 6a04c6aead4..1ffd462ebc9,共 3 个;Z1–Z13 子句参数与语义 SET 键;Spark 自带测试回放与语法覆盖度工具;回放基线 b27/replay-baseline) | 子句参数(TABLESAMPLE、窗口帧、分桶、提示参数等)的静态盘点与非法值实测;移植 Spark 自带的 SQLQueryTestSuite 输入与期望;语法覆盖度缺口 | 26 之后 | `batch27-clause-params-coverage.md` |
| 28 已完成(2026-12-17,提交 fe0a7596205..cec06659c43,共 4 个;B0 堵住 percentile 致 BE 崩溃的 Spark 路径，B1–B8;已知差异文档与中文补齐) | 第 27 批回放抓到的 R1–R11(GROUPING SETS 以外：bool_or 等全 NULL 组、整数 CAST 到 BINARY、4.2 ANSI 的 mod/div 0、USING 连接 t.* 少列等)与约 60 条函数参数检查 | 27 之后 | 待写 |
| 29 已完成(2026-12-18,提交 6e899c2c010..3854f6835f1,共 6 个;并入人定"发布前修"的 ANSI 字符串除法与 FLOAT 拓宽，audit-b29 §13) | Spark 方言日期模式按 Spark 3.5/4.2 默认(CORRECTED/DateTimeFormatter)解析，不再按 LEGACY(to_timestamp 等的 S、可选段、zzz 等);复核以往用本机 spark-sql 3.5(conf 为 LEGACY)实测的日期期望 | 28 之后 | `batch29-datetime-patterns.md` |
| 30 已完成(2026-12-18,发布门禁 b30rc1 四项全部通过;记录 73f4b56d2be) | 发布前全量门禁：原生方言全量回归(FE/BE/test/sql,对基线 19dcb0cfb24)、harness 四组与回放子集、全部 Spark test/sql、TPC-DS 三版本 A/B | 29 之后 | `batch30-release-gate.md` |
| 31 ✅ 通过(2026-12-21,`batch31-completion-report.md`;发布前全量门禁 A/B/C/D 全 PASS;提交未 push) | Spark 自带测试(SQLQueryTestSuite)全量移植：期望文件与 `replay-check` 门禁、四种模式逐条分诊，一致 3.5 5957→7497、4.2 ANSI 7113→8940，静默错值(结果不同、该报错却执行)基本清零；方言修复 fix1–fix11b(P31-1..88、DT11)，后端 `spark_pow` 一处 | 30 之后 | `batch31-spark-sqltests-port.md`、`batch31-completion-report.md`、`batch31-release-gate.md` |
| 21 已完成(2026-12-16,提交 254af5c8f2a..e1405b0a2a1,共 6 个;人定"先做1,2",原生哈希统一暂缓) | 浮点值在哈希与分组里的处理：等值连接 0.0/-0.0 不匹配、多键连接 NaN 匹配 NaN、GROUP BY 与 count distinct 对 ±0 不一致，以及第 18 批待确认的 GROUP BY/DISTINCT/JOIN/ORDER BY/max/min 里的 NaN 与 -0.0;默认方言是否跟随需人定 | 20 之后 | 待写 |

**T1 从第 1 批挪到第 3 批**。规格把 T1 排在 T3 之前，但删掉 `applyAnsiSqlMode` 之后、BE 报错变体就位之前,`SET spark.sql.ansi.enabled=true` 下的 `1/0` 会从报错退化成 NULL。T1 与 T3 同批交付就没有这段退化。

## 发布里程碑(2026-12-17 人定"按推荐口径")

达到以下全部条件即为发布里程碑，预计约 3 个工作日:
1. 第 24 批完成。
2. 第 25 批：证实 ColumnExprPredicate 遇 NaN 是否会误跳页;证实有问题就修(原生方言，可能错值)。
3. 其余遗留都接受为已知差异，写进 docs/en:第 21 批暂缓的第 3 层(原生哈希/序列化/exchange 统一、全 NaN 时 max/min 初值)、
   原生 FE 常量折叠 array_contains/position/remove 按位比较、ANSI 下 DECIMAL 零的文本 `0E-8`、第 14 批 R1/R2、
   自动别名两处偏差、UDF 库名、外部目录视图;同时修正文档第 201 行 abs(INT_MIN) 的过时说法。
4. 第 30 批(原第 26 批，因人新增第 26–29 批顺延;第 27 批 Spark 自带测试子集回放结果作对照基线):最终代码上的全量门禁一次——原生方言全量回归(按差异比对基线，做法同第 5b 批)、harness 四组全量
   (3.5/4.2 × ANSI 关/开)、全部 Spark test/sql、TPC-DS A/B。
5. 中文、日文文档补齐。(第 3、5 条已完成，2026-12-18:en 的已知差异在 36e3e3c5857 已写齐;第 14 批 R1/R2 已由第 15 批修复，不列;
   zh 对齐、ja 补成完整版见 72759682b0f)
6. Spark 自带测试全量移植:第 31 批已完成(2026-12-21，见 `batch31-completion-report.md`)。
7. 不计入工期、由人定:push、sr-deploy 方案 A/B/C、第 12 批是否纳入本次发布。

进度(2026-12-18):第 24–30 批已完成;第 30 批发布门禁(b30rc1,HEAD 2e1405bac53 构建)四项全部通过:原生 FE/BE/test/sql 无分支独有失败、harness 四组 PASS 与回放子集 3.5 1087 / 4.2 1255、全部 Spark test/sql OK、TPC-DS 三版本 GATE: PASS(v3/v0 0.9896,Spark 方言 v3/merge1 0.988,DIFF 0),见 progress-b30.md 与 b30/。第 29 批(日期模式)并入人定"发布前修"的两个既有缺陷(ANSI 下字符串参与 `/`、
FLOAT 拓宽，audit-b29 §13),最终构建 b29fix4,提交 6e899c2c010..3854f6835f1。

发布后做(不挡发布):
- Spark 自带测试全量移植(上面第 6 条);原生 percentile 的 BE 崩溃修复;P2(`timestamp_seconds/millis/micros`、`to_timestamp(数值)`);
  外部 Parquet STRUCT 统计含 NaN;`spark_unsupported_behavior` 删留。
- LEGACY 旧差异两条:`G` 配 `BC`(Spark 有值,SR 为 NULL);`yyyy-MM-dd Y` 配 `'2024-01-05 2024'`(Spark 2023-12-31,SR 2024-01-05)。
- ANSI 关时 `'1.5' div 2`:Spark 报 `BINARY_OP_DIFF_TYPES`,SR 返回 0(audit-b29 §13)。
- 原生方言 FLOAT 精度丢失(第 29 批只修了 Spark 方言):常量折叠把 `cast(cast(0.1 as float) as double)` 折成 0.1;`ReduceCastRule` 把
  `CAST(CAST(x AS FLOAT) AS DOUBLE)` 合并成 `CAST(x AS DOUBLE)`,INT 列 16777217 也不经 FLOAT 舍入(audit-b29 §13.5)。

Spark 对照环境(2026-12-18 人定"并行时都使用独立的容器环境，独立资源"):harness 与回放只在 hpdev 的 `sr-sparkcompat-35/-42`
两个容器里跑，每个容器自带单 FE + 单 BE,用法见 cycle/cycle.sh 头部"Spark 对照"一段;本机不再跑 `run.py`、`replay.py`。

## 每批共同的门禁

- 语言纪律(2026-12-15 人定"默认使用中文回复，记录项目纪律"):需求负责人对人的所有汇报(含 cron 巡检的一句话汇报、后台
  任务和子代理回报之后的转述)、施工说明、notes、progress、audit 一律用中文;代码、命令、文件名、提交说明与专有名词保持
  原文。提示词、工具输出或上下文里出现英文，不是切换语言的理由;只有人明确要求时才换。派发审计代理和实施会话时在简报里写明。
- 语言纪律补充(2026-12-16 人第二次要求"默认中文回复，写入项目纪律"):违反多发生在子代理回报、后台任务通知、巡检提示、
  人只发"进度"两个字之后——这些场合上下文多是英文，最容易跟着切成英文。需求负责人每条回复发出前自查首句是否为中文;
  一旦发现上一条用了英文，下一条先用中文重述要点。

- 减少返工(2026-12-16 人定，从第 24 批起;依据是第 23 批 8 次停下里 6 次源于测试或预期写错):
  1. 审计代理交回代码前，先在本机实测 T 注释里的预期：用本机 mysql 连测试集群 200.100.152.126:9030,把原生方言的
     对照行和不依赖新代码的行逐条跑一遍，在临时库里建表，用完删库;依赖新代码、本机无法实测的预期，在 audit 里
     标"未实测",实施者录完 R 后逐条核对。
  2. 需求负责人改过 Java 测试或代码后，先自查 checkstyle 常见项(未用的 import、重复 javadoc、行长、import 顺序)
     再交给实施者;T 文件里不写会被测试框架误读的注释行。
  3. 巡检每 15 分钟一次(:04/:19/:34/:49),无变化时只调一次工具。
  4. 实施者也开巡检(2026-12-17 人定):每 5 分钟看一次本目录下 notes-bNN.md 末尾有没有新的 N 条目、有没有新批次的
     notes-bNN.md(含 N1 开工说明)。有就按它执行，不用等人转交提示;没有变化不汇报。停在 STOP 或拆分提交前时照常等需求负责人。
  5. 并行跑测(2026-12-17 人提出):回放子集 s35 与 s42a 同时跑，各用不同的 `--db-prefix`(如 `sqltest_s35`、`sqltest_s42a`),
     否则同名临时库会互相删;harness 只做比对的轮次按版本两路并行(同一 ansi 下 3.5 与 4.2 同时跑，不超过两路，本机负载高时 Spark
     会丢心跳);带 `--update-allowlist`/`--prune-allowlist` 的轮次一律串行(会同时写 allowlist.csv)。不另建 SR 集群。

- 测试节奏(2026-11-13 人定):互相没有依赖的部分统一做。顺序是：先写完全部测试和占位实现，完整编译一次跑出全部红;再写完全部实现，完整编译一次跑出全部绿。有依赖的部分才另起一轮。部署和 harness 在全部绿之后只做一次。

- 构建提速(2026-11-13 人定，细节见 notes-b2 N12):平时 `-pl fe-core` 不带 `-am`;工作包中途用增量编译，并跳过 checkstyle;每个工作包收尾跑一次完整编译的全量测试，再单独跑 `checkstyle:check`;红和绿各一次成批运行。


- 测试先行：每项先贴出红(失败原因是"行为不符"),再贴出绿。
- 重新部署前先告诉人，**等人回复后再部署**;部署后核对制品与进程启动时间。
- harness:3.5 与 4.2 在 `ansi=false` 下全量 PASS。从第 2 批起,`ansi=true` 的门禁逐批收紧，每批的施工说明写明。
- 新提交追加在分支上(按 FE / BE / 工具 / 文档拆分，说明引用本目录),不 push。

## 第 5 批拆分(2026-11-13 人定)

人的原话:"按推荐拆5a/5b，一期一起收，写进第5批"。讨论和评估见 `../research/be-isolation-discussion.md`。

- **5a**:纯搬家、BE 钩子、FE 钩子分三个提交，审查用 `git diff --color-moved`。门禁:
  - 现有测试一条不改，全部通过;
  - harness 结果和重构前逐条相同;
  - 性能退化不超过 2%;
  - 解法 A 的专门用例：内表 EXPLAIN 里守卫照常下推，外表上 T4 第 1、21 条不报错。
- **5b**:视图固化先定设计;原生回归跑 fe-core 全量、BE 全量和 `test/sql`,只看分支独有的失败，门禁是为 0 或逐条给出理由。
- 已定(2026-11-13 人:"按推荐，写进第5批"):
  - 数组下标：保留原生节点上的标志，BE 越界逻辑外置到 Spark 文件，原生节点里只留一行钩子。不改写成新函数，否则会丢掉复杂类型的子字段裁剪和低基数解码。
  - `test/sql`:跑原生方言子集，排除依赖存算分离、外部目录、外部导入源、数据缓存的目录，每个排除写明理由;失败项回基线复核。
  - 外表验证：用 Iceberg hadoop catalog 加本地目录(不需要新服务，扫描走和 Hive 相同的 parquet 读取器),不另配 Hive;JDBC、ES 的回退用 FE 单测覆盖。

## 第 3+4 批收尾流程(2026-11-13 人:"同意")

1. 实施者写"完成"。
2. 需求负责人做常规审查(读 diff,在两版 Spark 上抽测)，同时派一次只读的独立审查(子代理，不构建)。独立审查的重点:
   - 原生路径上无条件生效的改动(`QueryAnalyzer.visitValues`、PIVOT 参数、`AnalyticExpr` 同步、`FunctionSet` 名单)在原生方言下是否等价;
   - `selective_eval` 对常量列、可空列、全选、全不选的处理，以及 `may_raise_error` 的缓存在多线程下是否安全;
   - 常量折叠、公共子表达式复用、扫描谓词分组的门控是否都限定在 Spark ANSI 下;
   - allowlist 新条目的理由和前缀。
3. 实施者一次性整改全部意见。
4. 提交(BE、FE、Tool,以及 T4 的提交)。
5. **原生方言回归(本批新增门禁)**:
   - FE 单测(2026-11-14 人定改为受影响子集):`sql/analyzer`、`sql/optimizer`、`planner`、`sql/plan`、`connector/parser`,加 `qe` 里会话变量与 SET 相关、`catalog` 里 `FunctionSet*` 的测试类;BE 跑相关 gtest。上游基线 `19dcb0cfb24` 和分支各跑一次。fe-core 全量只在 5b 二期收尾时跑一次。
   - `test/sql` 原生方言子集：在当前已部署的 3+4 集群上跑，排除规则同第 5 批;失败项回基线复核。
   - 放行条件：分支独有的失败为 0,或逐条给出理由。
6. 原生回归期间可以派发 5a 并开始实现，但 5a 在 `test/sql` 跑完、原生回归放行之前不部署。
