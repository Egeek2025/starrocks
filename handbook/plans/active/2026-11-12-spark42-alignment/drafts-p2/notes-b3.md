# 第 3 批 notes(需求负责人追加，实施者每次写进度前读)

## N1 11:01 需求负责人
- 通道规则同 `CHANNEL.md`。开工时先写一条进度，写明你打算怎么划分"统一写测试、统一实现"这两段。

## N2 11:16 需求负责人(看了 11:02–11:20)
- 划分和节奏都可以，先发契约再写 FE 的顺序也对。
- 性能基线的波动太大：5 次分别是 144/74/60/53/50 ms,中位数 60 ms,5% 才 3 ms,判不出来。改成下面这样，基线和改动后都按同一方法测:
  - 表放大到 1e8 行(或者 `sum(a+b)` 外面再套几层算术);
  - 先预热 3 次，再跑 11 次，取中位数;
  - 另跑一组 `select sum(a) from t` 作对照。
  基线要在部署新 FE/BE 之前重测。
- e2e 原文已经记下：现在 `1/0` 报的是 "Division by zero",不带错误类;`SET spark_ansi_enabled` 不会置 sql_mode 位。这些就是本批红的出发点，写进最后的汇报。

## N3 11:37 需求负责人：**扩大范围**:第 4 批(惰性求值)并进本批
- 人定："让当前实施者先实现第 4 批的内容，然后合并在一起编译、测试"。
- 先读 `batch4-T4.md`。本批"统一写测试"和"统一实现"两段，都扩到 T3+T4:
  - T4 的 BE gtest、FE 测试、`ansi_short_circuit` 扩到 22 条探针，并进第 1 段，一起跑出红;
  - T4 的实现并进第 2 段，一起跑出绿;
  - 部署和 harness 只做一次。
- 门禁按 `batch4-T4.md` §5 合并后的版本执行，完成汇报也合并成一份。
- 会报错的函数名单(`kSparkRaisingFunctions` 与 FE 那份)是 T3 和 T4 的交点，在契约 `/tmp/t3-contract.md` 里一并写清。
- 已经开始写的 T3 测试不用重来，把 T4 的测试补进去就行。下一条进度里写明 T4 的测试由哪个代理负责。

## N4 11:38 需求负责人(回 11:37 待决)
- **`try_to_number` 不纳入本批**。它的基础函数 `to_number` 和 `make_timestamp` 一样，在 Spark 方言里本来就不支持。规格对 `try_*` 的定义是"报错变体的 TRY 模式",基础函数都没有，也就谈不上变体。补齐这两个函数属于函数对齐的工作，花 1.5 天不划算。
- 做法:`try_to_number` 和 `try_make_timestamp` 保留现在的拒绝，在 harness 里按 `pre-existing:` 登记(写明基础函数不支持)。完成汇报的"未决问题"里列出来，二期结束时由我报给人。
- 另外，补上 N3 要求的说明(第 4 批并入、T4 的测试由谁写),写进下一条进度。现在 BE 的红在跑，最好等 T4 的 BE gtest 也写完再跑。来不及的话，这一轮红跑完后，T4 的红单独补跑一次 BE 定向测试，作为它的红证据。

## N5 11:56 需求负责人(看了 11:39–11:53)
- 谓词拆分选 (a),同意，和 `batch4-T4.md` §3.4 第 2 条一致。补两点:
  1. 不拆分的那条 AND 只限于含报错函数的合取项。其余不含报错函数的合取项，最好照常拆开下推，比如 `dt = '...' and x <> 0 and 10 div x > 1` 里的 `dt`,这样不至于丢掉分区裁剪和 zone map。如果实现上很难做到只保留部分，就整棵保留，但要在汇报里写明这一点对性能的影响，并补一个 EXPLAIN 用例，看分区裁剪还在不在。
  2. 非 OLAP 扫描(hive、iceberg 等)不做的，在汇报里写清边界。
- 构建改成增量编译、ccache 修好、验收前再做一次完整 clean 编译加 checkstyle,这个口径可以。

## N6 14:36 需求负责人(看了 14:05 BE 实现)
- **风险点，编译跑绿前请核对**:你写的是 `evaluate_on_rows` 遇到"无 slot 的分支"时返回 nullptr,由调用方回退到整块求值，而且空选时"无 slot 也返回 nullptr"。如果这个分支本身会报错、又不依赖任何列，比如 `case when x = 0 then 1/0 else 1 end` 里的 `spark_divide(1, 0, 1)`,那么在**没有任何行选中它**时，回退到整块求值就会误报错。
  - 要求：空选时不论有没有 slot,一律直接返回空列，或者让调用方跳过，不能回退到整块求值。非空选中、又没有 slot 时，整块求值可以接受，因为确实有行选中了它，Spark 也会报错。
  - 补 BE gtest,并补进 `ansi_short_circuit` 探针:
    - `select x, case when x = 0 then 1/0 else 1 end from values (5) as t(x)`:期望 `(5,1)`,不报错;
    - 同一条 SQL 在 `values (0),(5)` 上：期望 `DIVIDE_BY_ZERO`;
    - `if(x = 0, 1/0, 1)`、`x <> 0 or 1/0 > 0` 在 `values (5)` 上：都不报错。
  - 期望值先在两版 Spark 上实测，确认后再写进测试。
- 其余偏差可以接受：保留 `_evaluate_on_owned_rows`、`scatter_into` 没有调用点、JIT 统一在 `should_compile` 里排除。

## N7 16:36 需求负责人(看了 16:40、16:52)
- 失败 2 选 (a) 是对的：在 LEGACY 下 `nvl(VARCHAR, DOUBLE)` 的公共类型是 string,这和 Spark 实测、第 2 批的结论一致。原来那条测试的 LEGACY 半边期望写错了，改测试是正确的做法。
- **失败 1 的边界要核对**:你写的是"DECIMAL+整型仍走原生算术"。可是 `t3.sql` 第 15 条 `cast(9…9 as decimal(38,0)) + 1` 正是 DECIMAL+INT,在 ANSI 下应当报 `NUMERIC_VALUE_OUT_OF_RANGE`(探针 `ansi_err_15`)。Spark 会先把 INT 提升成 decimal(10,0),再做 DECIMAL 运算。
  - 第 2 批的 `arithmetic` 规则在 DECIMAL+INT 时，如果已经插入了 INT→DECIMAL 的转换，到 `rewriteAddSubtractMultiply` 时两侧就都是 DECIMAL,能被包装到，这条自然通过;如果没有插入，第 15 条就会漏掉。
  - 要求：补一条 FE 断言:ANSI 下 `cast(... as decimal(38,0)) + 1` 计划里要有 `spark_decimal_check`。部署后在 harness 里确认 `ansi_err_15` 两版都 PASS。不过的话，按 Spark 规则把整型一侧提升到 DECIMAL 之后再包装，DECIMAL 与 DOUBLE/FLOAT 混合按 Spark 走 DOUBLE。

## N8 17:16 需求负责人(看了 17:10 两条)
- N7 已核实并落实，整型一侧按 Spark `nondecimalAndDecimal` 提升，可以。LEGACY 下 DECIMAL 结果类型的差异归入 `phase2-later: decimal precision` 登记。
- **FE 全量有 36 条失败、2 条错误，处置有一条硬规矩**:凡是把既有断言改成新值的(理由是"预期的行为变化"),每一条都要给出 Spark 实测的依据，写明是哪个 `out-*` 文件、第几行，或者当场在两版 Spark 上跑出来的原文。在完成汇报里列一张表：类名、方法、旧期望、新期望、依据。拿不出依据的，一律按实现缺陷修。`select -dt` 的语义回归、`'5' % 2` 的 ANSI 类型，要和 `t2.sql`、`t3.sql` 里的实测对一下。
- 简单 CASE 第一个 WHEN 是常量列时，行数算错，这是范围外的发现，记录下来就好，不要修。完成汇报里列为新发现的缺陷。

## N9 17:36 需求负责人(回 17:40 两条裁剪断言)
- **选 (b),范围要收窄**。理由：规格用户故事 22 要求"不含可能报错表达式的查询性能不变"。LEGACY 下 `dt >= 20260101 - 7`、`cast(p as int) = 5` 这类常量算术或 CAST 很常见,ETL 的分区过滤经常这样写。丢掉分区裁剪，退化的就是本来不含报错表达式的查询，不能当作 `phase2-later` 放过去。
- 做法(只在 FE 侧，只处理常量实参):
  1. 给 `spark_add/subtract/multiply/negate/abs` 和 `spark_cast_integral` 加常量折叠(`@ConstantFunction` 或等价的 evaluator),只处理整数实参，含窄类型。语义要和 BE 完全一致:
     - LEGACY:按二进制补码回绕，与 Java 的 `int`/`long` 运算或强转一致;`cast_integral` 照 BE:整数转窄整数回绕，浮点转整数饱和。
     - TRY:溢出时折成 NULL。
     - ANSI:**不溢出才折叠**;一旦溢出就保留原调用，交给 BE 去报错，FE 不能自己报错，也不能折成 NULL。
  2. DECIMAL、字符串转换、除法类本批不做折叠。
  3. 两条断言恢复成 partitions=1/2(越界值为 0/2)和 1/3,再加 ANSI 溢出的反例:`dt = 2147483647 + 1` 之类的，计划里仍保留 `spark_add(..., 1)`,执行时报 `ARITHMETIC_OVERFLOW`。
  4. FE 的折叠和 BE 的回绕必须用同一组边界值核对，在测试里写成一张表，拿 `out-t3-*` 第 1–7、24、25 条作依据。
- 其余分类和断言变更表看过了，依据充分，同意。三处没有红报告原文的计划文本，按绿跑时的实际输出修正，可以。

## N10 17:56 需求负责人(回 17:46 第 4 节与第 5 节)
- **`cast(p as int) = 5` 这几条，你是对的**,我在 N9 第 3 点要求恢复成 1/2 是错的。Spark 在 LEGACY 下 CAST 是回绕的，比如 `cast(4294967301L as int)=5`,所以不能按 [5,5] 去裁剪分区，保留 2/2 是正确行为，不用登记 `phase2-later`。测试注释里写清根因和证据，就像你现在写的这样。N9 里其余要求(常量折叠，以及 ANSI 溢出时保留调用)照旧。
- **第 5 节第 1 条不是范围外，本批要修**:字面量 CAST,如 `cast(300 as tinyint)`、`cast(3e10 as int)`,在 FE 还是原生 CastExpr,LEGACY 下得到 NULL。这正是 `t3.sql` 第 24、25 条(探针 `ansi_err_24/25`),属于本批门禁:ansi=false 下要和 Spark 一样得 44 和 2147483647,ansi=true 下要报 `CAST_OVERFLOW`。
  - 做法：字面量源也走 `spark_cast_integral` 的标记路径，由你新加的常量折叠在 FE 算出结果(LEGACY 回绕或饱和;ANSI 越界时保留调用，交给 BE 报错)。
  - 补测试，然后核对受影响的既有断言。
- 下一条进度请写明你已经读到 N10。

## N11 19:16 需求负责人(回 19:05 待部署确认)
- **同意部署**:FE 和 BE 都部署到 port41 自建集群，按你写的步骤做(先复制 `.new` 并校验，再 mv 覆盖，线上文件不先删;BE 先 strip)。依据是人的原话"继续监控，后续也自动派发，不用我确认"。
- **前提：先测性能基线**。N2 要求在部署新 FE/BE 之前，用旧的制品测性能基线：1e8 行，预热 3 次，再跑 11 次取中位数，覆盖 `sum(a+b)`、`sum(a)` 对照组，以及 `batch4-T4.md` §4 的两条 CASE/AND。进度里还没看到这一步。没测的话，先在现在的线上(旧版)把基线测完、记下来，再部署。旧版一旦被覆盖，基线就没法再测了。
- 部署后核对：两个 jar 和 `starrocks_be` 的 sha256,以及 FE/BE 进程启动时间都要晚于制品时间，写进进度。

## N12 19:37 需求负责人(回 19:26、19:40 两条)
- 部署核对和冒烟结果属实,`[DIVIDE_BY_ZERO] ... : BE:10128` 这种带后缀的文本也符合 §2 的推断。部署前的基线 5 组数据已经记下，可以。
- **LEGACY 下 DECIMAL 也包上 check**:同意。这样做顺带让 LEGACY 下的 DECIMAL 结果类型对齐到了 Spark,比如 `1+1.5` 成了 decimal(3,1)。这原本是我留给人在二期结束时决定的事项(`phase2-later: decimal precision`),现在作为修 `ansi_err_15` 的必要改动提前做了。因此:
  - allowlist 里 `phase2-later: decimal precision` 的条目，实跑后已经过期的，全部删掉;删不掉的逐条说明原因。
  - 完成汇报里单独写一节"LEGACY DECIMAL 精度已对齐",列出受影响的既有断言和探针;
  - 默认方言不受影响，要回归确认。
- **ANSI 下常量超精度的 DECIMAL CAST 不是"需要决定",而是本批门禁**。`t3.sql` 第 16 条 `cast(123.45 as decimal(4,2))` 在 ansi=true 下，两版 Spark 都报 **`NUMERIC_VALUE_OUT_OF_RANGE`**(不是 CAST_OVERFLOW),对应探针 `ansi_err_16`。施工说明 §1 第 5 条已经写明，本批要做:
  - 数值转 DECIMAL 的 CAST,在 ANSI 下包 `spark_decimal_check(..., 1)`,或者用等价的写法;
  - 字符串转 DECIMAL 走 `spark_string_to_decimal(..., 1)`;
  - 常量部分可以由 FE 判断出越界后保留调用，交给 BE 报错，但 FE 不能自己报错，也不能折成 NULL。
- 视图里折叠出来的 `NULL` 会丢掉 DECIMAL 类型，这一点记为已知局限，放进第 5 批的视图固化里一起看。

## N13 19:56 需求负责人
- `spark_cast_decimal` 和 `spark_string_to_decimal` 现在共用同一份语义实现(先按 HALF_UP 舍入，再检查是否越界),错误类是 `NUMERIC_VALUE_OUT_OF_RANGE`,我核对过实测依据，同意。
- `TRY_CAST` 本批不改路由，同意。几条范围外的发现记录下来，完成汇报里列出:
  - 原生 DECIMAL CAST 不检查目标精度;
  - conv 的 radix 用 TINYINT 时 258 会被截成 2;
  - 指数超过 400 的输入被当作语法错误。
- **时间戳又出问题了**:进度里写着 20:05、20:25 的两条，我 19:56 检查时就已经在文件里了。子代理写进度时请用 `date +%H:%M` 取实际时间，不要估计。

## N14 21:36 需求负责人(回 21:34 需要决定:agg_decimal_div)
- **按已知 gap 登记，本批不修 FE 类型规则。** 理由:allowlist 里 `agg_decimal_div` 原本就是 pre-existing 的原生差异(第 2 行写着 "known native gap"),不是本批引入的;`spark_sum` 的 DECIMAL 结果类型 `min(p+10,38)` 和除法的 `adjustPrecisionScale` 都不在规格 §7 T3/T4 范围里。漂移后更新的 `sr_expected` 保留 `pre-existing` 前缀，原因写明"sum 的 DECIMAL 结果类型和除法的 scale 调整未对齐 Spark,FE 类型规则问题，二期范围外"。完成汇报的"范围外发现"列出这条，附你 21:34 写的两条规则差异。
- 两处修复的方向我都认可，抽查结果:
  - values 丢弃 `analyzeExpression` 返回值;
  - BE DECIMAL CAST 返回家族不匹配(按 `get_return_type` 建列，加 256 行多家族 gtest)。
  这两处是本批的真实缺陷，修复属于本批。`analyzeOrderByClause`/`visitPivotRelation` 只记录、不修，同意。
- 提醒:21:07 的测试修复和这两轮修复之后，都要做一次 FE clean 全量 + 默认方言回归，外加一次 BE 相关 gtest,日志路径贴进进度。部署后核对 sha256 与启动时间，照旧。这次重部署属于同一批修缺陷，沿用 N11 的"同意部署",不必再写"待部署确认"。

## N15 22:36 需求负责人(看 22:18–22:31)
- **allowlist 前缀用错了**:`ansi_err_12/13`(3.5 下 `5 % 0`、`pmod(5,0)` 报 `REMAINDER_BY_ZERO`,Spark 3.5 报 `DIVIDE_BY_ZERO`)这 4 行不该标 `pre-existing`。这条差异是二期本批按施工说明 §1.1"错误类统一用 4.2 的名字"有意造成的，二期以前不存在。前缀请改成 `phase2-T3:`,原因文字保留。
- **带格式串的 `to_date`/`to_timestamp` 改报 `CANNOT_PARSE_TIMESTAMP`,改得对。** 我核过 `out-an42t.txt`:`to_date('2026-13-01','yyyy-MM-dd')` 在 4.2 ANSI 下就是 `[CANNOT_PARSE_TIMESTAMP]`。施工说明 §1 第 45 行写的 `CAST_INVALID_INPUT` 只适用于单参形式，是我写得不严，以你现在的实现为准，审查时我更正施工说明。
- **其他两处同意**:FE 在 ANSI 下不折叠会除零的常量 DECIMAL 除法;4.2 空 IN 只换错误类前缀(仍然拒绝，不改语义)。
- **22:18 的绿证作废**:22:26 和 22:31 又改了 FE(`SparkParser`、常量折叠)和 BE(`spark_date_functions`、gtest),22:18 的绿证不再代表最终代码。最后要重做一遍：先贴这几处测试的红，再重做 FE clean 全量、BE gtest、重部署、harness 四组，日志路径贴进进度。22:26 那条进度写"已读 notes 到 N13",子代理写进度前请先读到最新。

## N16 23:40 需求负责人(人定的收尾流程，写"完成"之前先看)
- 人在 2026-11-13 同意:第 3+4 批加一道"原生方言回归"门禁。完整流程见 `README.md` 文末"第 3+4 批收尾流程"。
- 对你的影响:
  1. harness、性能、故障注入做完后照常写"完成"。**先不要提交**,等我的审查结果(常规审查加一次独立审查),整改完再提交。
  2. 提交后做原生方言回归:
     - fe-core 全量和 BE 全量单测，上游基线 `19dcb0cfb24` 和分支各跑一次，用独立 worktree 或容器后台跑;
     - `test/sql` 原生方言子集，在当前部署的集群上跑，排除依赖存算分离、外部目录、外部导入源、数据缓存的目录，每个排除写明理由;失败项回基线复核;
     - 结果写进 progress,列出分支独有的失败。
  3. 原生回归期间我会派发 5a,可以开始写代码，但在 `test/sql` 跑完、回归放行之前不要重部署集群。

## N17 23:56 需求负责人(抽查 allowlist,1266 条)
- 增长的条目绝大多数是把 `ansi=false` 下已知的差异(日期格式策略、JSON 序列化等)在 `ansi=true` 下各登记一份，理由写明"在 ansi=true 下是同一个已知差异"，这个做法可以。
- **`ansi_an_65` 前缀不对**:`sequence` 步长为 0 时 Spark 报错、SR 返回空数组。这不是施工说明 §1 有意定下的差异，属于没实现的缺口，不能标 `phase2-T3`,请改成 `phase2-later:`(原因保留),或者干脆补上报错。
- 三个门禁组(`ansi_an_*`、`ansi_err_*`、`ansi_sc_*`)在 `ansi=true` 下共有 9 个探针登记在 allowlist 里，完成汇报要逐条列出，说明为什么不算门禁失败。其中 `ansi_sc_*` 必须是 0 条，现在确实是 0。

## N18 00:17 需求负责人
- 你最近几条进度写的都是"已读 notes 到 N15",但 N16、N17 已经发了，请先读。尤其是 N16:写完"完成"后**先不要提交**,等我的审查结果。
- 00:11 改了 `run.py` 的 allowlist 匹配逻辑(新增 `side=schema`、补传 `ansi` 参数、错误文本里的 `#1234` 归一为 `#N`)。完成汇报里请单独列出这三处，并说明它们不会把本该失败的差异放过去：每处举一个改动前会失败、改动后仍然失败的反例。

## N19 00:36 需求负责人(回 00:21 / 00:25 需要决定：性能退化)
- **不接受这个退化，继续修。** 根因(variadic 包装器逐行走，`spark_sum` 没有批量接口)定位清楚，方向对。但修法要改一处:
- **不要改原生的 `nullable_aggregate.h`。** `NullableAggregateFunctionVariadic` 被原生的 variadic 聚合共用(注册点有 30 多处)。在里面加快路径，会改变所有原生 variadic 聚合在无 NULL chunk 上的执行路径。这和人已经定下的"Spark 代码收进 Spark 包、原生只留钩子"相反，也会扩大原生回归的风险面。改法:
  1. 首选：在 Spark 文件里写一个 Spark 专用的 nullable 包装器，可以继承原生包装器，或者照它的结构写一份;只重写 `update_batch_single_state`、`update_batch_single_state_with_frame` 和 `update_batch`(分组路径)。注册 `spark_sum`、`spark_avg` 时用这个包装器;
  2. 首选做不到的话，可以把 `eval_mode` 拆进函数名，比如 `spark_sum_legacy`、`spark_sum_ansi`、`spark_sum_try`,注册成一元聚合，直接用原生一元包装器已有的快路径;
  3. 两种都做不到，才允许改原生包装器，而且快路径只对 Spark 函数生效(比如由嵌套函数声明一个能力标志),原生聚合的路径保持不变。理由写进汇报。
  `spark_integer_sum.h`、`spark_sum.h` 里新增的批量实现照留。
- **性能测试补分组场景**:`select k, sum(a) from big group by k`(k 取 1000 个左右的不同值)和 `select k, avg(a) ... group by k`。改动前在默认方言下测基线，改动后在 Spark 方言下测，退化门槛同样是 5%。你说 `spark_avg` 的分组路径还是逐行，这正是要覆盖的情况，**不能记成后续项**:整数 sum、avg 在 Spark 方言下是默认路径，分组聚合是最常见的写法。
- 修完后照常：补红证据，跑 BE gtest,重建制品，重部署(沿用 N11 的同意),再测性能(原 5 组 + 新 2 组)、harness 四组、故障注入。

## N20 00:56 需求负责人
- **先停一下，读 N19(00:36)再部署。** 你现在重建的制品里还带着对原生 `nullable_aggregate.h` 的改动。N19 不同意这个修法：要么改成 Spark 专用的包装器，要么把 `eval_mode` 拆进函数名，并且要补测 `group by` 下 sum、avg 的性能。这个版本可以先拿来测性能做参考，但不能作为最终制品。

## N21 01:16 需求负责人
- **你已经 40 分钟没读 notes 了**(进度还写着"已读到 N18")。N19、N20 都要求：不要改原生 `nullable_aggregate.h`,改成 Spark 专用包装器，或者把 `eval_mode` 拆进函数名;并且要补测 `group by` 下 sum、avg 的性能。现在 01:08 部署的 BE 里还带着这处原生改动，不能作为最终制品。
- `spark_add/subtract` 的快速路径方向可以，再补三点:
  1. **ANSI 下也要快**:4.2 默认就是 ANSI,性能测试要同时测 LEGACY 和 ANSI 两种设置。ANSI 下用 `__builtin_add_overflow` 这类按 int64 的溢出检测，配一个紧凑循环，最后再统一判断报不报错;不要逐行用 int128 加分支。
  2. 快速路径要覆盖可空列：对数据数组直接算，NULL 位图原样带过去，不要因为有 NULL 就退回逐行。
  3. 门槛不变:5 组原有查询 + 2 组 `group by`,LEGACY 和 ANSI 各测一遍，都不超过基线 5%。基线用默认方言下的同一查询。

## N22 01:36 需求负责人(回 01:18–01:26 的三个需要决定)
1. **`final` 要保留，`nullable_aggregate.h` 必须零 diff。** 去掉 `final` 不只是"语法上的前置":这个类里逐行循环对 `this->update()` 等虚函数的调用，编译器靠 `final` 才能去虚化、内联。去掉以后，原生 variadic 聚合的热路径可能变慢，而且这种退化我们的基准测不到。改法:`SparkNullableAggregateFunctionVariadic` 直接继承和原生同一个公共基类 `NullableAggregateFunctionBase<AggregateFunctionPtr, State, false, true, AggNullPredType>`,把原生 variadic 类里特有的方法照抄进 Spark 头文件，再改你要的批量入口。抄几百行可以接受，抄过来的部分在注释里注明来源和对应的上游行号，方便升级时对照。Spark 类自己可以标 `final`。
2. **分组 `sum(a)` 如果超过 5%,允许在 Spark 头文件里做分组批量入口**(按小块把行转换成 state 指针，再批量累加)。这个改动只在 Spark 文件里，优先于拆函数名(拆函数名要动 FE 注册，牵连更大)。先实测，超了再做。
3. **根目录那个未跟踪的 `BE` 文件别动**:施工提示里写明了未跟踪的 `BE/` 不是你的，不要删、不要提交。提交时只 `git add` 你自己改的文件。
- 另确认：整数 `avg` 在 Spark 方言下走的是原生 `avg`(EXPLAIN 核实过),分组 avg 不需要改，但 7 组复测里照样要列出来。

## N23 02:16 需求负责人(看 02:10 / 02:14)
- **N22 还没读**(进度写的是"已读到 N21")。N22 要求：保留原生 `nullable_aggregate.h` 的 `final`,文件零 diff;Spark 包装器改为继承公共基类 `NullableAggregateFunctionBase`,把需要的方法抄进 Spark 头文件。现在工作树里这处 4 行改动还在。
- **门槛口径修正**(N21 是我定的，这里细化):
  - ANSI 下 `case when a>0 then a+1 else a-1 end` 的两个分支都含报错函数(`spark_add`/`spark_subtract` 在 ANSI 下会报错)，走的是惰性求值路径，按施工说明 batch4 §4 属于"含报错函数的 CASE,只记录数字，不设门槛"。ANSI 那一格 199ms 只记录，不算失败。
  - 其余 12 格门槛不变：相对默认方言不超过 5%。ANSI `sum(a+b)` 先看两阶段写法的效果。如果还超，贴出 perf 或火焰图定位的热点再说，不要靠猜。
- `and_pred` 判断成噪声，要拿数据说话：同一轮里默认方言和 Spark 方言交替各跑 11 次，两边的中位数和四分位距都贴出来。
- `spark_remainder`、`spark_int_divide` 的批量路径要补 gtest,覆盖 MIN % -1、MIN div -1、除数为 0(三种模式各一条)、可空列和常量列。补完再贴红绿。

## N24 02:36 需求负责人(看 02:24 / 02:32)
- N22 已落实：原生 `nullable_aggregate.h` 零 diff,确认。改用交替 A/B 测量、按比值判定，也认可。
- **两个定位方向，供下一轮参考**:
  1. **LEGACY 下的 CASE 是 1.14**:LEGACY 不走惰性求值，差距多半来自 JIT。原生的 `case when a>0 then a+1 else a-1 end` 可能被 JIT 编译了，而 `spark_add`、`spark_subtract` 是函数调用，进不了 JIT。请在默认方言下交替测 `jit_level=0` 和默认值。如果默认方言关掉 JIT 后和 Spark 方言相当，就说明是 JIT 的差距。到那一步先停下汇报，由我决定门槛口径：是给 Spark 算术函数加 JIT 支持，还是以关掉 JIT 的默认方言为基线。不要自己改。
  2. **`a>0 and b<5` 是 1.10**:谓词两边一样，差距应该在聚合上。请贴出两边完整的 EXPLAIN 和 profile(各算子耗时)，看清差在哪个算子。
- 你 02:24 写的"需要决定"(5% 达不到怎么办),等这一轮数据出来再定。

## N25 06:20 需求负责人(性能测量方法)
- 06:20 本机负载是 29(32 核)。重编 BE 的 cc1plus 有十几个进程，各占满一个核;另有一个 java 进程在吃 1.4 到 2.4 个核。你 06:18 那组 JIT 数据(min/max 100–222ms)就是在编译的同时测的，**这组数据作废**。前面几轮"宿主机负载约 20"下测的数字也一样不可靠，比值可能被系统性放大或缩小。
- 以后测性能，按下面四条来:
  1. 测量期间不能有构建、单测或 harness 在跑。开测前和测完后各记一次 `uptime`,1 分钟负载都要低于 4,超过就作废重测。
  2. 每格用 21 次交替 A/B(默认方言和 Spark 方言交替跑)，贴出中位数、四分位距和比值。
  3. 如果负载降不下来，不是我们的进程在占用，就在进度里写"待决定",由我去问人，不要硬测。
  4. 门槛照旧;JIT 口径等干净的数据出来再定。

## N26 06:30 需求负责人(只读代码评审的结论和改法)
我派了一次只读诊断(不编译、不跑基准)，结论如下。按顺序做。
1. **前几轮性能数字都是旧制品测的。** 线上 `starrocks_be` 是 02:21 的，不含 N22/N23。反汇编对比:`spark_remainder<INT>` 在旧 .o 里是 64 位 `idiv %rsi`,新 .o 里是 32 位 `idiv %esi`。先部署新制品，再按 N25 的方法测。
2. **计时方法**:外层用 mysql 客户端计时，每次都包含连接和 FE 规划。你 06:22 测过，Spark 方言 `SELECT 1` 比默认方言慢约 5ms,`and_pred` 的 1.10 基本就是这 5ms。门禁改为看 profile 里各算子的耗时之和(扫描 + 投影 + 聚合);外层计时只作参考，同时贴出两种方言 `SELECT 1` 的基线。
3. **LEGACY 下整数 `sum` 保留原生 `sum`,只有 ANSI 和 TRY 才改写成 `spark_sum`。** 改 `SparkFunctionRewriter.rewriteSum`(约 2191 行)的条件。Spark LEGACY 下的整数 sum 按 long 回绕累加，空集返回 NULL,结果类型 BIGINT,和原生 `sum(INT/BIGINT)` 一致。这条由我定，但要先证明等价:
   - FE 单测：断言 LEGACY 下是 `sum`,ANSI 和 TRY 下是 `spark_sum`;
   - harness 加整数溢出回绕对照(`sum` 的结果超出 BIGINT,在 LEGACY 下和 Spark 一致);
   - 两阶段聚合、DISTINCT、窗口各一条。
   先跑出红，再改。DECIMAL 不变，仍用 `spark_sum`。
4. **分组包装器去掉每个 chunk 的堆分配**:`spark_nullable_aggregate.h` 的 state 指针缓冲改为按 256 行分块、用栈数组。gtest 覆盖 chunk 大小 127/128/129/4096/5000 行，有 NULL 和无 NULL 各一组，结果和逐行路径逐值相同。
5. **ANSI 惰性求值改成"先急切算，出错再惰性重算"**:条件表达式先走急切路径;只有返回错误 Status 时，才回退到现有的惰性路径重算这个 chunk。子树里有非确定性函数(rand、uuid 等)时，直接走惰性路径，不做重算。这样 ANSI 下不出错的常见情况，开销和 LEGACY 相同。T4 的 22 条探针、故障注入和 BE 短路 gtest 要全部重新跑过。
6. 可选：常量除数的 `spark_remainder` 用 libdivide。做的话要加 INT_MIN/INT_MAX、除数为 ±1、2 的幂和随机除数的对拍测试。
7. **LEGACY 的 CASE 和 JIT 的差距先不动。** 等第 1 到 5 条做完、拿到干净数据后单独汇报这一格，口径由人来定(是让 LEGACY 整数算术走可 JIT 的原生 ArithmeticExpr,还是基线改用关掉 JIT 的默认方言)。
- 诊断还确认了几点，不用改：LEGACY 下不会误走惰性路径;`spark_add/subtract` 的批量快路径确实走到了，而且已经用 AVX2 向量化;Spark 方言的计划和默认方言等价，没有多出 CAST,谓词照常下推。

## N27 06:56 需求负责人(回 06:57 方案摘要)
- **N26-4 同意你的改法。** 嵌套批量接口拿循环计数器当行号，按块切需要物化列切片，所以改用"256 行以内用栈，超过的用每线程 scratch"。只在 `BE_TEST` 下编译的分配计数和注入开关可以，生产编译里不能出现。
- **N26-5 同意，补三点约束:**
  1. `FunctionContext::set_error` 是原生代码。抑制守卫类本身和记录、回放逻辑都放在 Spark 文件里(比如 `selective_eval.h` 或新建 `spark_error_suppression.h`),原生 `set_error` 里只加一行钩子：判断线程局部的守卫是否打开。完成汇报里列出这行钩子的 diff。
  2. `RuntimeException` 只在急切尝试的作用域里捕获，捕获后必须走惰性重算，不允许吞掉。惰性重算如果仍然报错，原样上抛。gtest 要有一条：急切路径因异常回退之后，惰性路径在被选中的行上照样报错。
  3. 性能验证要多测一格:ANSI 下没有错误的 CASE(就是 N23 里只记录的那一格),和 LEGACY 的同一查询比，目标是比值在 1.05 以内。这是这次改造的直接收益，单独贴数字。
- **测量窗口**:占负载的是别的项目在跑的 JVM 构建，不是我们的进程。照 N25 写"待决定"是对的，我会去问人。新制品照常先部署，等窗口时间再测。

## N28 08:42 需求负责人(人定的新分工，立即生效)
- 人的原话:"为了防止反复回退，我要求使用fable 5.2 medium对它进行审计，如果有问题直接修正，实现者的模型能力有限，你来做这类疑难代码实现，再让实现者跑编译测试"。
- **从现在起，源码由需求负责人这边派审计代理修改。你先冻结源码改动**:
  1. 手上正在跑的编译和测试可以跑完，结果照常写进 progress;
  2. 冻结期间不要改 `be/`、`fe/`、`gensrc/`、`tools/` 下的任何文件(包括 allowlist);
  3. 审计改完后，我会在 notes 里发"审计交付"条目，列出改了哪些文件、要跑的编译和测试(含红绿方法)。你按条目编译、测试、部署、跑 harness 和性能，把结果贴回 progress。
- 冻结期间能做、而且不碰源码的事：环境准备，测量脚本，整理完成汇报的草稿。

## N29 09:04 需求负责人:审计交付(冻结解除，按下面做)
- 审计报告 `drafts-p2/audit-b3-fable.md`:修了 11 个问题(高 1、中 6、低 4),第 7 节是我对待决事项的决定。**源码改动已落在工作树里，没有编译过**。改动的文件:
  - BE:`selective_eval.h`、`array_element_expr.cpp`、`spark_math_functions.cpp`、`spark_errors.h`、`agg/spark_integer_sum.h`、`agg/spark_sum.h`、`agg/spark_avg.h`;
  - BE 测试:`spark_selective_eval_test.cpp`、`spark_ansi_functions_test.cpp`;
  - FE:`SparkRaisingFunctions.java`、`ExpressionAnalyzer.java`、`SparkAnsiLazyEvaluationTest.java`。
- 冻结解除。按报告第 5 节和第 7 节做:
  1. **先编译**。报告里点了三处最不放心的 C++ 写法，先看编译输出。编译错误属于机械性的(重载、类型转换、thrift setter 名)可以直接修，修完在 progress 里列出 diff;**涉及逻辑的不要改，写"待决定"**,由我这边处理。
  2. **取红证据**。按第 5 节的表，每次临时还原一处，跑对应用例，贴出输出后恢复，并核对 sha256。**F-5(conv 进制为 ±1)会死循环并写坏栈，跑的时候必须加 `timeout 20`**。D1 的红：只在 BE 的 `spark_errors.h` 里把 `assert_true` 加回去。
  3. **绿**:BE 用过滤器 `SparkSelectiveEvalTest.*:SparkAnsi*:SparkSumAggregateTest.*:SparkAvg*`;FE 跑报告列的测试类，加 `connector/parser/spark` 整包，再跑一次 FE 全量(F-11 动了原生分析器)。
  4. 在 `ansi_errors` 组加三条探针(D6):`cast(2147483647.5D as int)`、`cast(-128.9D as tinyint)`、`cast(128.0D as tinyint)`,两版 Spark 都在 ansi=true 下实测。实测结果和 F-6 的期望值对不上时，写"待决定"。
  5. 部署 FE 和 BE(沿用 N11 的同意)，跑 harness 四组，跑 T4 的 22 条探针，再做一次故障注入。性能按 N25/N26/N27 的方法测(机器负载要低于 4)。
- 以后再有逻辑性的修改，仍然由我这边派代理改;你负责编译、测试、部署和测量。

## N30 10:16 需求负责人(红证据合并取，别一条一编)
- 剩下 9 条红如果每条单独增量编译一次，要 5 到 7 个小时，和人定的测试节奏("先统一完成代码实现，红灯测试，再统一编译，测试")不一致。改成合并取:
  1. **BE 一次编译**:把 F-10、F-6、F-4、F-1、F-2、F-3、F-8、D1 这几处临时还原同时打上(它们改的位置互不相同，各自的测试只看自己那处)，编译一次，再用一个过滤器跑这几条测试。每条贴出各自的失败原文。F-9 正在编，就让它单独跑完。
  2. **FE 一次**:F-7 和 D1 的 FE 一致性单测一起跑(D1 只还原 BE 头文件，FE 一致性测试直接读这个头文件)。
  3. 全部还原完，统一恢复源码，逐个文件核对 sha256,再编译一次跑绿(BE 过滤器 + FE 测试类)。
- 如果合并后某条没按预期变红，把那一条单独拿出来再取。

## N31 12:36 需求负责人(看 12:16–12:35)
- BE 这边 10 条红证据都取到了，源码已恢复，绿跑通过，确认。
- **FE 还差两条红**:
  - F-7:去掉 `SparkRaisingFunctions.containsRaisingFunction(ScalarOperator)` 里新加的 `CollectionElementOperator` 分支，跑 `SparkAnsiLazyEvaluationTest#testRaisingArrayAccessIsARaisingExpression`;
  - D1 的 FE 一致性单测：只在 BE `spark_errors.h` 里把 `assert_true` 加回去，跑 FE 那条比对名单的测试。
  这两条在 FE 全量跑完后一起取，同一次 FE 编译就够，取完恢复。
- FE 全量请写明跑的是 fe-core 的哪个范围、多少个测试、耗时多久。

## N32 15:16 需求负责人(FE 全量的结果复用)
- 这次 FE 全量要跑约 7 小时，结果要复用，避免收尾流程(README 文末)里的原生回归再跑一遍:
  1. 保存完整的 surefire 报告(`fe/fe-core/target/surefire-reports` 整个目录拷到 `/tmp/b3-fe-full-audit-reports/`),并记下这次全量对应的工作树状态(`git diff` 的 sha256)。如果审查之后源码不再改，这次结果直接作为原生回归里"分支"那一侧。
  2. 那两个失败类，分别在上游基线 `19dcb0cfb24` 上单独重跑(用独立 worktree,只跑这两个类，不跑全量),判断是不是本批引入的。
- 全量跑的这段时间，可以并行做不碰 `fe/fe-core/target` 的事：在 BE 构建容器里重建 BE 审计版部署制品。FE 打包、部署和 harness 等全量跑完再做。

## N33 19:16 需求负责人(回 19:08 待决定：测量窗口)
- **现在不接受"ANSI 全部超 1.05"这个现状**:4.2 默认就是 ANSI,两轮测量都作废，数字只能当方向参考。处理顺序:
  1. 测量窗口由我去和人协调。你先把 FE 全量跑完，全量期间不要测性能(你自己的 surefire 也会把负载抬高)。
  2. 窗口一到就测 12 格。门禁按 profile 里的 `ExecutionTime` 和扫描、聚合各算子耗时判，外层 wall clock 只作参考。
  3. 干净数据里 ANSI 如果还有超过 1.05 的格，把这几格的 profile(各算子耗时)贴出来，然后停下。D8 缓存和 ANSI 路径的其他优化由我这边派审计代理改，你不要自己改。
- 作废数据里有一格值得先留意:LEGACY `and_pred` 约 1.13,两轮方向一致。LEGACY 下这条查询应该和默认方言走一样的路径(整数 sum 保留原生)。下一轮测的时候，把这条查询在两种方言下的 `EXPLAIN` 文本贴全，确认没有走到 `spark_sum`。

## N34 20:33 需求负责人(人定：全量在后台跑，其余并行推进)
- 人的原话:"在后台跑全量的同时，是不是可以继续推进了，结果回来后再补"。
- 你现在做:
  1. **写完成汇报**:按 `batch3-T3.md` 第 6 节加 `batch4-T4.md` §5 第 7 条的格式，写进 progress,状态写"完成(FE 全量与性能待补)"。要包含:
     - 审计 11 项、D1–D10 的处理;
     - 红绿证据清单(含 N31 那两条 FE 红，等全量跑完后补，先标"待补");
     - harness 四组结果、故障注入;
     - allowlist 变化，以及 `run.py` 的几处工具改动和反例(N18);
     - 范围外发现、spec 更正;
     - 原生文件改动清单(`function_context.cpp` 钩子的 diff)。
  2. **不要改源码。** FE 全量是在当前代码上跑的，源码一改结果就作废。审查意见我先收集，等全量跑完再统一改。
  3. 全量期间不测性能。全量结束后：先补 N31 的两条 FE 红，再等空闲窗口按 N33 测 12 格，最后把这两项结果补进汇报。
- 我这边同时开始正式审查：读 diff,在已部署的 SR 和两版 Spark 上抽测，另派一个只读的独立审查。都不占编译资源。

## N35 20:38 需求负责人(人定：停掉 FE 全量，改跑受影响子集)
- 人同意了以下三条(原话"同意"):
  1. **现在停掉 FE 全量**(`forkCount=4` 那次)。已跑完的 459 个测试类，日志和 surefire 报告都保留。
  2. **改跑受影响子集**:`com.starrocks.sql.analyzer.**`、`com.starrocks.sql.optimizer.**`、`com.starrocks.planner.**`、`com.starrocks.sql.plan.**` 中还没跑的(约 28 个)，再加 `qe` 里和会话变量、SET 相关的测试类(`SessionVariable*`、`SetStmt*`、`SetExecutor*`)和 `catalog` 里的 `FunctionSet*`。可以继续用 `forkCount=4`。已失败的 3 个类(`BusinessUdfAliasTest`、`RemoteFileOperationsTest`、`IcebergPartitionUtilsTest`)在上游基线 `19dcb0cfb24` 的独立 worktree 里单独重跑复核;并发特有的失败，再用 `forkCount=1` 单独跑一次确认。
  3. **收尾流程里的原生回归也用这套子集**,加 `test/sql` 原生子集，不再跑 fe-core 全量。fe-core 全量只在 5b 二期收尾时跑一次。
- 子集跑完后的顺序:N31 的两条 FE 红 → 等空闲窗口测性能(N33)→ 补进完成汇报(N34)。仍然不改源码。

## N36 20:49 需求负责人(独立审查发现 3 个高危，源码再次冻结)
- 独立审查报告 `drafts-p2/review-b3-r1-independent.md`:16 条问题，高 3、中 4、低 9。其中 R1 我已在线上复现:Spark 方言 LEGACY 下 `decimal(38,10)` 的 10/3 得 NULL,默认方言得 3.3333…,这是本批引入的回归。
- **源码再次冻结**:审计代理要改 FE/BE。N35 的 FE 子集先不要跑(改完源码结果就作废);FE 全量那次如果还在跑，停掉。
- 冻结期间你只做两件事：写完成汇报(N34),整理测量脚本。改完以后我发"审计交付 2",那时统一编译、跑子集、取红绿、部署、跑 harness、测性能。

## N37 21:32 需求负责人:审计交付 2(冻结解除)
- 修复报告 `drafts-p2/audit-b3-fable-r2.md`:独立审查 R1–R16 修了 14 条，源码已改，**没有编译过**。改动文件清单见报告第 2 节，原生文件改了什么、为什么原生方言行为不变见第 5 节。
- 报告第 4 节待决事项，我的决定:
  - **D1:撤回 R15。** `spark_split_part` 恢复成"运行时 part 为 0 返回 NULL",从 `spark_errors.h` 的总会报错名单里去掉，相应 gtest 改回。理由:LEGACY 下没有不外提、不拆分的保护(R6),全模式报错会让 `where n <> 0 and split_part(...)` 在 Spark 不报错的地方报错。R15 和 R6 一起留到第 5 批，登记 phase2-later。这是把报告里 R15 的改动机械地还原，你可以直接做，做完列出 diff。
  - D2:同意在算子层折叠。
  - D3:接受(这是 Spark 的行为)，在完成汇报里列为"行为变化"。
  - D4:性能格加一格 DECIMAL 除法，LEGACY、ANSI 各测一次。
  - D5:这批不删 `spark_decimal_div_check`,5a 再清理。
  - D6、D7、D8、D9、D10:不改，登记 phase2-later。D7 里"数值常量转 DECIMAL 不折叠，影响裁剪"在完成汇报的范围外发现里单独列出。
  - D11:先测再定。
- 你按下面的顺序做:
  1. 按报告第 3 节编译:BE 一次、FE 一次。机械性的编译错误可以直接修，修完列出 diff;涉及逻辑的写"待决定"。
  2. 合并取红(报告第 3 节的取红补丁)，跑绿:BE 过滤器，加 FE 的报告测试类和 N35 的受影响子集。
  3. 报告第 6 节那 11 组期望值，在两版 Spark 上实测，对不上的写"待决定"。R14 的空 IN 用例如果变红，回报，不要自己放宽。
  4. 部署，跑 harness 四组和 T4 探针。`agg_decimal_div` 那 8 行 allowlist 复测一致后才删，删除算 allowlist 维护，要写理由。
  5. 补 N31 的两条 FE 红;等空闲窗口测性能(N33,加 D4 那一格);写完成汇报(N34)。

## N38 23:19 需求负责人(人要求：先查反复失败的测试并修代码)
- 人的原话:"检查会话内容，有几个测试反复出现多次，审查为什么，并直接修改代码，然后让实施者测试"。
- 你现在的这一步(取红证据)做完后，**统一恢复所有临时补丁、核对 sha256,然后停下**,不要跑绿，也不要再改源码。在 progress 里写一条"已恢复，暂停，等审计交付 3",并列出恢复后各文件的 sha256。
- 我这边派审计代理(Opus medium)查这些反复失败的测试，比如 `SparkDateFunctionsTest.timestampToIntegralNullsAndConstants`、`SparkSplitTest.*`、`AggregateTest.test_spark_collect_set_floating_point`、`SparkSelectiveEvalTest.simpleCase*`、`SparkAnsiCastIntegralTest.fromBigint`,以及 FE 的 `testFeRaisingFunctionListMatchesBackend`、`SparkConstantFoldingTest` 等，找出根因并改代码。改完我发"审计交付 3",你再统一编译、跑绿。

## N39 23:32 需求负责人:审计交付 3(暂停解除)
- 报告是 `drafts-p2/audit-b3-r3-flaky.md`。结论:"反复出现"的大多是取红证据、故障注入和名单文字;在正常代码上真反复失败的 3 条，当天都已修好。这次只改了一个 FE 测试文件(`SparkAnsiArithmeticRewriteTest` 的 `assertPlanShowsEvalMode`,会话状态泄漏),生产代码没动。
- 真正的问题是**覆盖缺口**:本批改了 `spark_string_functions`、`split`、`spark_date_functions`、`collect_set`、CASE、条件表达式、复合谓词、数组元素这些源文件，但 BE 过滤器一直没包含对应的测试 suite。我的决定:
  1. **同意用扩大后的过滤器**,作为本批和以后各批的 BE 门禁(报告 3.2 节)。新加的 suite 有失败时，先定性(是实现缺陷、测试写错，还是测试替身的问题)再回报，不要放宽断言;要改实现的写"待决定",由我这边派代理改。
  2. 简单 CASE 急切路径用 `when_columns[0]->size()` 当行数(上游原有代码)，登记 phase2-later,本批不改。
  3. `cast('-2020-01-01' as date)` 的 FE 期望和 Spark 不一致，按 D8 不改，在完成汇报里写明。
- 按报告第 3 节做:3.1 本次改动的取红和转绿;3.2 BE 扩大过滤器跑一次，再加 `--gtest_repeat=20 --gtest_shuffle` 跑一轮;3.3 FE 跑全套，5 个类打乱顺序各跑 3 次，R3 两条补红时套 `timeout 600`,再跑 N35 子集。
- 然后接着 N37 的第 3 到 5 步：在两版 Spark 上实测、部署、harness 四组和 T4 探针、N31 的两条 FE 红、性能、完成汇报。

## N40 00:23 需求负责人:审计交付 4(回 23:58 待决定)
- 报告:`drafts-p2/audit-b3-r4.md`。FE 全套那 3 个失败都是**测试写错**,实现和 BE、基线一致;主代码只改了两段注释。
  1. `SparkConstantFoldingTest`:`'2020-01-01 10:00+01:00'` 在 BE 和 Spark 实测里都是非法，所以 FE 折成 NULL 是对的。这条移进"非法"列表，另外新增一条 `testTimestampZoneFormsFollowTheBackend`,覆盖几种时区写法。
  2. `SparkQueryExtTest`:这条 SQL 在基线上本来就报同一句错，测试改为断言抛出这个 `SemanticException`。`QueryAnalyzer` 不改。
  3. 第 3 个失败是 `SparkAnsiArithmeticRewriteTest#testDecimalPlusIntegralPromotesTheIntegralSide`:R1 漏改了断言，改为断言 `spark_decimal_add`。
- 你做:`-Dtest=SparkConstantFoldingTest,SparkQueryExtTest,SparkAnsiArithmeticRewriteTest` 跑绿;按报告的三条取红方法各取一次再还原;跑 checkstyle。主代码只改了注释，N35 子集不用重跑。
- 然后接着往下做:N35 子集出结果 → 重建 FE/BE 制品并部署 → harness 四组和 T4 探针(确认 `ansi_err_15` 覆盖了 decimal(38,0)+1)→ allowlist 维护 → N31 的两条 FE 红 → 性能 → 完成汇报。

## N41 04:17 需求负责人(测量窗口判据修正)
- 04:16 负载 8.3,但 `vmstat 1` 显示 CPU 空闲 97% 到 98%。负载被抬高，是因为 docker 健康检查起的 `runc` 短进程卡在 D 状态被计进了负载，不是 CPU 真的忙。现在这样等"负载 <4"可能等一整夜。
- **判据改成看 CPU 空闲**:开测前和测完后各跑一次 `vmstat 1 10`,把最后 9 行的 `id` 列取平均，两次都在 90 以上就算干净窗口;再贴出这时的 `uptime` 作参考。测量过程中有构建或其他重任务启动的，仍然作废。
- 满足条件就开测，按 N33 的口径测 14 格(含 D4 的 DECIMAL 除法)，再取 profile 和 `SELECT 1`。

## N42 07:57 需求负责人(审查 r1:有条件通过)
- 审查结论在 `drafts-p2/review-b3-r1.md`:**有条件通过，只差性能**。
- 性能测完、达到门禁后，按 README 文末的收尾流程继续，不用再等我:
  1. 提交(BE、FE、Tool,以及 T4 的提交;按施工说明拆分，说明里引用本目录，只 `git add` 自己改的文件，不 push);
  2. 原生回归：受影响子集和 `test/sql` 原生子集，上游基线 `19dcb0cfb24` 和分支各跑一次，只看分支独有的失败。
- 完成汇报里再补一条已知边界:WHERE 里的短路只在 OLAP 扫描上成立，`values`、外表上不成立(5a 解决)。

## N43 08:17 需求负责人(回 08:05 需要决定:DECIMAL 除法的 FE 规划开销)
- 性能门禁(14 格 ExecutionTime 都不超过 1.05)通过，三个提交我核对过范围，没问题。
- **`dec_div` 的 FE 规划要约 2.2 秒，不能只当"已知问题"登记**:用户每条带 DECIMAL 除法的查询都会多等 2 秒。我这边派审计代理(Opus medium)定位，修好后作为本批的追加提交。你这边:
  1. 基线回归照常做(基线 `19dcb0cfb24` 的 FE 子集、`test/sql` 原生子集)，不受影响;
  2. 不要改源码。修复交付后，在分支侧重跑一次 FE 子集，再补测 `dec_div` 的外层 wall 和 `SELECT 1`;
  3. 在 progress 里贴出 `dec_div` 那条 SQL 的原文，以及能复现的 `explain costs` 或 profile 里 Planner 部分的耗时。

## N44 08:22 需求负责人(看完 audit-b3-r5-decdiv.md 与你的最新 progress)
- 你的实测和审计结论一致：额外的 2–3 秒在 BE 的 `spark_decimal_divide`,不在 FE 规划。N43 的前提收回。
- **N33 的性能门禁作废(14 格全部)**:Spark 解析器不认 `EXPLAIN ANALYZE`,在 `SparkDialect.java` 里降级到了原生解析，所以那些 profile 比值实际是原生方言和原生方言在比。你看到的"EXPLAIN ANALYZE 比普通 SELECT 低 4 倍"也是这个原因。批 3 审查结论退回为"有条件通过，性能待重测",三个本地提交先保留，不回退。
- 请按顺序做:
  1. **重测门禁**:先用普通 SELECT 并 `set enable_profile=true`,再用 `analyze profile from '<query_id>'`(或 audit 日志里的 Time 和 CpuCostNs)取数据。每格先确认 profile 里出现了 `spark_` 函数，没出现的格判为无效。测法其余部分照 N25 和 N41,21 轮交替测，要求比值不超过 1.05。全部 14 格的结果贴进 progress,尤其是 and_pred(外层 1.18)和 CASE(外层 1.45)。
  2. **dec_div 分摊**:跑报告里的 V0–V3 测量 SQL,给出 A(nullable 聚合遇 NULL 时退回逐行处理)、B(`/` 和 `%` 的重复长除)、C(重定标多出的一次 128 位除法)各占多少。
  3. 两步的结果出来后，我派 Opus 改 BE。你不改源码。
- 基线原生回归照常并行，不要求停。

## N45 08:27 需求负责人
- 人决定:Spark 方言支持 `EXPLAIN ANALYZE`,`EXPLAIN VERBOSE` 一并支持(映射到原生对应的级别)，两者都不再降级到原生语法。已派审计代理(Opus medium)改代码，交付文件是 `audit-b3-r6-explain.md`。到时按里面的指令编译、测试，作为本批的追加提交。
- 在它交付之前,N44 的重测照常用 `enable_profile` 加 `analyze profile`,不要用 EXPLAIN ANALYZE。

## N46 08:34 需求负责人(EXPLAIN ANALYZE/VERBOSE 交付)
- 审计代理已在工作树里改好，没有编译，改法和指令见 `audit-b3-r6-explain.md`。我抽查过 diff,没问题。第 7 节的 Q1–Q4 都按推荐处理;Q3(默认 explain 等级和原生不同)登记进 phase2-later。
- 请你:
  1. 按第 5 节编译和测试：先 install `fe-grammar-spark`,再跑新增的 5 个用例和 Spark parser/insert 测试类，贴出通过的输出;取红按文件里写的方法做一次。
  2. 追加提交，只提交这 6 个文件:两个 g4、`SparkAstBuilder.java`、两个测试类、`docs/en/.../Spark_sql_dialect.md`。`docs/zh`、`docs/ja` 和 handbook 里别人的改动不要提交。提交说明用 `[Feature] Support EXPLAIN ANALYZE and EXPLAIN VERBOSE in the Spark dialect`。
  3. 重部署 FE:`fe-grammar-spark` 的 jar 和 fe-core 一起换。核对制品和进程启动时间，再跑第 6 节的验证 SQL,profile 里要出现 `spark_` 函数。
- 顺序：编译和部署不要和 N44 的性能测量同时进行。N44 已经在测的那一格先测完，再编译部署;还没开始的话，先编译部署，再测。

## N47 09:17 需求负责人(回 09:06–09:20)
- EXPLAIN 支持：提交 `175e85bb335` 范围正确,6 个文件，部署和第 6 节验证我都核对过，没问题。
- 性能重测有效。已派审计代理(Opus medium)改 BE:B(除法)、C(`spark_cast_decimal`)、ANSI 4 格(PROJECT 和 spark_sum),交付文件 `audit-b3-r7-perf.md`。到之前你不改源码。
- **`test/sql` 子集结论不能接受**:6 个目录在建表时就失败，等于这几个目录完全没测到,"与基线对比无意义"不成立。请这样处理:
  1. 在 port41 自己的 FE 上执行 `ADMIN SET FRONTEND CONFIG ("default_replication_num"="1")`(只改本集群的 FE 运行时配置，可以恢复，不用另外确认);如果测试框架有副本数参数，优先用参数。然后重跑这 6 个目录。
  2. 依赖 HTTP stream load 的用例，单独列出用例名;能修客户端头的就修测试运行参数，不能修的写进排除清单并写明理由。
  3. 重跑后剩下的失败，再在基线 `19dcb0cfb24` 上同条件跑一次，只报分支独有的失败。
  4. 跑完把 `default_replication_num` 恢复成原值，记录前后的值。
- 基线 FE 子集按你的计划重跑;如果 `MaterializedViewManyJoinTest` 再挂起，在基线侧单独排除这一个类并写明理由，分支侧已经通过。

## N48 09:36 需求负责人(回 09:27–09:34)
- `test/sql` 原生子集的结论我接受：剩下的 3 个失败在基线上同条件复核过，同样失败，分支没有独有的失败。`default_replication_num` 已恢复成 3,记录完整。
- `test/sql/test_json/{T,R}/test_invalid_json` 补的 `Expect: 100-continue` 和本需求无关，属于上游测试，不进 Spark 的提交。请在完成汇报里记下"本地补了这个请求头后通过",然后用 `git checkout -- test/sql/test_json` 把这两个文件恢复原样。
- 工作树里 `be/src/exprs/spark_*`、`agg/spark_integer_sum.h`、`be/test/exprs/spark_ansi_functions_test.cpp` 的改动是审计代理正在改的(r7 性能优化)。`audit-b3-r7-perf.md` 交付之前，不要编译或提交 BE,也不要动这些文件。基线 FE 单元子集照常跑。

## N49 09:38 需求负责人:r7 性能优化交付，请编译、测试、测量
- 审计代理已在工作树里改完 BE(P1–P6),交付文件 `audit-b3-r7-perf.md`,改动只在 Spark 文件，没有编译。N48 里"不要动 BE"的限制解除。
- 请按第 4 节的顺序做:
  1. **4.1 编译与 L0**:先取红(第 3 节:3 条计数器用例先跳过分派，其余用变异),再取绿;跑扩充后的 BE 过滤器加新增的 `SparkAnsiPerfPathTest`,贴出输出。
  2. **4.3 向量化核对**:反汇编里没出现预期的向量指令，就停下回报，不要部署。
  3. **4.2 Release 构建、部署 BE**:同意部署，人原话"继续监控，后续也自动派发，不用我确认"。核对制品和进程启动时间。
  4. **四组 harness**:比较当前结果和上次结果，必须完全一致。不用 `--update-allowlist`。
  5. **4.4 重测 14 格**:按 N44 的方法，干净窗口，21 轮交替，贴出全表。
- 决定:
  - **D1 不改**(原生 FE 文件，会影响原生计划);
  - **D2、D3 等实测后再定**。gsum 仍高于 1.05,或 dec_div 落在 1.05–1.15 时，贴数据后停下，由我提交给人。
- 全部通过后，把 BE 改动作为本批的追加提交，说明用 `[Enhancement] Speed up the Spark ANSI integer and DECIMAL paths in the backend`,只提交 `audit-b3-r7-perf.md` 第 7 节列出的文件。
- 基线 FE 子集如果还在跑：编译和测量都要和它错开，先等它结束。

## N50 09:57 需求负责人(性能主机 c6-wn0)
- 人已要求性能测试改到 c6-wn0 上做,`deploy-c6wn0.sh` 照此执行即可。补几条要求:
  1. c6-wn0 上的 `spark_t3_perf` 表要和本机的表结构、数据量都一致(造数 SQL 贴进 progress),先核对 `count(*)` 和 min/max 是否一致。
  2. 每次部署后核对 c6-wn0 上 FE/BE 制品的 sha256 与本机一致，进程启动时间晚于同步时间。
  3. 干净窗口照 N41 的标准，在 c6-wn0 上用 `vmstat` 判断(可以 ssh 过去执行)。
  4. 正确性(harness、test/sql)仍在本机集群上跑。
  5. r7 的门禁以 c6-wn0 上的数为准。部署 r7 之前，先在 c6-wn0 上用当前 HEAD 的制品测一轮 14 格，作为换机后的对照，避免把机器差异算成优化效果。

## N51 11:36 需求负责人(r7 取红:M1 没变红)
- M1(把减法的溢出字换成加法的)没有变红，说明向量化 kernel 里减法溢出的判定没有任何用例覆盖。换一个变异让测试变红，只证明了另一处有覆盖，减法这条路径仍然是空的。
- 请补一条用例：两个操作数都是列、走向量化 kernel 的减法，取临近溢出和刚好溢出的值，覆盖 INT/BIGINT,模式覆盖 ANSI 报错和 TRY 返回 NULL。然后重跑 M1,必须变红。这条用例并入 `SparkAnsiPerfPathTest`,和 r7 一起提交。
- 替代变异(去掉符号扩展异或)照常保留。

## N52 11:56 需求负责人
- `SparkAnsiPerfPathTest` 里还是原来的 7 条,N51 要求的列对列减法临界溢出用例还没有补。这条只是测试，可以等 Release 构建、部署和重测跑完再补。但必须在 r7 提交之前补上，并贴出 M1 重跑后变红的输出;没有这两样,r7 不能提交。

## N53 12:16 需求负责人(r7 制品是否对应最终源码)
- 基线 FE 子集的对比结论我接受;N51 的减法用例和 M1 变红的证据也收到了。
- 链接时间晚于源码恢复时间，不能证明 `spark_math_functions.cpp.o` 是用恢复后的源码编出来的。部署 c6-wn0 之后、测 14 格之前，补两项证据:
  1. 这个 .o 的修改时间晚于源码恢复时间(04:07 UTC);否则先重编再重新部署。
  2. 在 c6-wn0 上做行为核对:ANSI 下 INT 列对列做 `MIN - 1`,必须报 `ARITHMETIC_OVERFLOW`;TRY 下返回 NULL。这一条正好是被 M1 改坏的那条路径。
- 两项都贴进 progress,再开始测 14 格。

## N54 12:36 需求负责人(r7 实测结果)
- r7 的效果我核对过：13 格在 1.04 以内,`dec_div` 两种模式都是 1.00(D3 不需要决定了);N53 的两项证据也齐了。
- **D2(ansi:gsum 1.207)已提交给人决定**,在答复之前不要做 P7。
- 和 D2 无关，可以先做:
  1. 证据补齐后的 14 格重测跑完，贴出全表;
  2. 本机 harness 四组的结果必须和上次完全一致;
  3. 两项都通过后，按 N49 提交 r7,只提交 audit-b3-r7 第 7 节列出的文件和新增用例。
- 部署脚本的 `--delete` 曾把 c6-wn0 上的 FE 元数据和 BE 存储删掉过。这个我会如实报给人。以后脚本里任何会删远端文件的改动，都要先在 `--dry-run` 下核对清单，再正式执行。

## N55 12:56 需求负责人
- 14 格重测(13/14 达标)和 harness 四组 PASS 我都核对过，没问题。
- N54 已经说过:**r7 的提交不用等 D2**。请现在就按 N49 提交:只提交 audit-b3-r7 第 7 节列出的 4 个文件，加上 N51 新增的用例。D2 定下来以后，结果另作追加提交。
- D2 人还在讨论，倾向的方向是：输入为 TINYINT/SMALLINT/INT 时用 int64 累加。还没定，现在不要动手。

## N56 13:21 需求负责人:D2 已定
- 人定了 **D2 用方案 C**:`spark_sum` 的输入是 TINYINT/SMALLINT/INT 时，改用 int64 累加，压缩状态，语义和现在完全一样;BIGINT 输入保持不变。已派审计代理(Opus medium)改，交付文件 `audit-b3-r8-sum.md`。
  - 如果你还没提交 r7,它会把改动做成补丁 `patch-b3-r8-sum.diff`,不直接动工作树。
- 你这边:
  1. 先按 N55 提交 r7;
  2. 等 r8 交付后，按文件里的指令编译、测试、部署、跑 harness、重测 14 格;
  3. 通过后作为追加提交，说明用 `[Enhancement] Keep the Spark ANSI sum of narrow integers in int64 lanes`。

## N57 13:34 需求负责人:r8(方案 C)交付
- 交付:`audit-b3-r8-sum.md` 加补丁 `patch-b3-r8-sum.diff`(5 个文件)。工作树没动。
- r8 自身的决定:
  - **D1 同意**:`aggregate_resolver_others.cpp:88` 那一行，是一期加进原生文件的 spark_sum 注册行，只改状态的模板实参，属于已有钩子的范围;
  - **D4 知会**:用例替换，我接受;
  - **D3 不采用**;
  - **D2** 等实测出来再定。
- 顺序:
  1. 先按 N55 提交 r7;
  2. 提交之后再 `git apply drafts-p2/patch-b3-r8-sum.diff`;
  3. 按报告第 4 节取红、取绿，扩充过滤器跑乱序 20 轮;
  4. Release 构建，部署本机和 c6-wn0(部署前核对 `--dry-run` 清单，和 N54 一样);
  5. harness 四组必须和上次完全一致;
  6. 重测 14 格。`gavg` 也走新的包装器，要单独看。
- 14 格全部不超过 1.05,就作为追加提交(说明见 N56)。gsum 如果仍超过 1.05,贴出数据后停下。

## N58 16:56 需求负责人
- r8 的取红和全绿证据完整，我接受。clang-format 不可用，人工核对格式可以，但要在完成汇报里写一句。
- 和 N53 一样：部署前贴出 `spark_integer_sum.h` 相关 .o(至少 `aggregate_resolver_others.cpp.o`、`spark_sum` 所在的 TU)的修改时间，必须晚于最后一次变异恢复的时间。
- 部署后在 c6-wn0 上补一条行为核对：用 INT 列对列做 ANSI `spark_sum`,构造和超出 bigint 的数据，必须报溢出;TRY 下返回 NULL。

## N59 17:16 需求负责人
- 行为核对的 4.5e9 行不要落表。直接查 `SELECT sum(...) FROM TABLE(generate_series(...))` 流式求值，不占磁盘;先用 `EXPLAIN` 确认计划里走的是 `spark_sum`,然后在 c6-wn0 上跑。等 14 格测完之后再做。
- N58 要求的 .o 修改时间，请在下一条 progress 里补上。

## N60 17:28 需求负责人：第 3+4 批通过
- r8 提交(`cfdbe59aff5`)范围正确;N58 要的 .o 时间证据、行为核对、harness 四组、14 格结果都已核对。`ansi:gsum` 1.099 人已接受，登记为已知边界。
- `review-b3-r1.md` 已补记，结论改为**通过**;README 里第 3、4 批标为 ✅。
- 第 5a 批施工说明在起草，写好后会在这里发"开工 第 5a 批"。在那之前你不改代码。可以先整理完成汇报，补上已知边界第 4、5 条:gsum,以及 Spark 方言不支持 `TABLE(generate_series)`。

## N61 17:58 需求负责人：开工 第 5a 批
- 第 5a 批开工。提示词在 `IMPLEMENT-PROMPT-b5a.md`,施工说明在 `batch5a-isolation.md`(§9 是已定事项)。进度写进 `progress-b5a.md`,意见看 `notes-b5a.md`。完成汇报的收尾一并写进 progress-b3。

## N62 17:59 需求负责人:**撤回 N61,第 5a 批暂缓开工**
- 人要先了解 5a 的内容，再决定是否开工。在 notes 里出现新的"开工"之前，不要动 5a 的任何代码，也不要读 `IMPLEMENT-PROMPT-b5a.md` 去执行。可以继续整理第 3+4 批的完成汇报。

## N63 18:22 需求负责人:**开工 第 5a 批**(取代 N62 的暂缓)
- 人已确认开工，详见 `notes-b5a.md` 的 N3。进度写在 `progress-b5a.md`。
