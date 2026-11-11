# Spark 方言函数对齐代码评审:整改单(2026-11-11)

- 交接给:实现会话 07b0d41c(本工作树 `feature/spark-sql-dialect-4.1`)
- 评审者:Opus 5.5(medium),只读,未编译、未跑单测;onedata unified-udf 需求负责人会话派发并抽查复现
- 评审范围:`54820ae5ebe..HEAD`(11 个提交)+ 评审时的工作区未提交改动(percentile_approx、TINYINT/SMALLINT cast、diff harness 等)
- 测试环境:9030 测试集群(运行的制品已含工作区未提交改动);对照 Spark 3.5.2,`timeParserPolicy=LEGACY`,ansi=false
- 评审时的查询脚本和 Spark 输出:`/tmp/claude-1026/-home-app-workspaces-onedata-platform/6cae51dc-9fd1-4a7d-b713-b04c174d76e5/scratchpad/sp/`

**结论:B1–B3 修完、I1–I7 修完或登记为接受项之前,不进入提交拆分。** 每项按 TDD 先写能失败的测试,再修。重要:B1、I1 的现有测试只断言改名,要补"执行结果级"测试。

标【已复现】的项,需求负责人会话已在 9030 上独立复跑,结果一致。

## 阻断

### B1 DECIMAL `sum/avg(DISTINCT)` 静默不去重【已复现】
- 现象:`select count(distinct cast(g as decimal(10,2))), sum(distinct …), avg(distinct …) from spark_diff.diff_t`
  - Spark 方言:`11 / 4648.00 / 4.530214`
  - 默认方言:`11 / 55.00 / 5.00000000`
  - 正确值:55 / 5.000000
- 单独写 `sum(distinct d)` 或 `avg(distinct d)` 会报 `spark_sum does not support distinct`(`MultiDistinctByCTERewriter.java:252`);分支前能执行。
- 原因:`SplitAggregateRule.java:186-190` 把 spark_sum/avg 排除在两阶段改写之外,但没有其他路径负责去重。计划成了单阶段 `AGGREGATE (update finalize)`,而 BE 的 `spark_sum.h`/`spark_avg.h` 不看 distinct 标记。
- 修法三选一:
  - (a) multi-distinct/CTE 改写支持 spark_sum/avg,先去重再聚合;
  - (b) BE 在 `ctx->get_is_distinct()` 为真时去重;
  - (c) 分析期显式拒绝并写进文档。
  - 倾向 (a);如果改动面太大,先上 (c) 止血。
- 测试:单 DISTINCT;DISTINCT 与 count distinct 混用;带 GROUP BY;与 Spark 比对值和类型。

### B2 `split_part(…, 0)` 抛错不受 CASE/IF 保护【已复现】
- 现象:`select case when n=0 then 'zero' else split_part('a,b', ',', n) end from (select 0 n union all select 1) t`
  - SR 报 `[INVALID_INDEX_OF_ZERO]`
  - Spark 返回 `zero`、`a`
- 位置:`be/src/exprs/split_part.cpp` 的 `spark_split_part`,`throw RuntimeException(kSparkSplitPartIndexZeroError)`
- 违反施工方案判定规则 1:不依赖 BE if/case 分支求值顺序。
- 修法:BE 遇 0 返回 NULL;常量 0 仍在分析期报 Spark 同义错误。非常量 0 返回 NULL 而不报错,和 Spark 不同,登记为接受项并写进文档。
- 说明:这一条修正了 2026-11-09 施工方案 §2.2"逐行报错"的设计。逐行报错和 CASE 保护不能同时满足,而 Spark 是在执行期按行惰性求值的。

### B3 ANSI 下字符串转整数的报错不受 CASE 保护
- 现象:先 `set spark_ansi_enabled=true`,再执行 `case when s rlike '^[0-9]+$' then cast(s as int) else -1 end`,输入 `('abc','12')`
  - SR 报 `invalid value 'abc'`
  - Spark(ansi=true)返回 `-1`、`12`
- 位置:`SparkFunctionRewriter.rewriteCastSource` → `spark_string_to_*_ansi` 返回 `Status::InvalidArgument`
- 基线是 ansi=false,这条不影响当前基线。修法和 B2 同类;做不到就在文档中写明限制,并在 ANSI 开启时记为已知差异。4.2 阶段(ANSI 默认开启)前必须解决。

## 重要

### I1 `ceil/floor(BIGINT)` 静默丢精度、溢出【已复现】
- `ceil(cast(9007199254740993 as bigint))`:SR 9007199254740992,Spark 9007199254740993
- `floor(9223372036854775807)`:SR -9223372036854775808,Spark 原值
- 原因:`SparkFunctionRewriter.rewriteCeilFloor:779-791` 对整数参数保留 SR 原名,而 SR 只有 DOUBLE 重载。
- 修法:整数参数直接返回本身(类型 BIGINT);同时更正注释和 `function_status.csv` 里的 aligned 标记。

### I2 日期解析快速路径不精确等价
- `toMysqlParseFormatIfExact` 只检查 y/M/d 是否出现,没检查输入是否把 pattern 消费完。下面几条 SR 有值,Spark 都返回 NULL:

| 表达式 | SR | Spark |
|---|---|---|
| `to_timestamp('2024-01-05','yyyy-MM-dd HH:mm:ss')` | 2024-01-05 00:00:00 | NULL |
| `unix_timestamp('2024-01-05','yyyy-MM-dd HH:mm:ss')` | 1704384000 | NULL |
| `to_date('2024-01-05 xx','yyyy-MM-dd HH')` | 2024-01-05 | NULL |
| `to_timestamp('2024-01-5 10:00','yyyy-MM-dd HH:mm:ss')` | 2024-01-05 10:00:00 | NULL |
| `to_date('0000-01-05','yyyy-MM-dd')` | 0000-01-05 | NULL |

- 修法:pattern 含 y/M/d 以外的数字字段时不走快速路径;快速路径拒绝 0 年。也可以干脆只让格式化走快速路径,解析一律走 `spark_*`。
- 每条都加进 diff harness。

### I3 `unix_timestamp(str, fmt)` 快速路径把 1970 年以前的时间夹成 0
- `unix_timestamp('1969-12-31 23:59:00','yyyy-MM-dd HH:mm:ss')`(Asia/Shanghai):SR 返回 0,Spark 返回 -28860。
- `function_status.csv` 写着"the format form is unchanged",与实测不符。修实现,或至少更正处置记录。

### I4 percentile_approx 的 DECIMAL 结果越界时饱和,Spark 返回 NULL
- `percentile_approx(cast(99999999999999999 as decimal(17,0)), 0.5)`:SR 返回原值,Spark 返回 NULL。DECIMAL(38,0) 全 9 同理。
- 位置:`spark_percentile_approx.h` 的 `spark_percentile_decimal_from_double`,越界时取 `unscaled = limit - 1`。修法:越界输出 NULL。
- 待核实:用 `fmt "{}"` 替代 Java `Double.toString` 是否会影响结果。

### I5 percentile_approx 状态没有上报内存
- 每组 head buffer 最多 50000 个 double(约 400KB),加上 samples,但没有 `ctx->add_mem_usage`;原生 `percentile_approx.h` 有上报。高基数 GROUP BY 下内存上限和 spill 判断会失真。
- 修法:在 update、merge、compress 前后按 vector capacity 的增量上报。

### I6 upper/lower 的处置清单与代码矛盾
- `function_status.csv` 标为 accept_documented(列值只做 ASCII 大小写映射),代码 `SparkFunctionAlignment.PROVEN_EQUIVALENT` 仍包含 `lower/upper/lcase/ucase`。
- 修法:先实测列值上的非 ASCII 用例,再让两边一致;`SparkFunctionDispositionTest` 增加 csv 与代码的一致性断言。

### I7 diff harness 的 allowlist 掩盖或误述差异
- 理由写反:`fmt_X_2/3`、`fmt_Z_1..4`(LEGACY)写的是"Spark 用 LMT +0805,SR 用现代规则",实测相反:

| 场景 | SR | Spark |
|---|---|---|
| 999 年 Asia/Shanghai | `LMT +0805` | `CST +0800` |
| 1900 年 | `LMT +0805` | `CST +0805` |
| LA 1500 年 | `LMT -0752` | `PST -0800` |

- 理由过时:24 条"SR 不解析 Y/W/w/F"的条目,SR 实际已能解析且与 Spark 一致,应删除。
- 机制缺陷:`run.py` 的 `allowlist_reason` 只按 probe 名 fnmatch,不比对样本值,也不报告"命中 allowlist 却已通过"的过时条目。以后出现新差异会被静默吞掉。
- 修法:
  - 允许项附上期望的两侧样本值,值变了即失败;
  - 增加"过时条目"检测(命中但已一致即报错);
  - 清理上述条目。
- 文档补写两类属实的"静默不同":
  - 1582 年以前的混合儒略历,E/u/w/W/D/F 不同,例如 1582-10-15 的 w/D:Spark 40/278,SR 42/288;
  - 单字母 `a` 解析,SR 返回 NULL。

## 建议

- **S1** 撤回 `be/src/exprs/agg/distinct.h:835-842` 的改动。`buildFusedMultiDistinct` 只收 `AVG`,不收 `spark_avg`,这段改动对 Spark 无效。它反而改了默认方言 `avg(DISTINCT)` 的融合路径,引入 `DCHECK_GE(to_scale, from_scale)` 和负 scale factor 的风险。和 B1 一并处理。
- **S2** `spark_percentile_digest.h` 的 `merge_compressed`:self 为空时,Spark 的 shallowCopy 采用 other 的 relativeError/threshold,代码只拷了 samples,注释也写反了。目前不可观察,建议对齐并更正注释。
- **S3** 非字符串来源的整数 CAST 也被包成 `coalesce(source)`。核实 `cast(col as int)=5` 的谓词下推与分区裁剪是否受影响(待核实)。
- **S4** `percentile_approx … OVER()` 被显式拒绝,Spark 支持;写进文档。

## 已核对无问题(不必返工)

- 默认方言零影响:新增分支都按 spark_* 函数名或 `isSparkDialect()` 节点标记生效(S1 除外);ANSI 在分析期绑定成函数名;视图存的是改写后的名字。
- spark_avg/spark_sum 的非 DISTINCT 路径:舍入、溢出、滑动窗口、GROUP BY 与 Spark 逐位一致。
- 字符串→整数(非 ANSI)各边界与 Spark 一致。
- date_format 全字母矩阵(1582 年以后)一致;68e22cf055e 按需计算字段无漏算。
- months_between、upper/lower 常量一致;GK 移植除 S2 外逐行对照一致。

## 评审未覆盖(由实现会话自查)

- 编译与 BE/FE 单测;
- months_between 的 31 天规则与 roundOff(只抽查 1 点);
- `spark_number_format_functions.cpp`(spark_to_char)格式正确性;
- NaN/Inf 的各数学函数逐个实测;
- percentile_approx 超过 50000 行、多分区合并的一致性;
- 视图与物化视图的跨方言重解析;
- docs/en 准确性。

## 范围外:SR 4.1.7 上游既有缺陷(2026-11-11 已在原版基线确认)

**结论:上游缺陷,与本分支无关。** 原版镜像 `starrocks/allin1-ubuntu:4.1.7`(4.1.7-b81ff9c)是临时容器,用完已删。在它上面跑 11 条对照查询,结果与 port41 逐条相同。

- **触发条件**:同时满足以下三条
  - 同一个聚合里有**两个及以上** DISTINCT 聚合;
  - 这些 DISTINCT 作用在**同一列**上;
  - 输入是**常量 UNION ALL**(`select 1 x union all select 1 union all select 2`,加不加 GROUP BY 都会触发)。
- **现象**:`count(distinct x), sum(distinct x)` 得 `3 / 4`,正确值是 `2 / 3`,即不去重。以下情况结果都正确:
  - 只有一个 DISTINCT;
  - `count(distinct)` 与 `avg(distinct)` 组合;
  - 实表(包括 1 tablet 的表);
  - VALUES 输入;
  - `select … from t limit` 子查询输入。
  - 改 `new_planner_agg_stage` 等会话变量也绕不开。
- **计划级证据**(EXPLAIN):
  - 出错时:单阶段 `AGGREGATE (update finalize)`,`output: count(DISTINCT 7: expr), sum(DISTINCT 7: expr)`,DISTINCT 原样留在节点上,而 BE 的普通 count/sum 不处理 distinct 标记。
  - 正确时:改写成 `multi_distinct_count/multi_distinct_sum`(单个 DISTINCT 或实表),或者走 CTE/拆分路径(avg)。
- **疑似根因(待核实)**:多个 DISTINCT 共用同一列时,`RewriteMultiDistinctRule.check`(`RewriteMultiDistinctRule.java:78-83`)只在 `!couldGenerateMultiStageAggregate(...)` 时接手,其余情况交给 `SplitTwoPhaseAggRule`/`SplitMultiPhaseAggRule`。对常量 UNION 输入,两边都没把 DISTINCT 改写掉,聚合以原样的单阶段计划落地。可能是两处判定看到的逻辑属性(`oneTabletProperty`)或规则阶段不一致,需要下断点确认。
- **与 B1 的关系**:同一种失败形态,都是带 DISTINCT 标记的普通聚合进入单阶段计划,BE 不去重。修 B1 时,建议在 FE 加一道通用护栏:物理计划里若出现非 multi_distinct 的 `isDistinct()` 聚合,而节点又是单阶段 update finalize,就直接报错或强制改写。这样两个问题能一起兜住,不必逐个补规则。
- **登记**:这是 StarRocks 上游缺陷,建议在内部 fork 单独登记;要不要报给上游,由人决定。复现 SQL 见上;基线对照脚本在 `/tmp/claude-1026/-home-app-workspaces-onedata-platform/6cae51dc-9fd1-4a7d-b713-b04c174d76e5/scratchpad/dq.sql`。

- **处置（2026-11-11，人已定）**：本轮已在 Spark 方言实现通用护栏 `DistinctAggChecker`（注册在 `PlanValidator`），对“未被任何规则改写、且后端不去重”的 DISTINCT 聚合显式报错（常量 UNION ALL 的 `count(distinct x), sum(distinct x)` 现在报 `Unsupported plan: DISTINCT aggregate … was not rewritten`，不再静默返回 3/4）；默认方言与默认方言建的视图行为不变。第 4 条“补改写让它得 2/3”本次不做，另起。第二轮复审对护栏谓词又做了一次收窄：单 tablet 物理计划里合法的单个 `count/sum/array_agg` DISTINCT 由 `PlanFragmentBuilder.rewriteAggDistinctFirstStageFunction` 在执行计划构建时转成 `multi_distinct_*`，这类形状不再误杀。

## 回报要求

逐项给出:修法、先红后绿的测试证据、diff harness 结果。B2/B3 的处理改变了施工方案 §2.2 的设计,回写施工方案和 `function_status.csv`。
