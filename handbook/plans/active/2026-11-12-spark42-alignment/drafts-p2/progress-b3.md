# 第 3 批进度(实施者追加)


## 11:02 进行中(第 3 批开工)
- 进度:0%,当前步骤:读规格与排期
- 做了:已按必读顺序读 `README.md`、`batch3-T3.md` 全文、`spec-phase2-ansi.md` §7(T1/T3)、`notes-b3.md`(N1)、`review-b2-r1.md`;确认批次 2 已通过,HEAD `216ff3f5205`,本批在其后追加提交。
- 测试节奏的划分(按 N1 要求先说明):
  1. **第 1 段:统一写测试**(全部一次写完、只编译一次):BE 新函数先在 `functions.py` 注册并给占位实现(函数体返回"未实现"),同时写完覆盖三种 `eval_mode` 与边界值的 gtest;FE 先写改写形状/EXPLAIN 断言、`try_*` 按版本开放的测试、T1 的 `SparkCommandSetTest` 改写,但改写先不生效(占位);harness 新建 `ansi_errors.sql` 探针组(`t3.sql`+`t3b.sql` 转成探针)。然后 BE 完整编译一次、FE 完整编译一次,跑出全部红,贴失败统计与代表性原文。
  2. **第 2 段:统一实现**。BE 全部函数(公共 `spark_errors.h`、算术/除法/取余、字符串转换、窄化 cast、sum/avg、日期、parse_url/conv/round、数组越界)与 FE 全部改写一起写完,中途不编译不跑测试;再完整编译 BE、FE 各一次跑绿,并跑 checkstyle 与 BE 相关 gtest。T1(删 `applyAnsiSqlMode`)与实现一起写,验证只认这次全量。
  3. **第 3 段**:写"待部署确认"(FE 和 BE 都部署),等 notes 回复;部署按第 2 批事故后的步骤(复制 `.new` 校验→停进程→`mv`→启动→核对 sha256/启动时间);然后跑 harness 四组与性能对比。
  4. **第 4 段**:三个提交(BE / FE / 工具),不 push。
- 并行安排:BE 与 FE 由两个实施代理分别写,但**编译串行**(先 BE 后 FE),不并发跑构建;harness 探针与性能基线由协调者做。
- 下一步:协调者先做两件改动前基线:①在 e2e 上实测一条 ANSI 报错的客户端原文(§2 要求);②用 1e7 行表测 `select sum(a + b)` 的 5 次中位数(§5.4),然后再派实施代理。
- 需要决定:无
- 已读 notes 到:N1

## 11:06 进行中(改动前基线)
- 进度:5%,当前步骤:改动前基线 + 第 1 段(写测试)
- 做了:
  - §2 要求的 e2e 报错原文实测(Spark 方言):`SET spark.sql.ansi.enabled=true; select 1/0` 客户端看到 `ERROR 1064 (HY000) at line 1: Division by zero`,**不带错误类**;`select 1 div 0` 相同;`select cast('x' as int)` 报的是 FE 文本 `Spark ANSI mode: invalid value 'x' for CAST AS int(11)`。另实测:`SET spark_ansi_enabled=true` 不会应用 sql_mode 位(`select 1/0` 返回 NULL),只有 `SET spark.sql.ansi.enabled=true` 会;`SET spark_ansi_enabled=true` 下 `select 1 % 0` 同样返回 NULL——这正是 T1 要统一的地方。
  - 性能基线(§5.4):新建 `spark_t3_perf.t(a INT, b INT)` 1e7 行(`generate_series` 导入,count=10000000);Spark 方言 LEGACY `select sum(a + b)` 5 次 = 144/74/60/53/50 ms,**中位数 60 ms**(原始记录 `/tmp/b3-perf-baseline.txt`)。此表在改动前测得,用于事后对比。
  - harness 探针组已建:`tools/spark-compat/diff/probes/ansi_errors.sql`,`t3.sql` 52 条 + `t3b.sql` 中未覆盖的 4 条,共 56 条,标签 `ansi_err_01..52`、`ansi_err_b01..04`;`discover_probes` 已确认 1 组 56 条。待 BE/FE 实现后与 `ansi=true/false` 两种设置一起跑。
  - 已派 BE 实施代理(先写契约 `/tmp/t3-contract.md`,再写占位实现与 gtest,红一次;再实现,绿一次)。FE 代理等契约发布后启动,避免函数签名不一致。
- 下一步:等 BE 契约→启动 FE 代理写测试;BE 红/绿各一次完整编译。
- 需要决定:无
- 已读 notes 到:N1

## 11:08 进行中(探针校验 + 双代理写测试)
- 进度:8%,当前步骤:第 1 段(统一写测试)
- 做了:56 条 `ansi_errors` 探针已在真 Spark 3.5.2/4.2.0 × ansi=false/true 四组上全部执行(各 56 条,无解析失败),原始结果在 `diff/results/spark_*_{LEGACY,CORRECTED}_ansi.jsonl`。版本差异已确认:`ansi_err_47`(try_mod)、`ansi_err_50`(try_parse_url/try_make_timestamp)在 3.5 报 `[UNRESOLVED_ROUTINE]`,4.2 返回 NULL;`try_add` 组在 3.5 两版都返回 NULL。探针与 `out-t3*` 一致。
- 已派 FE 测试代理(本阶段只写测试与占位,不跑 maven),BE 代理正在写契约与占位/gtest。构建由协调者串行安排:BE 红一次、FE 红一次,再 BE 绿、FE 绿。
- 下一步:等两份"测试已写完"的汇报,串行跑红。
- 需要决定:无
- 已读 notes 到:N1

## 11:20 进行中(FE 测试代理开工)
- 进度:10%,当前步骤:第 1 段(统一写测试)
- 做了:已读 notes 到 N1;读完 `drafts-p2/README.md`、`batch3-T3.md` 全文、`spec-phase2-ansi.md` §7(T1/T3)、`t3.sql`/`t3b.sql` 与 `out-t3*`/`out-t3b-*`/`out-t3-sr42-*`、现有 FE 代码(`ExpressionAnalyzer#analyzeSparkArithmetic`、`SparkFunctionRewriter`、`SparkTypeCoercion#castTo`、`SparkMathAggFunctions`、`SparkFunctionCatalog`、`Spark42NewFunctions`、`SparkSetStmt`、`SparkConfMapper`、`SparkExprBuilder`、`SparkCommandSetTest`)。
- `/tmp/t3-contract.md` 尚未生成,先写不依赖签名的部分:T1 的 `SparkCommandSetTest` 改写、数组越界 FE 标记、`SparkExprBuilder` 一元负号、`typeof` 算术宽度;`eval_mode` 一律按"最后一个参数、ANSI=1/LEGACY=0/TRY=2"断言(§3.1/§3.3),待契约出现后核对参数顺序与类型。
- 下一步:写上述测试,间隔再查契约。
- 需要决定:无
- 已读 notes 到:N1

## 11:17 进行中(BE 契约已发布)
- 进度:12%,当前步骤:第 1 段(统一写测试),先按协调者要求发布契约
- 做了:
  - 已读 `notes-b3.md`(仍只有 N1,无"停"),已读 notes 到 N1。
  - **契约已发布**:`/tmp/t3-contract.md`(v1,2026-11-13 11:14)。内容:fn_id 400088–400149 共 62 个新函数的「fn_id / 参数类型 / 返回类型 / ANSI 错误类」总表、现有函数加 `eval_mode` 的改动表、LEGACY/ANSI/TRY 三模式行为表、DECIMAL 包装约定、聚合(整数 sum + DECIMAL sum/avg)、数组越界新增 thrift optional i8 field 61 `spark_array_access`(6 种取值)、与 `batch3-T3.md` §3.2 的 4 处偏离、BE 文件落点、风险。
  - 关键偏离(已在契约 §7 写明):①DECIMAL `/` 不新增 `spark_divide(DECIMAL)`,改用 `spark_decimal_div_check` 包原生除法;②`spark_decimal_check` 是「结果 + 左右源 + eval_mode」三元形状;③补了 `spark_decimal_div_check`、16 个 `spark_cast_integral`、FLOAT/DOUBLE/DECIMAL 的 `spark_remainder`;④数组越界用新增 thrift 字段。
  - 签名后续若微调,会在本文件追加变更条目;FE 代理可立即按 v1 写改写与测试。
- 下一步:在 `gensrc/script/functions.py` 注册全部新函数(fn_id 400088–400149)并写占位实现(返回 `Status::NotSupported("not implemented")`,聚合/数组按可编译占位),新建 `be/src/exprs/spark_errors.h`,写完全部 BE gtest(三种 eval_mode + 边界值),改 thrift 字段;然后交给协调者做第 1 段唯一一次完整 BE 编译,跑红。
- 需要决定:无
- 已读 notes 到:N1

## 11:35 进行中(FE 测试已写完，按契约 v1 对齐)
- 进度:20%,当前步骤:第 1 段(统一写测试)，FE 侧完成
- 做了:
  - `/tmp/t3-contract.md`(11:14 契约 v1)已出现，逐条核对后调整了测试：DECIMAL `+ *` 只断言 ANSI 包 `spark_decimal_check`、LEGACY 保持原生(契约 §4)，DECIMAL `/` 改断言 `spark_decimal_div_check`；数组越界改断言 `spark_array_access` 取值 1..6(契约 §6)，不再断言 `checkIsOutOfBounds`，也不再断言 `element_at(arr,0)` 在分析期报错(错误类由 BE 运行期给出)；`try_*` 的 2 参 `to_date/to_timestamp` 按契约 §2 的三参签名断言，3.5 只断言"不支持"(不钉文本)，`try_make_timestamp` 因契约无对应函数只断言版本门禁；`try_avg` DECIMAL 断言 `spark_avg(...,2)`、整数 `try_avg` 保持原生 avg(契约 §5)。
  - 新增/修改 FE 文件：改 `SparkCommandSetTest`(T1)；新增 `SparkAnsiArithmeticRewriteTest`(13 个方法：整数宽度、`+ - *`、`/`、`div`/`%`、`pmod`、窄化 cast、DECIMAL 包检查、字符串转 double/float/decimal/date/timestamp/boolean、隐式与 `castTo`、整数串 cast、sum/avg eval_mode)、`SparkAnsiUnaryMinusTest`(4 个方法：parser 标记、`spark_negate`、`spark_abs`、嵌套负号)、`SparkAnsiArrayIndexTest`(4 个方法：下标/element_at/elt、get/try_element_at、map、index 0)、`SparkTryFunctionVersionTest`(6 个方法：3.5 try 族、整数 try_avg、try_element_at、3.5 4.2-only 不支持、4.2 新 try 族、sql_mode 除零位不影响改写)。
  - 占位 API(不改行为)：新增 `SparkEvalMode`(LEGACY=0/ANSI=1/TRY=2，仅测试引用)；`fe-parser` 的 `CollectionElementExpr` 新增 `SPARK_ARRAY_ACCESS_*` 常量与 `sparkArrayAccess` 字段/getter/setter(含 clone 复制)，测试编译用，尚无任何生产代码设置它，因此行为不变、测试为红。
  - 测试只写不改写：`SparkConfMapper.applyAnsiSqlMode` 未删、`castTo`/`analyzeSparkArithmetic`/`SparkFunctionRewriter` 未改，所有"改写形状"断言预期红(未跑 maven，按本阶段要求)。
  - N2 的性能基线方法(1e8 行/预热 3 次/11 次取中位数/对照组)属协调者/harness 侧，FE 测试不涉及；N2 记录的 e2e 原文(现在 `1/0` 报 "Division by zero" 不带错误类、`SET spark_ansi_enabled` 不改 sql_mode 位)就是 T1/`spark_divide` 测试的红起点。
- 契约缺口(不阻塞写测试，实现前需补)：①`try_to_number`：批次 §1.12 说 3.5 有，契约 §1/§2/§5 都没有，`SparkFunctionCatalog` 仍标 "no StarRocks equivalent yet (Java UDF)"，测试未断言；②`try_make_timestamp`：契约 §1 只有 `spark_make_date`，没有 6 参 `make_timestamp` 的报错变体，4.2 只能断言可分析、不能断言函数名；③ 3.5 对 4.2-only `try_mod/try_parse_url/try_make_timestamp/try_to_date` 的拒绝文本未定，测试只断言抛错；④ 单参 `to_date/to_timestamp`(含 `try_` 形式)改写目标未定，测试改用契约已给的 2 参形式。
- 下一步:等协调者串行编译 FE 红；契约补 `try_to_number`/`try_make_timestamp`/3.5 拒绝方式后按最终签名复核；确认 `spark_array_access` 的 FE 字段命名与实现一致(当前占位为 `getSparkArrayAccess()`/`setSparkArrayAccess(int)`)。
- 需要决定:无(上述均为契约缺口，已用不钉签名的写法回避)
- 已读 notes 到:N2

## 11:23 进行中(FE 测试写完 + N2 性能基线)
- 进度:20%,当前步骤:第 1 段(统一写测试)
- 做了:
  - FE 测试代理按契约 v1 写完测试与占位(未跑 maven):`SparkAnsiArithmeticRewriteTest`(13)、`SparkAnsiUnaryMinusTest`(4)、`SparkAnsiArrayIndexTest`(4)、`SparkTryFunctionVersionTest`(6),改写 `SparkCommandSetTest` 的 T1 用例;占位 `SparkEvalMode` 与 `CollectionElementExpr.sparkArrayAccess`(默认 0,生产代码不设置,行为不变)。测试全部对齐契约,红的原因将是"行为不符"。
  - N2 性能基线已按新方法重测(部署新 FE/BE 之前):1e8 行表 `spark_t3_perf.big`;`select sum(a+b)` 预热 3 次后 11 次 = 138/150/156/157/164/164/178/206/240/293/294 ms,**中位数 164 ms**;对照组 `select sum(a)` = 84/87/90/93/97/98/109/128/136/139/144 ms,**中位数 98 ms**;原始记录 `/tmp/b3-perf-{sum_ab,sum_a}.txt`。
  - 已把 FE 代理发现的契约缺口发给 BE 代理补契约 v2(`try_to_number`、`try_make_timestamp`、3.5 对 4.2-only try_* 的拒绝文本、单参 to_date/to_timestamp、thrift 字段命名对齐)。
- 下一步:等 BE 测试与占位写完的汇报,然后串行跑 BE 红、FE 红。
- 需要决定:无(契约缺口已转给 BE 代理,若 `try_to_number`/`try_make_timestamp` 代价过大,会以"需要决定"上报)
- 已读 notes 到:N2

## 11:38 进行中(契约 v2:回应 FE 代理 6 个缺口)
- 进度:16%,当前步骤:第 1 段(统一写测试)+ 契约补充
- 做了:
  - 已读 notes 到:N2(11:16 需求负责人:性能基线改 1e8 行/预热 3/11 次中位数/加 `sum(a)` 对照,基线与改动后同法;e2e 现有 `1/0` 原文与 `spark_ansi_enabled` 不改 sql_mode 位两条进最终汇报)。无“停”。
  - **契约已更新为 v2**:`/tmp/t3-contract.md` 追加 §10–§16,回应 FE 测试代理的 6 个缺口:
    1. `try_to_number`:本批**不实现**,写“需要决定”并说明代价(FE 需按格式串推导 Decimal p/s + BE 移植 ToNumberParser 约 300–400 行,约 1.5 天);预留 fn_id 400150;本批方言下继续走既有拒绝,harness 探针记为已知缺口。FE 测试先断言“抛分析错误”。
    2. `try_make_timestamp`(4.2-only):**继续拒绝并登记**,与既有 `make_timestamp` 同文本;不实现 try 版本。
    3. 3.5 版本门禁:拒绝 `try_mod`/`try_parse_url`/`try_to_date`/`try_make_timestamp`,文本 `[UNRESOLVED_ROUTINE] Cannot resolve function \`x\` on search path [...]`;`try_mod` 必须先判版本再走别名,不能因别名放行。`try_to_timestamp` 在 3.5 存在(证据 `out-t3b-35-*.txt` 第 9 行),不拒绝。
    4. 单参 `to_date(s)`/`to_timestamp(s)`(含 try_)改写目标:**不新增 fn_id**,单参走本批的 `spark_string_to_date/timestamp(s, mode)`,双参才走 `spark_to_date/timestamp(s, fmt, mode)`;单参 `unix_timestamp(s)` 走 400065 追加 mode。
    5. thrift 字段名确认 `spark_array_access`(optional i8,field 61),与 FE `get/setSparkArrayAccess` 一致;FE 不再设 `check_is_out_of_bounds`。
    6. 性能基线按 N2 由协调者重测,BE 只确认 mode 读取不产生每行堆分配。
  - **v1 §5 修正(重要,FE 需知)**:聚合的 eval_mode **不能**用 `ctx->get_constant_column(1)`(聚合 FunctionContext 没有常量列,combine 阶段也看不到原始参数)。实现改为:update 首次从 `columns[1]` 读入状态,序列化时随中间态传递,merge 恢复;状态各加 1 字节 mode。FE 仍须给 `spark_sum`/`spark_avg` 传第 2 个 TINYINT 常量实参。
- 下一步:继续第 1 段占位实现与 gtest(`spark_errors.h`、`spark_math_functions.{h,cpp}` 已建;还需 functions.py 注册、date/string 占位、聚合已完成 mode 管道、thrift 已加字段),然后交协调者做唯一一次完整 BE 编译跑红。
- 需要决定:`try_to_number`/`to_number` 是否纳入本批(契约 §13);在收到决定前不暂停其余项。
- 已读 notes 到:N2

## 11:45 进行中(BE 第 1 段:测试 + 占位完成,待唯一一次完整编译)
- 进度:25%,当前步骤:第 1 段(BE 统一写测试与占位)完成,第 2 段实现未开始
- 已读 notes 到:N2(11:16 需求负责人:性能基线 1e8 行/预热 3/11 次中位数/`sum(a)` 对照;e2e 两条红起点)。无“停”。
- 做了:
  - 新增 BE gtest `be/test/exprs/spark_ansi_functions_test.cpp`(876 行),已注册进 `be/test/CMakeLists.txt`(第 226 行)。覆盖:`+ - *`/negate/abs 三种 eval_mode、窄类型 `BINARY_ARITHMETIC_OVERFLOW`、double/int/浮点/DECIMAL 除零与 `%`、`DIVIDE_BY_ZERO`/`REMAINDER_BY_ZERO`/`ARITHMETIC_OVERFLOW`、DECIMAL `+ *` 的 `spark_decimal_check` 与 `/` 的 `spark_decimal_div_check`(NULL 输入优先于除零)、字符串转 double/float/DECIMAL/DATE/DATETIME/BOOLEAN(含 " T "/"0x1.8p1"/"1e400"/T 分隔符/`2026-1-2`)、窄化 cast(BIGINT/DOUBLE/FLOAT/DECIMAL 的包装/饱和/NaN/`CAST_OVERFLOW`)、`make_date`/双参 `to_date`/`to_timestamp`/`unix_timestamp` 与单参 `unix_timestamp`、`spark_pmod`、`parse_url`(大小写敏感/`INVALID_URL`)、`conv`、`round`、整数 sum 回绕、DECIMAL sum/avg 溢出(`NUMERIC_VALUE_OUT_OF_RANGE`)。
  - 占位实现:新建 `be/src/exprs/spark_errors.h`、`be/src/exprs/spark_math_functions.{h,cpp}`(15 个函数 + 显式实例化,函数体 `Status::NotSupported`);`spark_string_functions.{h,cpp}` 新增 7 个转换/`parse_url` 占位;`spark_date_functions.{h,cpp}` 新增 `make_date` 占位;`gensrc/script/functions.py` 注册 400088–400149;`gensrc/script/gen_functions.py` 模块顺序(SparkMathFunctions/SparkStringFunctions 先于 MathFunctions/StringFunctions)。
  - 聚合侧占位:新增 `be/src/exprs/agg/spark_integer_sum.h`;`spark_sum.h`/`spark_avg.h` 加 `int8_t mode` 状态、serialize/merge 携带、溢出/除零 sticky 标志与 stage-1 NULL 谓词;`aggregate_factory.hpp` + `aggregate_resolver_others.cpp` 注册。**§10 的两处设计在写测试时被推翻**,已作为契约 §17 记录:mode 列到聚合时已被 `unpack_and_duplicate_const_column` 展开为普通列;单状态 nullable 包装只转发第一列,故必须 `add_aggregate_mapping_variadic` + `ctx->get_num_args() > 1`;ANSI 错误必须在嵌套 finalize 抛,谓词在溢出/除零失败时返回 `mode != ANSI`。
  - 本段**未运行**任何编译或测试(按节奏,由协调者串行做唯一一次完整 BE 编译);因此没有红/绿、全量/目标级结论。预期红:全部占位返回 `NotSupported`,失败的断言应是“行为不符”(如 `expected [DIVIDE_BY_ZERO] but the call succeeded` 或值不符),不是编译错误。
  - 复核了测试引用的每个符号都已有声明/定义(聚合 `ManagedAggrState`/`get_aggregate_function(...,3)` 与既有 `spark_sum_test` 一致;`Int8Column`/`RunTimeColumnType`/`ColumnBuilder<DECIMAL128>` 的用法在仓库有先例),避免把编译错误混进红统计。
- 下一步:交协调者做唯一一次完整 BE 编译 + 跑 `spark_ansi_functions_test`(全红),粘贴失败统计与代表性“行为不符”输出;随后第 2 段一次写完实现,再次完整编译并跑绿。
- 需要决定:仍为契约 §13 的 `try_to_number` 是否纳入本批(未收到决定前不阻塞其余实现);`try_make_timestamp` 按 §12 登记为已知缺口。
- 已读 notes 到:N2

## 11:37 红(BE 完整编译)
- 进度:28%,当前步骤:第 1 段红侧
- 做了:BE 代理完成全部 gtest 与占位(`be/test/exprs/spark_ansi_functions_test.cpp` 876 行,15 个函数族、三种 eval_mode;`spark_errors.h`、`spark_math_functions.{h,cpp}`、字符串/日期占位、`functions.py` 400088–400149 共 62 个注册、聚合 mode 状态、thrift 字段;契约追加 §17 修正聚合 eval_mode 的传参方式)。本段未运行编译。
- 现在:按节奏串行跑唯一一次完整 BE 编译并跑 `--gtest_filter="SparkAnsi*"`,日志 `/tmp/b3-be-red.log`(容器 `sr-port41-be-build`,`run-be-ut.sh`)。预期全红且失败原因为"行为不符"。
- 待决(不阻塞其余项):契约 §13 `try_to_number`/`to_number` 是否纳入本批。BE 评估约 300–400 行移植 + FE 格式串推 p/s,约 1.5 天;不纳入则沿用既有拒绝并在 harness 登记为已知缺口。`try_make_timestamp` 按 §12 继续拒绝并登记。
- 下一步:BE 红完成后跑 FE 红(串行,不并发 maven),再进入第 2 段统一实现。
- 需要决定:见上(`try_to_number`)
- 已读 notes 到:N2

## 11:39 进行中(范围扩大:第 4 批 T4 并入)
- 进度:30%,当前步骤:第 1 段(统一写测试,T3+T4)
- 做了:已读 notes N3(11:37 扩范围)、N4(11:38 待决回复)。按 N3/N4 执行:
  - **T4 测试分工**:BE 的 T4 gtest 与占位(AND/OR/IF/IFNULL/COALESCE/搜索式 CASE/简单 CASE、`may_raise_error()` 骨架、`selective_eval.h` 骨架、契约追加 `kSparkRaisingFunctions`)由原 BE 代理负责;FE 的 T4 测试与占位(CSE 跳过规则、常量折叠不报错、名单一致、谓词拆分检查)由原 FE 代理负责;harness `ansi_short_circuit` 扩到 22 条由协调者负责,**已完成并校验 22 条**(新增 `ansi_sc_09..22` 来自 `t4.sql`)。
  - **`try_to_number`/`try_make_timestamp` 不纳入本批**(N4):沿用既有拒绝,部署后 harness 按 `pre-existing:` 登记(写明基础函数 `to_number`/`make_timestamp` 不支持),完成汇报"未决问题"列出。
  - BE 的 T3 红编译已在 11:39 开始(`/tmp/b3-be-red.log`,`run-be-ut.sh` 完整编译 + `SparkAnsi*`);T4 的红证据按 N4 在该轮结束后单独补一次 BE 定向测试。
- 下一步:等两份 T4 测试/占位汇报;BE 红结束后串行跑 FE 红,再进入第 2 段 T3+T4 统一实现。
- 需要决定:无(N4 已定 try_to_number)
- 已读 notes 到:N4

## 11:52 进行中(FE 第 1 段:T4 测试与占位写完,未跑 maven)
- 进度:35%,当前步骤:第 1 段(统一写测试,T3+T4 的 FE 侧完成)
- 已读 notes 到:N4(11:38 需求负责人:`try_to_number`/`try_make_timestamp` 不纳入本批,保留拒绝并在 harness 按 `pre-existing:` 登记;N3 要求写明 T4 测试分工)。无“停”。
- 做了(FE 侧,T4 测试由**本 FE 代理**负责):
  - 新增占位 `fe/.../connector/parser/spark/SparkRaisingFunctions.java`:
    - `EVAL_MODE_FUNCTIONS` 27 个、`ALWAYS_RAISING_FUNCTIONS` 6 个(`spark_string_to_{int,bigint,tinyint,smallint}_ansi`、`raise_error`、`assert_true`),逐字对照 BE 更新后的 `be/src/exprs/spark_errors.h` 的 `kSparkEvalModeRaisingFunctions` / `kSparkAlwaysRaisingFunctions`(契约 T4 段仍无正文,以 BE 头文件为准);并集常量为 `SPARK_RAISING_FUNCTIONS`;
    - `skipConditionalReuse(SessionVariable)` 恒返回 false,是 CSE 跳过规则的骨架。
  - `ScalarOperatorsReuse.allowThrowException` 改为在 sql_mode 位之后调用上面的骨架(返回 false,行为与之前完全一致,不改变优化器输出)。实现段只需把骨架换成“Spark 方言 + 快照 ANSI”的判断。
  - 新增测试 `fe/.../connector/parser/spark/SparkAnsiLazyEvaluationTest.java`(8 个):
    1. `testConditionalRaisingExpressionIsNotReusedInSparkAnsi`:CASE/IF/COALESCE/AND/OR 的非首个子节点里重复出现同一报错变体子表达式(5 条 SQL),Spark+ANSI 下计划不得出现 `common expressions`。当前会红(仍被提出)。
    2. `testConditionalExpressionIsStillReusedWhenAnsiIsOff`:同 5 条 SQL,ANSI=false 照常复用(反例)。
    3. `testOtherDialectStillReusesEvenWithSparkAnsiEnabled`:方言 starrocks + `spark_ansi_enabled=true`,仍复用(方言门禁反例)。
    4. `testUnconditionalRaisingExpressionIsStillReusedInSparkAnsi`:同一子表达式有一次无条件出现时仍复用(不误伤)。
    5. `testConditionalDivisionIsNotRaisedInTheFe`:`select case when false then 1/0 end from t0` 不在 FE 报错,计划得 NULL(回归守卫;当前已绿,因为 sql_mode 未置除零位)。
    6. `testNonConditionalDivisionReachesTheBackend`:`select 1/0` 的计划必须含 `spark_divide`(由 BE 抛 `[DIVIDE_BY_ZERO]`),禁止 FE 折叠成 NULL。当前红(今天折成 NULL/原生 divide)。
    7. `testFeRaisingFunctionListMatchesBackend`:从 `be/src/exprs/spark_errors.h` 分别解析 `kSparkEvalModeRaisingFunctions` 与 `kSparkAlwaysRaisingFunctions` 的字符串列表,与 FE 的两组排序后逐项相等,并断言并集常量 `kSparkRaisingFunctions` 仍存在;找不到头文件或常量时给出明确失败信息。当前应绿(BE 头文件已含两组),用于钉住两侧名单。
    8. `testRaisingConjunctsStayInOneAndExpression`:`select v1 from t0 where v1 <> 0 and 10 div v1 > 1` 结构化为“一个 AND 合取项”(遍历计划节点 `getConjuncts()` 找 `CompoundPredicate AND`,两侧分别含 `<> 0` 与 divide)。**当前预期红**:`PlanFragmentBuilder` 用 `Utils.extractConjuncts` 把顶层 AND 拆成两个独立 scan 合取项,而 BE `ExecNode::eval_conjuncts` 对整个 chunk 逐个求值、中间不过滤行。
  - 未改 `tools/spark-compat/diff/probes/ansi_short_circuit.sql`(由协调者扩到 22 条,进度里已记)。
  - 按 N4 修正 `SparkTryFunctionVersionTest`:`try_to_number`/`try_make_timestamp` 在 3.5 与 4.2 都断言“继续拒绝”(新方法 `testTryToNumberAndTryMakeTimestampStayRejected`);4.2 新 try 族只剩 `try_mod`/`try_parse_url`/`try_to_date` 三条改写断言,`try_make_timestamp` 从“4.2 分析成功”改为拒绝(javadoc 同步为 N4 决定,指向契约 §12/§13)。
  - 本段未运行 maven/编译(按节奏);主机 `~/.m2` 无依赖,无法用 javac 独立校验,已人工核对全部 API(`getPlanAndFragment`、`ExecPlan.getTopFragment/getExplainString(TExplainLevel)`、`PlanNode.getConjuncts/getChildren`、`CompoundPredicate.getOp`、`SessionVariable.setSparkAnsiEnabled/getSparkAnsiEnabledRaw/getSqlDialect`)。
- 下一步:停下,等协调者安排第 2 段(T3+T4 统一实现)与串行 FE 红跑。FE 红的优先观察点:第 1、6、8 条。
- 需要决定(边界,不阻塞运行):**§3.4 第 2 条谓词拆分**。当前优化器把 `where x <> 0 and 10 div x > 1` 拆成两个独立下推谓词(PlanFragmentBuilder `Utils.extractConjuncts`),BE 的 `eval_conjuncts` 不按行短路,`10 div x` 会在 x=0 的行上求值 → Spark 的惰性 AND 承诺被破坏,影响 t4.sql 第 1、21 条。两条路:(a) FE 在 Spark+ANSI 下对含报错变体的合取项不拆(保留一个 AND 表达式给 BE 的新惰性求值);(b) BE 让 scan 合取项按行短路(或拆分时保序并在中间过滤)。选 (a) 改 FE 即可,选 (b) 动 BE 求值主路径。第 8 条测试按“必须保持一个 AND”写,若最终接受“不承诺跨谓词短路”,需把该测试改为登记边界。
- 其他缺口:契约 `/tmp/t3-contract.md` 的 T4 段仍无 `kSparkRaisingFunctions` 正文,但 BE 头文件已有 `kSparkEvalModeRaisingFunctions` / `kSparkAlwaysRaisingFunctions` / 并集 `kSparkRaisingFunctions`,一致性测试已按头文件实现,两组当前逐字相等。BE 头文件注释把 FE 名单写成 `SparkFunctionCatalog.SPARK_RAISING_FUNCTIONS`,但该类是 `tools/spark-compat/gen_function_catalog.py` 生成、注明“do not edit by hand”,不能手工加常量;FE 实际放在手写的 `SparkRaisingFunctions`。不影响测试,后续可统一命名/让 BE 改注释。

## 11:50 进行中(构建提速:增量编译,验收前再全量)
- 进度:32%,当前步骤:第 1 段(等 T4 测试写完)
- 做了(人 2026-11-13 口头要求:只编译受影响的,验收再做全量):
  - 停掉了 `run-be-ut.sh` 默认的 `ut_build_ASAN` 全量编译(它会从 7% 开始重编、`-O0`+ASAN、`-j9`,预计 1 小时以上);改为复用已有的 `ut_build_Release`,`BUILD_TYPE=Release ... -j 32` 只重建改动的 TU 与 `starrocks_test`。
  - 查明 ccache 之前"配了但没生效":两个构建目录都有 `CMAKE_CXX_COMPILER_LAUNCHER=ccache`,但 `sloppiness` 为空、`max_size=5G`,而每个 TU 都走 `-include cmake_pch.hxx`,所以 0 hits / 71 misses。已设 `sloppiness=pch_defines,time_macros`、`max_size=50G`;`/root/.cache/ccache` 是容器内目录(容器只挂 `/workspace` 和 `/m2/repository`),换容器会丢,本批内可用。
  - FE 的 `auto-clean` 绑在 `initialize`,已实测两个开关:`-Dmaven.clean.skip=true` 跳过自动清理,`-Dmaven.compiler.useIncrementalCompilation=false`(maven-compiler 3.1 下语义是"只编译过期文件")后才真正增量;组合后 `fe-parser` 第二次编译输出 `Nothing to compile - all classes are up to date`。
  - 新的构建口径:红/绿测试仍覆盖全部 T3+T4 用例,但编译用增量;部署前绿侧再做一次完整 clean 编译 + checkstyle(验收口径不变)。这与施工说明"红绿各完整编译一次"不同,是人对构建时间的要求,记录在此。
- 下一步:等 T4 的 BE gtest 与 FE 测试/占位写完,用 Release `-j32` 一次跑 T3+T4 红。
- 需要决定:无
- 已读 notes 到:N4

## 11:53 等待(谓词拆分方向已定:选 (a),实现留到第 2 段)
- 进度:35%,当前步骤:第 1 段(FE 测试与占位已完成),等待协调者通知进入第 2 段
- 已读 notes 到:N4。无“停”。
- 收到协调者决定:第 8 条谓词拆分**选 (a)**——Spark 方言 + ANSI 快照下,含报错变体函数的合取项不拆,保留一个 `CompoundPredicate AND` 交给 BE 的新惰性求值;理由 `ansi_sc_01`、`ansi_sc_21` 是门禁探针。(b) 要改 BE scan 求值主路径,代价大且超出施工说明。**本段不改任何生产代码**,实现计划记录如下,待通知后执行:
  1. `PlanFragmentBuilder` OLAP scan 合取项构建处(约 1107 行,`Utils.extractConjuncts(node.getPredicate())`)加条件:仅当 session 方言为 spark、`SparkSemantics.of(sv).ansi()` 为真、且 predicate 树含报错变体函数时,用 `List.of(node.getPredicate())` 保留整棵 AND;`setUnUsedOutputColumns` 继续吃整棵 AND(列引用收集语义不变)。其他 scan 类型(hive/iceberg/paimon/kudu 等)的同类调用点实现段评估;harness 探针走 OLAP,至少覆盖 OLAP,报告里写清边界。
  2. `SparkRaisingFunctions` 增加 `ScalarOperator` 级判定(`EVAL_MODE_FUNCTIONS` 要求最后实参为常量 1,`ALWAYS_RAISING_FUNCTIONS` 直接算),与 CSE 的 `skipConditionalReuse` 共用名单;数组越界(§3.1 第 3 条)不在本判定里,因为拆分修只针对函数名单。
  3. 第 2 段补反例测试 `testNonAnsiOrNonSparkDialectStillSplitsConjuncts`:ANSI=false(Spark 方言)与方言 starrocks+ANSI=true 两种,结构断言没有“同时含 `<> 0` 与 divide 的 AND 合取项”(即仍按原样拆成独立谓词);`testRaisingConjunctsStayInOneAndExpression` 保留,实现后应转绿。
  4. 只读复核:`CompoundPredicateOperator` 仅在 equals/hashCode 时对 AND/OR 子节点排序,不改写实际执行顺序;`PushDownPredicateScanRule` 用 `Utils.compoundAnd(filter, scanPredicate)` 保序,故保留整棵 AND 后 `v1 <> 0` 仍在 `10 div v1` 之前,与 BE 惰性 AND(右侧只在左侧 TRUE/NULL 的行上求值)一致。实现后仍用计划文本/结构检查确认真实顺序;若被重排,需在 FE 内保证报错侧在右或放弃该合取项的拆分抑制。
- 另:名单放 `SparkRaisingFunctions`(不手改生成的 `SparkFunctionCatalog`)已确认;名单一致性测试依赖 `be/` 可见,容器挂载满足,保留。
- 当前无代码改动。下一步:等协调者的“增量编译跑红(BE Release 定向 target、FE clean.skip+增量)”与第 2 段开始通知。

## 11:53 进行中(BE 第 1 段:T4 测试与占位写完,未跑编译)
- 进度:40%,当前步骤:第 1 段(统一写测试,T3+T4 的 BE 侧完成)
- 已读 notes 到:N4(11:38 需求负责人:`try_to_number`/`try_make_timestamp` 不纳入本批,保留拒绝并在 harness 按 `pre-existing:` 登记;N3 要求写明 T4 测试分工与合并门禁)。无“停”。**本轮未跑任何编译**(按协调者 11:37 指示:T3 完整 BE 红在 `/tmp/b3-be-red.log` 跑着,T4 红证据按 N4 在该轮结束后单独补一次 BE 定向测试)。
- 做了(BE 侧,T4 测试由**本 BE 代理**负责;全部在 worktree `port41`,分支 `feature/spark-sql-dialect-4.1`):
  - 新增 `be/src/exprs/selective_eval.h` 骨架:契约注释(rows 升序去重、只建 `get_slot_ids` 涉及的 slot 的紧凑 chunk、紧凑列长度 = rows 数、无 slot 时返回 nullptr 走回退;const/全选/空集快路径)+ `evaluate_on_rows()` 返 `Status::NotSupported` + `scatter_into()` 空实现。第 2 段填实现。
  - `be/src/exprs/expr.h`:在 `is_constant()` 后加 `virtual bool may_raise_error() const { return false; }`(恒 false 骨架 + 注释说明用途与“Prepare 末尾缓存”的打算)。
  - `be/src/exprs/spark_errors.h`:把我方原来单份的 `spark_raising_functions()` 换成三份常量 + 两个查找函数:
    - `kSparkEvalModeRaisingFunctions` 27 个(T3 带 eval_mode 的函数全集);
    - `kSparkAlwaysRaisingFunctions` 6 个(`assert_true`、`raise_error`、`spark_string_to_{bigint,int,smallint,tinyint}_ansi`);
    - `kSparkRaisingFunctions` = 前两者排序并集 33 个(FE 镜像这份);
    - `spark_function_raises_in_eval_mode(name)` / `spark_function_always_raises(name)`。
    - 注释写明 FE 侧常量名 `SparkRaisingFunctions.SPARK_RAISING_FUNCTIONS`、排除 `spark_double_to_string`/`spark_float_to_string`(其 TINYINT 是位数模式)、`spark_unix_timestamp` 需按实参判断、聚合的 mode 是第 2 参。
  - 新增 `be/test/exprs/spark_selective_eval_test.cpp`,47 个 `TEST`,已注册进 `be/test/CMakeLists.txt`(第 231 行,排在 `spark_number_format_test.cpp` 后):
    - AND 7 组 / OR 6 / IF 8 / IFNULL 6 / COALESCE 5 / 搜索式 CASE 8 / 简单 CASE 6 + 1 组名单一致性;七类覆盖:未选中行含非法值不报错、选中行非法值必须报错、全选、全不选、条件为 NULL、常量条件、结果列可空与不可空。
    - 用 `MockAnsiRaisingExpr`(读 chunk 里的 slot,非法时返回 `[DIVIDE_BY_ZERO]`/`[CAST_INVALID_INPUT]`,`may_raise_error()` 返 true)构造“按行会报错”的子表达式;期望值取自 `out-t4-{35,42}-{true,false}.txt`(两版两设置相同)。
    - 当前应为红:惰性求值未实现前,`Expr::may_raise_error()` 恒 false,AND/OR/IF/IFNULL/COALESCE/CASE 仍对整块求值,未选中行的非法值会抛错 → 与“不报错”的期望不符;同时含若干应绿的守卫(选中行非法仍必须报错、常量条件短路、结果可空/不可空),避免“全红”掩盖方向。
  - 契约 `/tmp/t3-contract.md`:§13 改为 **N4 决定不纳入本批**(`to_number`/`try_to_number` 沿用既有拒绝、harness 按 `pre-existing:` 登记、400150 继续保留、列入未决问题);追加 §18 T4(18.1 三份名单与 33 并集、18.2 `may_raise_error` 规则含数组越界 `check_is_out_of_bounds`/`spark_array_access` ANSI 1/3/5、18.3 `selective_eval` 契约与各算子选行表 + JIT 门禁、18.4 FE 同一份 33 名单的格式要求与 CSE/常量折叠规则、18.5 只允许 `DIVIDE_BY_ZERO`/`CAST_INVALID_INPUT`、18.6 BE 测试归属与本轮不编译)。
  - 已对照 FE 代理的 `SparkAnsiLazyEvaluationTest` 解析器头文件格式:两组常量的 `{ ... };` 布局与名单逐字相等,`kSparkRaisingFunctions` 存在性断言满足。
- 红/绿:本段**未编译、未跑测试**(按指示)。T3 的 BE 红由协调者在 `/tmp/b3-be-red.log` 跑(11:39 起,改增量 Release `-j32`);T4 的 BE 红待该轮结束后单独补一次定向测试(跑 `SparkSelectiveEvalTest`,预期因惰性求值未实现而失败)。
- 下一步:停下,等协调者通知进入第 2 段(T3+T4 统一实现,中途不编译)。
- 需要决定:无新增。已知边界仍是 FE 代理 11:52 条目的 §3.4 谓词拆分(协调者已选 (a),FE 实现留到第 2 段),BE 侧按“收到整棵 AND”的惰性 AND 实现,不跨谓词短路。

## 11:53 红(T3+T4 增量编译)
- 进度:40%,当前步骤:第 1 段红侧
- 做了:两份测试/占位均完成,未跑编译:
  - BE:T3 `spark_ansi_functions_test.cpp`(876 行,15 函数族)+ T4 `spark_selective_eval_test.cpp`(47 个 TEST:AND 7/OR 6/IF 8/IFNULL 6/COALESCE 5/搜索式 CASE 8/简单 CASE 6 + 名单一致性);`Expr::may_raise_error()` 恒 false 骨架;`selective_eval.h` 骨架;`spark_errors.h` 三份名单(27/6/33)与 FE 逐字一致。
  - FE:T4 `SparkAnsiLazyEvaluationTest`(8)与 `SparkRaisingFunctions` 占位 + `ScalarOperatorsReuse.allowThrowException` 的 `skipConditionalReuse` 挂点(恒 false);`SparkTryFunctionVersionTest` 按 N4 改为 try_to_number/try_make_timestamp 两版都拒绝。
  - 谓词拆分定为方案 (a):Spark 方言 + ANSI 下含报错函数的合取项保留整棵 AND,交给 BE 惰性求值;实现段落地 `PlanFragmentBuilder` 门控并补反例测试。
- 现在:按人的构建要求走增量——BE 用 `BUILD_TYPE=Release ./run-be-ut.sh -j 32 --gtest_filter="SparkAnsi*:SparkSelectiveEval*"`(复用 `ut_build_Release`,ccache 已修正),日志 `/tmp/b3-be-red2.log`;BE 红结束后串行跑 FE 红(`-Dmaven.clean.skip=true -Dmaven.compiler.useIncrementalCompilation=false`),先 `fe-parser install`(CollectionElementExpr 改了)再 `-pl fe-core`。
- 下一步:红结果贴出后进入第 2 段,T3+T4 实现一起写、中途不编译。
- 需要决定:无
- 已读 notes 到:N4

## 13:26 等待(N5 已读:谓词拆分改为“只保留报错函数所在合取段”，仍不改代码)
- 进度:35%,当前步骤:第 1 段(FE 测试与占位完成),仍等 BE 红跑完与第 2 段开始通知
- 已读 notes 到:N5。无“停”。收到 N5 两点,上一条 11:53 的“整棵 AND 保留”计划由本条细化/取代:
  1. **只保留含报错函数的合取段**,其余合取项照常拆开下推。`dt = '...' and x <> 0 and 10 div x > 1` 里 `dt` 继续作为独立谓词参与分区裁剪/zone map。
  2. 非 OLAP 扫描(hive/iceberg/paimon/delta/kudu/odps/es/jdbc/file 等)本批不做,最终汇报写明边界。
- 细化后的实现设计(第 2 段落地,当前无代码改动):
  - 在 `PlanFragmentBuilder` 的 OLAP scan 谓词处(`fe/fe-core/src/main/java/com/starrocks/sql/plan/PlanFragmentBuilder.java:1107`)把 `Utils.extractConjuncts` 换成新 helper(暂定 `extractConjunctsForSparkRaising`),仅当 session 方言为 spark、`SparkSemantics.of(sv).ansi()` 为真、且扁平后的某个顶层合取项子树里含报错函数调用时生效。
  - 分组规则:扁平表按原顺序(已确认 `Utils.extractConjunctsImpl` 先左后右)找出第一个含报错函数的项 `f` 与最后一个 `l`;把 `[max(0, f-1) .. l]` 用 `Utils.compoundAnd` 保序合成**一个**合取项,`[0..start-1]` 与 `[l+1..]` 仍各自独立。`f-1` 是紧邻 raising 的守卫项(N5 例子里的 `x <> 0`),必须留在 AND 内才能让 BE 惰性 AND 短路;`dt` 在 `f-2` 及更前,保持独立下推,`PREDICATES`/`partitions=` 不变。
  - 名单判定:新 helper 在 `SparkRaisingFunctions` 里加 `ScalarOperator` 级扫描(`EVAL_MODE_FUNCTIONS` 要求最后一个实参是常量 1,`ALWAYS_RAISING_FUNCTIONS` 直接算,扫描整棵子树);与 CSE 的 `skipConditionalReuse` 共用名单。
  - 已知语义边界(汇报里写明):`[0..start-1]` 的前缀安全谓词会在整块 chunk 上先行求值;若某个更早的前缀谓词本身也是 raising 的守卫(不与 raising 相邻),该行上的报错行为与 Spark 的严格从左到右可能不同。N5 明确要求拆开非报错项,故按此执行并记录,不在实现段改为整棵保留。
  - 若 `f == 0 && l == 0`,扁平后本就只有一个合取项,helper 原样返回,不额外包 AND。
- 第 2 段要补的测试:
  - `testNonAnsiOrNonSparkDialectStillSplitsConjuncts`(反例):Spark+ANSI=false、方言 starrocks+ANSI=true 两种仍按原样拆分。
  - `testPartitionPredicateStillPushedDownWithRaisingConjunct`(N5 要求):建 range 分区表(如 `PARTITION BY RANGE(dt)`),SQL `where dt = '<p>' and v1 <> 0 and 10 div v1 > 1`,EXPLAIN 断言仍有 `partitions=1/N` 且 `PREDICATES:` 里含 `dt = ...`,同时含报错段的 AND 仍在。
  - `testRaisingConjunctsStayInOneAndExpression` 保留:该 SQL 扁平后 `f=1,l=1,start=0`,按分组规则合成整棵 AND,实现后应转绿。
- 当前:等协调者的 BE 红(BE 链接中)结果与第 2 段开始通知;FE 仍无编译、无代码改动。

## 13:29 红侧进展(BE 编译错误已定位;FE 红在跑)
- 进度:40%,当前步骤:第 1 段红侧
- 做了:
  - BE 增量编译耗时约 90 分钟(`ut_build_Release` 有 1400+ TU 因 `expr.h` 与 `functions.py` 生成物变化被判过期;ccache 之前是空的,首轮 0 命中)。编译在 86% 链接阶段后因 2 个测试文件的编译错误失败,不是红证据:`spark_ansi_functions_test.cpp:124` 与 `spark_selective_eval_test.cpp:328` 把 `std::string_view` 传给 `const std::string&`。已交 BE 代理修,修完后只重编这两个 TU + 链接再跑红。
  - FE 红已开始:先 `fe-parser install`(CollectionElementExpr 改动),再 `-pl fe-core` 增量编译并跑 `SparkAnsi*Test`、`SparkTryFunctionVersionTest`、`SparkCommandSetTest`,日志 `/tmp/b3-fe-red.log`。
  - 构建提速已按人要求落地并记录之前一条:增量 + `clean.skip` + 修正 ccache;BE 侧首次仍偏慢,绿侧预计明显减少。
- 下一步:BE 修复后重编跑红;FE 红结果出来后进入第 2 段 T3+T4 统一实现。
- 需要决定:无
- 已读 notes 到:N5

## 13:35 修复(FE testCompile 4 处受检异常,未跑 maven)
- 进度:36%,当前步骤:第 1 段红修复
- 已读 notes 到:N5。无“停”。
- `/tmp/b3-fe-red.log` 的 4 处 `unreported exception java.lang.Exception` 同因:`assertPlanShowsEvalMode(...)`(自声明 `throws Exception`)与 `assertPlanContains(...)`(`SparkTestBase` 声明 `throws Exception`)在无 throws 的测试方法里调用。修复:只给两个测试方法签名加 `throws Exception`,未动任何断言/行为:
  - `testDivisionUsesSparkDivide`(原 179/181 行调用点)；
  - `testIntDivideAndRemainderUseSparkFunctions`(原 188/189 行调用点)。
- 按要求把同包同类调用扫了一遍(脚本检查 `assertPlanContains|assertPlanNotContains|getFragmentPlan|getPlanAndFragment` 的所有调用点):`SparkPercentileApproxAlignmentTest.planFail` 的调用已在 try/catch 内,其余调用方法均已有 `throws Exception` 或位于 helper 内。本文件其余调用点也已逐个确认无需再改。
- 未跑 maven(按指示)。等待协调者重跑 FE testCompile/红。

## 13:45 红(BE 有效红;FE 红在跑)
- 进度:42%,当前步骤:第 1 段红侧
- 做了:BE 重编完成(`/tmp/b3-be-red3.log`),红证据有效:
  - `80 tests from 8 test suites`,**PASSED 32 / FAILED 48**;失败原文是占位原因("spark_conv is not implemented"),不是编译错误也不是崩溃。
  - 失败覆盖 T3 的算术/除法/字符串/日期/聚合各函数族,以及 T4 的 AND/OR/IF/IFNULL/COALESCE/搜索式 CASE/简单 CASE 短路用例;32 条通过的是"选中行必须报错/常量条件"等守卫,符合预期。
  - 编译错误已修 2 处(`string_view` → `std::string`),重编只需增量;ccache 本轮 27 hits/1749(大部分 TU 因 `expr.h` 与生成物改动必然 miss)。
- 现在:FE 红重跑(`/tmp/b3-fe-red2.log`,已修 4 处 `throws Exception` 编译错误),增量 ~10 分钟。
- 下一步:FE 红有效后进入第 2 段,T3+T4 实现一起写、中途不编译。
- 需要决定:无
- 已读 notes 到:N5

## 13:49 红齐(有效红),进入第 2 段统一实现
- 进度:45%,当前步骤:第 2 段(T3+T4 统一实现)
- 红证据(均为行为不符,无编译错误):
  - BE `/tmp/b3-be-red3.log`:80 tests / 8 suites,PASSED 32,FAILED 48;原文如 `spark_conv is not implemented`。
  - FE `/tmp/b3-fe-red3.log`:56 tests,24 Failures + 3 Errors(3 个 Error 都是 `AssertionFailedError`,例如 `select try_mod(5, 0) ... Expected RuntimeException to be thrown`),覆盖 T1/T3/T4 的改写、版本门禁、CSE、常量折叠、谓词拆分。
  - 过程中修掉 6 处编译问题(BE 2 处 `string_view`,FE 4 处 `throws Exception`)和 1 处工具问题(跳过 clean 后 JaCoCo 二次插桩失败,增量测试改用 `-Djacoco.skip=true`)。
- 现在:两个代理同时写实现,中途不编译;BE 做 T3 全部函数 + T4 惰性求值与 `may_raise_error`,FE 做 T3 改写 + T4 CSE/常量折叠/谓词拆分(N5 口径)+ T1。
- 下一步:两边写完后协调者做一次增量编译跑绿(先 BE 后 FE,串行),再 checkstyle、部署、harness、性能与故障注入。
- 需要决定:无
- 已读 notes 到:N5

## 14:05 第 2 段实现写入完成(未编译、未跑测试,等待协调者增量编译)
- 进度:55%,当前步骤:第 2 段(T3+T4 统一实现)BE 侧写完
- 已读 notes 到:N5。无“停”。
- 红/绿:红沿用 `/tmp/b3-be-red3.log`(80 tests / 8 suites,PASSED 32 / FAILED 48,失败原文为占位);本轮**未编译、未跑任何测试**,绿由协调者一次增量编译给出(定向:BE 相关 gtest)。
- 范围:仅 BE(`be/`),未改 FE、`docs/`、handbook 正文;未 commit、未 push、未部署。
- T3:grep 确认 `spark_math_functions.cpp`/`spark_string_functions.cpp`/`spark_date_functions.cpp`/`array_element_expr.cpp`/`spark_sum.h`/`spark_avg.h`/`spark_integer_sum.h`/`aggregate_resolver_others.cpp` 已无 `Status::NotSupported` 占位;错误文本/错误类按 `/tmp/t3-contract.md`,LEGACY/TRY 按 `out-t3*`。
- T4 改动文件与要点:
  1. `be/src/exprs/expr.h` / `expr.cpp`:新增 `virtual bool may_raise_error() const`,`mutable std::once_flag` + `mutable bool` 惰性缓存,`Expr::prepare` 末尾预热。提前到 prepare 之前也能算,是因为 JIT 替换(`replace_compilable_exprs` → `should_compile`)在树构造阶段就会查询。`compute_may_raise_error()`:任一子节点为真;或函数名在 `kSparkAlwaysRaisingFunctions`;或函数名在 `kSparkEvalModeRaisingFunctions` 且 `eval_mode` 常量(TINYINT literal,聚合 `spark_sum`/`spark_avg` 取第 2 个孩子,其余取最后一个)为 ANSI(1)。
  2. JIT 排除:按 §3.3 允许的“统一在 JIT 入口判断”,只改 `Expr::should_compile`:含 `may_raise_error()` 的子树不进 JIT;未逐个改 `is_compilable`。
  3. `be/src/exprs/selective_eval.h`(新):`evaluate_on_rows(context, expr, chunk, rows)` 与 `scatter_into(dst, compact, rows)`;快速路径:空选(返回同类型空列;无 slot 时返回 nullptr)、全选(直接在原 chunk 求值)、无 slot(返回 nullptr 交回调用方整块求值);其余构造只含 `get_slot_ids()` 报告的 slot 的子 chunk(先 `unpack_and_duplicate_const_column` 再 `append_selective`)。
  4. `be/src/exprs/compound_predicate.cpp`:AND 右边只在“左边 TRUE 或 NULL”的行求值,OR 右边只在“左边 FALSE 或 NULL”的行求值(三值逻辑:NULL 不短路);`combine_and/combine_or` 用 `ColumnViewer` + `ColumnBuilder` 按三值逻辑合并,`build(false)` 保证无非空行时结果不可空。
  5. `be/src/exprs/condition_expr.cpp`:IF(THEN 只在 TRUE 行、ELSE 在 FALSE/NULL 行)、IFNULL/NVL(右边只在左边 NULL 行)、COALESCE(第 k 个参数只在前面的参数全 NULL 的行;compact 列包含“仍为 NULL 继续向后”的行,因此用显式 `owner[]/position[]/argument_lengths[]` 而不是每参数游标);IFNULL 惰性结果可空,IF 可空性由实际选中的两个分支列决定。
  6. `be/src/exprs/case_expr.cpp`:搜索式 CASE(WHEN_i 在剩余行求值、THEN_i 只在命中行求值、ELSE 在剩余行)与简单 CASE(操作数整块求值一次,WHEN 比较值只在剩余行求值,命中用 `Column::equals(pos, *operand_data, row, false) == Column::EQUALS_TRUE`,操作数为 NULL 不匹配并落到 ELSE);结果用一个 `LazyBranch` + `owner/position` 组装,可空性只由实际选中的分支决定。惰性路径只在“某个分支/操作数 `may_raise_error()`”且 `chunk != nullptr` 时进入,原有整块路径与集合类型的选择求值路径保持不变;NVL2 由 FE 改写为 IF,未单独改。
  7. `be/src/exprs/agg/factory/aggregate_resolver_others.cpp`:`spark_avg`/`spark_sum`(整数)改用 `add_aggregate_mapping_variadic` 并显式传 `SparkAvgNullPred`/`SparkSumNullPred`/`SparkIntegerSumNullPred`,保留 `eval_mode` 实参供逐行 update 读取。
- 与 §3.2 的偏差(记录,不改):`case_expr.cpp` 原有 `_evaluate_on_owned_rows` 仍保留,服务于既有 `case_when_selective_eval_ratio` 集合类型选择路径;新的公共实现放在 `selective_eval.h`,两处逻辑等价但未合并,避免在唯一一次编译前改动既有选择路径的行为。`scatter_into` 已按 §3.2 提供,但各构造用 `owner/position` 逐行组装(一个目标行可能来自多个分支的 compact 列),当前无调用点。
- 待确认/风险(供协调者编译时留意):`evaluate_on_rows` 对“无 slot 分支”返回 `nullptr`,调用方回退整块求值;`may_raise_error()` 的缓存假设 prepare 后树不再被改写(JIT 替换发生在 prepare 之前,被替换的子树一定不可报错,故缓存不会被推翻)。
- 需要决定:无

## 14:08 补记(同属第 2 段实现,仍未编译)
- 已读 notes 到:N5。无“停”。
- `be/src/exprs/array_element_expr.cpp`:`may_raise_error()` 补上子节点传播——数组访问本身在 ANSI 越界模式下返回 true,否则回退 `Expr::may_raise_error()`。原因:`arr[cast(s as int)]` 的报错可能来自下标子表达式;T4 的触发条件必须看到子树里的报错函数。
- 其余文件与上一条相同,无新增编译/测试动作;仍在等协调者一次增量编译。

## 14:52 第 2 段 FE 实现写入完成(未编译、未跑 maven/测试,等待协调者一次增量编译)
- 进度:60%,当前步骤:第 2 段(T3+T4 统一实现)FE 侧写完,停下等编译
- 已读 notes 到:N6。无“停”。N6 是纯 BE 风险(`evaluate_on_rows` 空选回退整块),FE 侧无对应改动。
- 红/绿:红沿用 `/tmp/b3-fe-red3.log`(56 tests,24 Failures + 3 Errors,均为行为不符);本轮**未编译、未跑 maven、未跑测试**,绿由协调者一次增量编译给出。
- 范围:仅 `fe/`,未改 `be/`、`gensrc/`、`docs/`、handbook 正文;未 commit、未 push、未部署;未用 `-Dcheckstyle.skip`,未动 allowlist。
- T1(`spark.sql.ansi.enabled` 不再改 `sql_mode`):
  1. `qe/SetExecutor.java`:删除 `afterExecute` 调用,保留 `beforeExecute`(warnings + strict 检查)。
  2. `connector/parser/spark/SparkSetStmt.java`:删除整个 `afterExecute(ConnectContext)` 与 `SparkConfMapper` import;`ansiMode` 字段/getter 保留,只记录解析值;类注释改为 ANSI 由 `spark_ansi_enabled` 驱动。
  3. `qe/SparkConfMapper.java`:删除 `applyAnsiSqlMode(...)` 与 `DdlException` import;`Result.ansiMode` 仍解析。
- T4(惰性求值 CSE):
  4. `connector/parser/spark/SparkRaisingFunctions.java`(新,本段实现):`skipConditionalReuse(SessionVariable)`(spark 方言 + ANSI 才 true)与 `containsRaisingFunction(ScalarOperator)`(子树扫描;`EVAL_MODE_FUNCTIONS` 要求最后一个实参是常量 TINYINT 1,`ALWAYS_RAISING_FUNCTIONS` 直接算)。名单与 `be/src/exprs/spark_errors.h` 逐项对齐:27 个 eval-mode + 6 个 always-raise(`try_*` 不在名单,`spark_string_to_int_ansi` 等 ANSI 转换在);`try_to_number`/`try_make_timestamp` 仍拒绝、fn_id 400150 仍保留、`make_timestamp` 拒绝文案未动。
  5. `sql/optimizer/rule/tree/exprreuse/ScalarOperatorsReuse.java`:`allowThrowException` 委托 `skipConditionalReuse`(方法体本段前已接好,本段只把占位注释换成最终 T4 说明)。
- N5(谓词拆分,只做 OLAP):
  6. `sql/plan/PlanFragmentBuilder.java`:`visitPhysicalOlapScan` 的 `Utils.extractConjuncts` 换成新 helper `extractConjunctsForOlapScan`;仅 Spark+ANSI 生效,找出第一个/最后一个含报错函数的顶层合取项 `f`/`l`,把 `[max(0,f-1)..l]` 用 `Utils.compoundAnd` 合成一个合取项,`[0..start-1]` 与 `[l+1..]` 仍独立。`f-1` 是紧邻守卫(如 `x <> 0`),`dt` 等更早项保持独立以参与分区裁剪/zone map;`f==0&&l==0` 原样返回。非 OLAP 扫描(hive/iceberg/paimon/... )本批不改,作为边界记录。
- T3(FE 改写,本段前已落盘,编译时一并验):
  7. `FunctionAnalyzer`(pinned spark 重载按返回类型匹配,`spark_cast_integral` 四个同签名重载)、`DecimalV3FunctionAnalyzer`(`spark_pmod`/`spark_remainder`/`spark_cast_integral` 的 DECIMAL 分支)、`ExpressionAnalyzer`(算术/新 Cast 的 Spark 改写入口、`CollectionElement` 标记)、`SparkFunctionRewriter`(整型加/减/乘/除/`div`/`%`、DECIMAL 检查包裹、`round`/`abs`/`avg`/`sum`/`unix_timestamp`/`pmod`/`conv`、字符串→数值/日期 cast)、`SparkDateTimeFunctions`、`SparkStringFunctions`、`SparkExprBuilder`、`SparkCollectionFunctions`、`SparkExprs`、`SparkMathAggFunctions`、`FunctionSet`、`SparkTypeCoercion`、`ExprToThrift`、`ScalarOperatorToExpr`、`SqlToScalarOperatorTranslator`、`BaseScalarOperatorShuttle`、`DecodeContext`、`CollectionElementOperator`、`FunctionCallExpr`;parser 侧 `ArithmeticExpr`、`CastExpr`、`CollectionElementExpr`。
  8. `SparkFunctionAlignment.java`:从 `ACCEPT_DOCUMENTED` 删除 `abs` 条目(`abs` 已进入 `REWRITTEN_NAMES`,否则 `assertDisjoint` 失败)。
  9. `SparkFunctionCatalog.java`:用指定生成器重新生成(`/tmp/func_mapping.csv`),只删除 4 个过期条目 `try_add`/`try_multiply`/`try_subtract`/`try_sum`;未手改。适配器注册名 ∩ catalog = 空。
- 风险/需要决定:
  - **N5 要求的两条测试在 FE 测试树中不存在**:`testPartitionPredicateStillPushedDownWithRaisingConjunct`(range 分区 + `PREDICATES:`/`partitions=` 断言)与 `testNonAnsiOrNonSparkDialectStillSplitsConjuncts`(反例)。按协调者“测试类已经写好,不需要再改测试”的指示**未新增**;`testRaisingConjunctsStayInOneAndExpression` 存在且实现后应转绿。是否补这两条请协调者定(需要决定)。
  - N5 语义边界(已按 note 实现并记录):`[0..start-1]` 前缀谓词在整块 chunk 上先行求值;若更早的前缀谓词本身是 raising 的守卫(不与 raising 相邻),报错行为可能与 Spark 严格从左到右不同。非 OLAP 扫描不分组。
  - 未编译带来的残余风险已静态自查:`isTinyint()`、`ConstantOperator.createTinyInt` 的 `Byte`、`Utils.compoundAnd(Collection)`、`CallOperator.getArguments()/getFnName()`、`SparkSemantics.of(SessionVariable)` 签名均已核对。
- 下一步:协调者一次增量编译(先 BE 后 FE),再 checkstyle;FE 侧无 maven/测试动作。

## 15:06 补记(按协调者要求补 N5 两条测试,仍未编译)
- 已读 notes 到:N6。无“停”。N6 的 `evaluate_on_rows` 空选风险属 BE,与 FE 无关;`ansi_short_circuit` 探针已扩到 26 条,不需要我改。
- 文件:`fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkAnsiLazyEvaluationTest.java`(仅测试,未改生产代码)。
- 新增 `testNonAnsiOrNonSparkDialectStillSplitsConjuncts`:同一 SQL `v1 <> 0 and 10 div v1 > 1`,分别在 Spark+ANSI=false 与 `sql_dialect='starrocks'`+`spark_ansi_enabled=true` 下规划;结构断言不存在“同时含 `<> 0` 与除法”的 AND 合取项,并确认除法谓词仍是独立顶层合取项(防止空/过度简化误判)。
- 新增 `testPartitionPredicateStillPushedDownWithRaisingConjunct`:建 range 分区表 `spark_lazy_part`(`PARTITION BY RANGE(dt)`,p1 [0,10), p2 [10,20)),SQL `dt = 5 and v1 <> 0 and 10 div v1 > 1`;断言 `partitions=1/2`、`PREDICATES:` 中仍有 `dt = 5`(dt 独立下推),同时 raising 段与守卫 `v1 <> 0` 合成一个 AND。finally 中 dropTable。
- 测试辅助:扩展 `isAndOfBoundAndDivide` 的除法 token 判定到 StarRocks 的 `DIV`(大小写不敏感),新增 `containsDivide`;`testRaisingConjunctsStayInOneAndExpression` 行为不变。
- 未跑 maven/测试;等协调者一次增量编译验证。

## 16:04 进行中(实现完成,绿跑首轮;N6 返工)
- 进度:62%,当前步骤:第 2 段绿跑
- 做了:
  - BE 与 FE 的实现都已写盘。BE:惰性求值框架 + 全部 T3 函数;FE:spark_* 改写、DECIMAL 检查、字符串/日期 cast、T1 删 `applyAnsiSqlMode`、CSE `skipConditionalReuse`、N5 合取项门控(OLAP,只合成含报错函数段 + 紧邻守卫)、`SparkFunctionCatalog` 重生成(移除 4 条过期 try_*)。
  - notes N6(14:36)指出空选回退风险,已转给 BE 代理:空选时不论有无 slot 一律返回空列,不回退整块求值;补 gtest 四条。期望值已在 3.5.2/4.2.0 ansi=true 实测一致:`(5)`→`5,1.0`、`(0),(5)`→`DIVIDE_BY_ZERO`、`if`/`or` 单行不报错。
  - 已补 `ansi_short_circuit` 探针 `ansi_sc_23..26`(共 26 条)并在真 Spark 上校验通过。
  - FE 侧补充:N5 要求的两条测试(`testNonAnsiOrNonSparkDialectStillSplitsConjuncts`、`testPartitionPredicateStillPushedDownWithRaisingConjunct`)原先缺失,已要求 FE 代理补。
- 绿跑首轮:BE `starrocks_test` 编译在 `array_element_expr.cpp:119` 报 `redeclaration of uint32_t prev`(test_objs 已到 89%),已转 BE 代理与 N6 一起修;修完只需重编该 TU + 链接。FE 绿跑待 BE 修好后串行进行。
- 下一步:BE 修复后重编并跑 `SparkAnsi*:SparkSelectiveEval*`;FE 补测试后增量绿跑。
- 需要决定:无
- 已读 notes 到:N6

## 15:02 修 N6 空选回退 + 编译错误(未编译、未跑测试)
- 已读 notes 到:N6。无“停”。
- 编译错误:`be/src/exprs/array_element_expr.cpp` 同一作用域重复声明 `uint32_t prev`(第 119 行)。改为复用已有的 `prev = offsets[0];`,并顺手把两行 121 字符的 `array_nulls/index_nulls` 折行(列宽 120)。
- N6 修复:`be/src/exprs/selective_eval.h` 空选(`rows.empty()`)不再区分有无 slot,一律返回 `ColumnHelper::create_column(expr->type(), expr->is_nullable())` 的空列,绝不返回 nullptr,调用方因此不可能回退整块求值;非空选且无 slot 时仍返回 nullptr 回退整块(有行选中,Spark 也会报错)。同步更新 `evaluate_condition_branch`(condition_expr.cpp)、`evaluate_case_branch`(case_expr.cpp)与头文件的契约注释。
- 新增 BE gtest(`be/test/exprs/spark_selective_eval_test.cpp`,共 5 个):
  - `MockConstantRaisingExpr`:不读任何 slot、`may_raise_error()=true`、每次求值即返回 `DIVIDE_BY_ZERO`,并计数求值次数(用来证明“没被求值”)。
  - `searchedCaseSlotFreeRaisingThenIsNotEvaluatedOnUnselectedRows`(对应 ansi_sc_23,x=5 → 1.0,求值次数 0);
  - `searchedCaseSlotFreeRaisingThenRaisesWhenSelected`(对应 ansi_sc_24,(0),(5) → DIVIDE_BY_ZERO);
  - `ifSlotFreeRaisingThenIsNotEvaluatedWhenNoRowSelectsIt`(对应 ansi_sc_25,x=5 → 1.0,求值次数 0);
  - `orSkipsSlotFreeRaisingRightWhereLeftIsTrue`(对应 ansi_sc_26,x=5 → true,求值次数 0);
  - `evaluateOnRowsWithEmptySelectionNeverEvaluatesTheBranch`(直接固定 helper 契约:空选返回非空、非 const、非 nullable、size 0 的列,且 branch 求值次数 0)。
  - 测试辅助:新增 `make_if_as(LogicalType, ...)`、`make_searched_case_as(LogicalType, ...)`(原 `make_if`/`make_searched_case` 转调,保持 TYPE_INT)与 `expect_double`;1/0 用例按 DOUBLE 结果断言 1.0。
- 其他:expr.cpp 的 `#include "exprs/spark_errors.h"` 移到字母序位置。
- 仍未编译、未跑测试;无“需要决定”。

## 16:40 绿跑 2 个失败的处理:1 修,1 需要决定(未编译、未跑 maven)
- 已读 notes 到:N6。无“停”。范围仍只有 `fe/`;未 commit/push/部署;未跑 maven;未动 allowlist。
- 失败 1(已修)`testDecimalArithmeticIsWrappedInSparkDecimalCheck`:
  - 根因:`SparkFunctionRewriter.rewriteAddSubtractMultiply` 开头 `if (!isIntegral(lt) || !isIntegral(rt)) return null;`,DECIMAL 的 `+ - *` 根本到不了已实现的 `rewriteDecimalArithmetic`;只有 `/`(`rewriteDivide`)和 `%`(`rewriteRemainder`)有 DECIMAL 分支。
  - 修法:`rewriteAddSubtractMultiply` 在整型分支之前加 DECIMAL 分派:两侧都是 DECIMALV3 且非 DECIMAL256 时调 `rewriteDecimalArithmetic`(与 `rewriteDivide` 同条件);LEGACY 下该函数返回 null,保持原生算术。混合 DECIMAL+INT/浮点仍走原生分析(与 `/` 的现有条件一致,见边界)。
  - 同时按契约 §4 把返回类型改到 `DecimalV3FunctionAnalyzer`:`rewriteDecimalArithmetic` 不再 `setSparkPinnedReturnType`,改为 `ctx.analyze(call)` 后 `castTo(resultType, call, ctx)`;`DecimalV3FunctionAnalyzer.getDecimalV3Function` 在 SPARK_PMOD 分支前新增 `spark_decimal_check`/`spark_decimal_div_check`(`argumentTypes.length==4` 且前三参 DECIMALV3)分支,`newFn.setRetType(DECIMAL128(arg0.precision, arg0.scale))`。arg0 是 FE 已 cast 到 `DECIMAL128(p_res,s_res)` 的被包结果,故 BE 从 `context->get_return_type()` 读到的就是 Spark 结果 p/s;若 resultType 是 DECIMAL32/64,函数外再 cast 回原类型(契约“保持节点类型”)。
- 失败 2(需要决定,未改)`testImplicitStringToDoubleConversionUsesTheSparkFunction`:
  - 事实:失败在 LEGACY 断言(测试 247 行 → `assertAnsiAndLegacy` 130 行),表达式是 `.ifnull(ta, CAST(tf AS VARCHAR(20)))`;ANSI 断言已绿。
  - `castTo` 并没有漏接:同批 `testCastToUsesTheSparkStringToFunctions`(直接调 `SparkTypeCoercion.castTo(VARCHAR→DOUBLE/FLOAT/DECIMAL/DATE/DATETIME/BOOLEAN)`,ansi 两态)与 `testStringCastsUseTheSparkStringToFunctions`(显式 `CAST(str AS t)`)都是绿的。LEGACY 用例里根本没有 string→double 转换:非 ANSI 下 `nvl(VARCHAR, DOUBLE)` 的公共类型是 VARCHAR,插入的是 double→VARCHAR。
  - 依据:Spark 3.5.2 `TypeCoercion.scala:892 stringPromotion`(`(StringType, t: AtomicType)` 且非 BINARY/BOOLEAN → `StringType`;DOUBLE 是 AtomicType),`Nvl` 是 `RuntimeReplaceable` over `Coalesce`(3.5.2 与 master 相同),`Coalesce` 走 `findWiderCommonType`。仓库内实测:`research/evidence-p2/out-t2-35-false.txt:9` 非 ANSI `typeof(nvl('1',1))`=string;第 2 批规格与 `SparkTypeCoercionFunctionTest:141`、`SparkTypeCoercionTest:201` 也把非 ANSI nvl=string 定为验收。
  - 结论:要让这条 LEGACY 断言变绿,必须把非 ANSI 的 `nvl/coalesce(VARCHAR, DOUBLE)` 公共类型改成 DOUBLE(至少对浮点另一侧),这与 Spark 实测和 batch2 已固化的 stringPromotion 相反,属超出 T3/T4 的语义变更。请协调者在下列二选一后告知:(a) 断言改为只要求 ANSI 侧的 `spark_string_to_double`(或删 LEGACY 半条);(b) 明确批准这一偏离,我再改 `analyzeSparkCoalesce`(建议只对 FLOAT/DOUBLE 另一侧特判,避免动 `nvl('1',1)` 的既有断言)。
- 风险/边界:DECIMAL `+ - *` 目前只包 DECIMAL+DECIMAL;`tj + 1` 这类 DECIMAL+整型仍走原生算术(与 `/`、`%` 的现有条件同,未在本批扩)。未编译,静态自查仅覆盖新增分支的类型/常量。
- 下一步:等协调者对失败 2 的决定;FE 侧无 maven/测试动作。
- 需要决定:失败 2 的 LEGACY 断言(见上)
- 已读 notes 到:N6

## 16:52 失败 2 按协调者决定 (a) 改测试(不动生产代码,未跑 maven)
- 已读 notes 到:N6。无“停”。范围仅 `fe/` 的测试文件;未 commit/push/部署;未跑 maven。
- 决定:(a) 改测试,不改实现。LEGACY 下 `nvl(VARCHAR, DOUBLE)` 公共类型是 VARCHAR、方向 double→VARCHAR,实现正确;改公共类型会推翻 batch 2 已固化的 `nvl('1',1)`=string 与 Spark 实测,不做。
- 文件:`fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkAnsiArithmeticRewriteTest.java`,方法 `testImplicitStringToDoubleConversionUsesTheSparkFunction`(加 `throws Exception`):
  1. `select nvl(ta, tf) from tall` 只保留 ANSI 断言(`assertCall(..., "spark_string_to_double", ANSI)`);加注释说明 LEGACY 下 stringPromotion 让字符串成为公共类型、转换方向相反,因此没有 string→double。
  2. LEGACY 补 `assertNull(findFunction(output("select nvl(ta, tf) from tall", false), "spark_string_to_double"))`,把“LEGACY 没有该转换”固定住。
  3. 新增真正发生提升的 LEGACY 用例 `select ta + tf from tall`(VARCHAR + DOUBLE,StringPromotionTypeCoercion 把字符串一侧转 DOUBLE):`assertCall(..., LEGACY=0)` + `assertPlanShowsEvalMode(..., "spark_string_to_double", 0)`,先显式 `setSparkAnsiEnabled(false)`。`new IntLiteral(0)` 会窄化为 TINYINT(fe-parser IntLiteral.init),计划行按 `, 0)` 渲染,`assertPlanShowsEvalMode` 可用。
- 失败 1 的生产代码修改保持(见 16:40 条):DECIMAL `+ - *` 在 ANSI 下走 `rewriteDecimalArithmetic` → `spark_decimal_check`,返回类型由 `DecimalV3FunctionAnalyzer` 设 DECIMAL128(p_res,s_res),函数外 cast 回 DECIMAL32/64。
- 下一步:协调者串行重跑 FE 绿跑。
- 需要决定:无
- 已读 notes 到:N6

## 16:57 绿侧进展(FE 全绿;BE 81/85)
- 进度:78%,当前步骤:绿跑
- 做了:
  - FE 绿测 `/tmp/b3-fe-green2.log`:58 tests,`Failures: 0, Errors: 0`,BUILD SUCCESS。两个失败的处理:DECIMAL `+ - *` 的 ANSI 分支补上 `rewriteDecimalArithmetic` + `spark_decimal_check`(返回类型在 `DecimalV3FunctionAnalyzer` 设置);`nvl(VARCHAR,DOUBLE)` 的 LEGACY 断言属测试错误,改为只断言 ANSI,并新增 `ta + tf` 的 LEGACY 隐式提升用例(实现未动,维持 batch 2 的 stringPromotion)。
  - FE 全量 Spark 套件 + `ExpressionAnalyzerTest` + `TypeTest` 正在跑(`/tmp/b3-fe-full.log`)。
  - BE 绿测 `/tmp/b3-be-green.log`:85 tests,81 通过,4 失败:`SparkAnsiCastIntegralTest.fromBigint/fromDecimal`(ANSI 窄化溢出期望 NULL 行 vs 实际非 NULL)与 `SparkSelectiveEvalTest.simpleCaseNullOperandUsesElse/simpleCaseResultNullability`(测试 helper 的 `row < column->size()` 边界断言 1 vs 1)。已交 BE 代理核对,要求先判断是实现错还是测试期望错;helper 的 off-by-one 不得靠改实现绕过。
- 下一步:BE 修复后重编该 TU + 链接并跑 gtest;FE 全量绿后做部署前 clean 编译 + checkstyle,再构建 BE 部署二进制(`build_Release` 的 `starrocks_be`)。
- 需要决定:无
- 已读 notes 到:N6

## 15:40 绿跑 4 个失败修复(未编译、未跑测试)
- 已读 notes 到:N6(之后无新条目)。无“停”。
- 失败 1、2(`SparkAnsiCastIntegralTest.fromBigint`/`fromDecimal`,spark_ansi_functions_test.cpp:134):**根因不是 ANSI,而是 TRY**。日志行 134 是 `expect_row(..., std::nullopt)` 里的 `EXPECT_TRUE(is_null)`,失败的是文件末尾 `expect_row<int8_t>(try_result, 0, std::nullopt)`;ANSI 的 `expect_error(..., "CAST_OVERFLOW")` 是通过的。
  - 实现缺陷:`SparkMathFunctions::cast_integral` 只在 `mode == ANSI` 时计算 `overflow`,所以 TRY(以及 LEGACY)拿不到 overflow 标志,TRY 走到 `wrap_integral` 回绕出 44 而不是 NULL。契约第 3 节要求三种源(BIGINT/DOUBLE/FLOAT/DECIMAL)的 TRY 都是 NULL。
  - 修复:`be/src/exprs/spark_math_functions.cpp` 三个源分支的 overflow 判定改为与模式无关;ANSI 仍 raise、TRY 仍 `append_null`、LEGACY 仍落到 `wrap_integral`(回绕值不变)。同时给 `fromDouble`/`fromFloat` 各补一条 TRY 溢出→NULL 的断言(同一条实现路径,之前没覆盖)。
- 失败 3、4(`simpleCaseNullOperandUsesElse`/`simpleCaseResultNullability`):**不是 helper off-by-one**,`expect_int` 的断言是对的。这两条是唯一走 eager 简单 CASE 路径的用例,而 eager `evaluate_case()` 用 `size = when_columns[0]->size()` 当行数;测试里第一个 WHEN 用的是 `MockConstVectorizedExpr`(ConstColumn 逻辑长度 1),于是结果只有 1 行。产品实现未改:按协调者要求不改实现,也不改断言去容忍 1 行;改为把这两条测试的 WHEN 换成逐行的 `MockColumnExpr`(varchar 列,num_rows 行),继续测“NULL operand 走 ELSE”和“结果可空”的原意。
  - 范围外发现(仅记录,未修):eager `evaluate_case()` 对“第一个 WHEN 是常量”的简单 CASE 用 `when_columns[0]->size()`(=1)当行数;FE 的 `AstBuilder.visitSimpleCase`/`CaseWhenOperator` 会保留 `has_case_expr=true`,只有 JIT 路径绕开它(test/sql 里唯一的简单 CASE 用例 `test_jit_case_when_mixed_types` 设了 `jit_level=-1`)。建议后续单独评估。
- 顺带:新测试文件里三行超过 120 列的初始化列表按 clang-format 风格折行(未改语义)。
- 仍未编译、未跑测试;无“需要决定”。

## 17:10 N7:DECIMAL 与整型混合按 Spark 规则提升 + 断言(未编译、未跑 maven)
- 已读 notes 到:N7。无“停”。范围仅 `fe/`;未 commit/push/部署;未跑 maven;未动 allowlist。
- N7-2 核实:第 2 批 `SparkTypeCoercion.arithmetic` 只在有字符串操作数时给公共类型(`SparkTypeCoercion.java:153-156` `if (!a.isStringType() && !b.isStringType()) return Optional.empty();`),DECIMAL+INT 到 rewrite 时**不会**插入 INT→DECIMAL;所以旧分支(`lt.isDecimalV3() && rt.isDecimalV3()`)对 `decimal(38,0) + 1` 返回 null、不加 check。结论:必须由 rewriter 按 Spark 规则提升整型一侧。
- 实现(仅 FE,`SparkFunctionRewriter`):
  - `rewriteAddSubtractMultiply`:`lt.isDecimalV3() || rt.isDecimalV3()` 即分派 `rewriteDecimalArithmetic`;DECIMAL 与 DOUBLE/FLOAT/STRING 混合在该函数里因 `decimalOperandType` 返回 null 而回落原路径(即 Spark 的 DOUBLE 行为)。
  - `rewriteDivide`:DECIMAL 与 DECIMAL/整型混合(非 DECIMAL256)也走 `rewriteDecimalArithmetic`;DECIMAL 与浮点仍走 `spark_divide`(DOUBLE)。于是 ANSI 下 `1.5 / 0` 走 `spark_decimal_div_check`、结果类型 decimal(7,6)(与 `out-t3-35-false.txt:9` 的 Spark 实测一致);LEGACY 保持原生 DECIMAL 除法(不再落回 DOUBLE)。
  - `rewriteDecimalArithmetic`:操作数类型改用既有 `decimalOperandType`(与 Spark `DecimalPrecision.nondecimalAndDecimal` 对齐:整型**字面量**取自身位数 decimal(digits,0),整型**列**按 `DecimalType.forType` → tinyint 3/smallint 5/int 10/bigint 20),DECIMAL256 仍返回 null(不进本批);两侧都能提升才继续,LEGACY 仍返回 null(原生节点)。
- N7-1 断言(`SparkAnsiArithmeticRewriteTest`):
  - 新增 `testDecimalPlusIntegralPromotesTheIntegralSide`:`select cast(99999999999999999999999999999999999999 as decimal(38,0)) + 1 from t0` ANSI 下 AST 含 `spark_decimal_check`(eval_mode=1)、类型 decimal(38,0),并用 `assertPlanShowsEvalMode` 钉住**计划行**仍含该函数(eval_mode 1);LEGACY 无 check。
  - 同测试:`tj + 1`(字面量 → decimal(1,0))→ decimal(10,3);`tj + tc`(INT 列 → decimal(10,0))→ decimal(14,3);`1.5 / 0` → `spark_decimal_div_check` + decimal(7,6)。
  - 新增 `testDecimalWithFloatingPointStaysDouble`:`tj + tf`、`tj / tf` 在 ANSI/LEGACY 都无 decimal check,类型 DOUBLE(Spark nondecimalAndDecimal → DoubleType)。
- 常量折叠自查(未改代码):`FoldConstantsRule` 的 null 参数快捷路径只对“参数已成 NULL 常量”的调用生效;溢出场景里 FE `addDecimal` 折成 DECIMAL256(39,0) 常量,`ScalarOperatorEvaluator` 回写 DECIMAL128(38,0) 失败时返回原 call(不变成 NULL),因此 `spark_decimal_check` 及其 value 保持非常量、计划里仍在,BE 才能报错。
- 边界(记录,未改):
  1. LEGACY 的 DECIMAL 结果类型仍是 StarRocks 原生规则(`tj + 1` 原生 decimal(14,3),Spark 为 decimal(10,3);`1.5 / 0` 原生 DECIMAL 而非 Spark decimal(7,6)),值一致,类型差只在 LEGACY;`t3.sql:15` LEGACY 两边都是 decimal(38,0)/NULL。
  2. DECIMAL + DOUBLE 两模式都走 DOUBLE,与 Spark 一致。
  3. DECIMAL256 维持旧行为(不包 check,`/` 也不改道)。
- 未编译、未跑 maven;下一步等协调者串行重跑 FE。
- 需要决定:无
- 已读 notes 到:N7

## 17:10 绿(BE 85/85);FE 全量回归处置中
- 进度:78%,当前步骤:FE 全量回归修复 + BE 部署制品构建
- 做了:
  - BE 绿测 `/tmp/b3-be-green2.log`:85 tests / 8 suites,**85 全部通过**(EXIT=0)。修复内容:TRY 模式下 `cast_integral` 的 overflow 判定与模式解耦(ANSI 报 `CAST_OVERFLOW`、TRY 置 NULL、LEGACY 回绕)、补 DOUBLE/FLOAT 源 TRY 断言、eager 简单 CASE 测试改用逐行列;另外记录一个范围外发现(eager 简单 CASE 第一 WHEN 为常量列时用 `when_columns[0]->size()` 当行数,正常 SQL 走不到,仅 JIT 路径可绕过)。
  - FE 全量 `/tmp/b3-fe-full.log`:550 tests,**36 Failures + 2 Errors**,分布 16 个类;已交 FE 代理分类处置(预期行为变化更新断言 vs 真实缺陷修实现)。已知真实缺陷线索:`spark_sum(bigint)` 缺 eval_mode 实参(HAVING/窗口/子查询路径)、`spark_cast_integral` wildcard decimal 注册、`'5' % 2` ANSI 类型、`select -dt` 语义回归、`SparkSemanticsUsageTest` 静态守卫误报。
  - BE 部署制品(`build_Release` 的 `starrocks_be`)已开始增量构建,日志 `/tmp/b3-be-deploy-build.log`,供部署阶段使用。
- 下一步:FE 分类修复后重跑全量;FE 侧再做部署前 clean 编译 + checkstyle;然后写"待部署确认"。
- 需要决定:无
- 已读 notes 到:N7

## 17:40 待决定 FE 全量 36 F + 2 E 分类处置完成(未编译、未跑 maven)
- 进度:78%,当前步骤:FE 全量回归修复(第 3 批绿跑)
- 已读 notes 到:N7(其后 N8 17:16 已读,并按 N8 的硬规矩给出下面的断言变更表)。无“停”。范围仅 `fe/`;未 commit/push/部署;未跑 maven;未动 allowlist。
- 落盘位置:worktree `/home/app/workspaces/starrocks/sr-worktrees/port41`(branch `feature/spark-sql-dialect-4.1`)。生产文件 mtime 17:16–17:25,测试 17:16–17:22(协调者看到的 15:55 应是主 checkout 的 mtime)。
- 红证据:`fe/fe-core/target/surefire-reports/`(550 tests,36 Failures + 2 Errors,16 个类)。

### 一、判定为“真实缺陷、已改实现”(5 处生产代码,覆盖 6 条失败)
1. `QueryAnalyzer.visitPivotRelation`(17:16):pivot 重建聚合调用时只保留 CASE 实参,丢掉 j>=1 的 eval_mode → `No matching function with signature: spark_sum(bigint(20))`(`SparkQueryExtTest.testPivot` ERROR)。改为复制原调用的 j>=1 子节点。
2. `FunctionAnalyzer.bindPinnedSparkDecimalArgs` + `ExpressionAnalyzer` 调用(17:16):pinned overload 取到注册表里的 wildcard DECIMAL128,plan 期 `ImplicitCastRule` 拒绝(`Resolved function spark_cast_integral has wildcard decimal as argument type`,`SparkFunctionAlignmentTest.testCastOfDecimalToIntegerWrapsLikeSpark` ERROR)。用实际 DECIMAL 实参类型替换 wildcard。
3. `SparkFunctionRewriter.rewriteRemainder`(17:25):ANSI 下 `'5' % 2` 走 DOUBLE。改法:字符串操作数经 `SparkTypeCoercion.arithmetic` 提升(ANSI STRING+INT→BIGINT)。修 `SparkTypeCoercionResultTypeTest.testModKeepsThePromotedType`、`SparkTypeCoercionAnalyzerTest.testAnsiStringArithmetic` 的类型断言。
4. `SparkFunctionRewriter.rewriteIntDivide`(17:25):`1 div 2` 的 INT→BIGINT 由 resolver 补成隐式 cast,视图不保留。改用 `SparkTypeCoercion.castTo(..., BIGINT, ansi)` 写显式 cast(`SparkTypeCoercionResultTypeTest.testDivIsBigint`)。
5. `SparkFunctionRewriter.rewriteUnaryMinus`(17:25):`select -dt` / `-ts` 在批 3 后不再报错(`SparkDateArithmeticTest.testMultiplicativeOperatorsOnDatesAreErrors`)。DATE/TIMESTAMP 操作数改走 `parameterMismatch(..., "(\"NUMERIC\" or ...)")`,抛实测的 `[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]`。

### 二、判定为“预期行为变化”,只更新断言(32 条)
- 函数名/实参:`spark_conv(..., eval_mode)`(4 条);`spark_to_*/spark_unix_timestamp(..., 0)`(6 条);整数 `sum`→`spark_sum` 的计划文本(2 条);`spark_add` 计划文本(1 条);`spark_string_to_timestamp` 计划文本(1 条)。
- 表达式形态:`coalesce`→`spark_cast_integral`(1 条,其中裁剪断言另见“需要决定”);字符串转换 CAST→`spark_string_to_*`(`SparkTypeCoercionTest` 3 条 + 四个 helper 类 9 条)。
- 下标/元素访问:`c2[1]`→`c2[0]` 等 0-based 原生元素访问(1 条,含 5 个断言);`reverse`→`c2[-1]`(1 条)。
- 算术节点:整数算术 `ArithmeticExpr`→`FunctionCallExpr`(1 条)。
- 静态守卫白名单:`SparkSemanticsUsageTest`(1 条,`SparkRaisingFunctions` 在优化期无 call node)。

### 三、N8 断言变更表(类名 | 方法 | 旧期望 | 新期望 | 依据)

依据缩写(均为仓库内实测文件,路径 `research/evidence-p2/`;t2/t3 文件有 1 行 `SPARK ...` 头时行号已按实际行给出):
- E1 `'5' % 2` / `1 div 2`:t2.sql:16 → `out-t2-35-true.txt:17`、`out-t2-42-true.txt:17` 为 `bigint`;`out-t2-42-false.txt:17` 为 `double`;`1 div 2` 三份均为 `bigint`。
- E2 整数算术类型与回绕:t3.sql:1-7,52 → `out-t3-35-false.txt:1-7,52`(`int`、`-2147483648`、`tinyint`);`out-t3-42-true.txt:53` 仍 `int/tinyint`,`out-t3-42-true.txt:2` 为 `ARITHMETIC_OVERFLOW`。
- E3 字符串 CAST:t3.sql:17-23 → LEGACY `out-t3-35-false.txt:17-23` 为 NULL;ANSI `out-t3-35-true.txt:18-24`、`out-t3-42-true.txt:18-24` 为 `CAST_INVALID_INPUT`;`out-t3-42-false.txt:18-24` 为 NULL。
- E4 整数窄化 CAST:t3.sql:24 → `out-t3-35-false.txt:24` = `44`(回绕);`out-t3-35-true.txt:25`、`out-t3-42-true.txt:25` = `CAST_OVERFLOW`;`out-t3-42-false.txt:25` = `44`。
- E5 整数 sum:t3.sql:27 → `out-t3-35-false.txt:27` = `-9223372036854775808`(回绕);`out-t3-35-true.txt:28`、`out-t3-42-true.txt:28` = `ARITHMETIC_OVERFLOW`;`out-t3-42-false.txt:28` = `-9223372036854775808`。
- E6 conv:t3.sql:42 → `out-t3-35-false.txt:42` = `18446744073709551615`、`out-t3-42-false.txt:43` 同;`out-t3-35-true.txt:43`、`out-t3-42-true.txt:43` = `ARITHMETIC_OVERFLOW`。
- E7 日期解析在 ANSI 报错:t3.sql:36-39 → `out-t3-35-false.txt:36-39` 为 NULL;`out-t3-35-true.txt:37-40` 为 `CAST_INVALID_INPUT` / `CANNOT_PARSE_TIMESTAMP`;4.2 同位置。
- E8 0-based 下标与负下标 element_at:当场两版实测(2026-11-13,输入 `/tmp/n8probe/cases.sql`,输出 `/tmp/n8probe/out-n8-oss-3.5.2.txt`、`out-n8-oss-4.2.0.txt`):`OK | select array(1,2)[0], array(1,2)[1] | int,int | [(1, 2)]`;`OK | select element_at(array(1,2), -1), element_at(array(1,2), -2) | int,int | [(2, 1)]`。
- E9 `-date`/`-timestamp`:同一实测:两版均 `ERR ... [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve "(- DATE '2026-01-01')" ... Parameter 1 requires ...`(4.2 为 `The first parameter requires`)。t2/t3 无该探针,故当场实测。
- E10 字符串一元负号:t2.sql:17 → `out-t2-*-false/true*.txt:18`(`-'1'`、`abs('-1')` 均 `double`)。
- E11 `date_add` 字符串参数:t2.sql:13 → `out-t2-*:14`(`date_add('2026-01-01','1')` = date `2026-01-02`)。
- E12 字符串与 BOOLEAN 比较:t2.sql:7 → `out-t2-*:8`(`true = 'true'` 为 true)与 E3(字符串→BOOLEAN)。

| 类名 | 方法 | 旧期望 | 新期望 | 依据 |
|---|---|---|---|---|
| SparkConvRadixTest | testDecimalToBinary / testHexToDecimal / testDecimalToHexOfANegativeNumber / testInvalidNumberKeepsTheStringOverload | `conv`,3 实参 | `spark_conv(v, from, to, eval_mode)`,4 实参(末位 IntLiteral) | E6 |
| SparkDateTimeFormatAlignmentTest | testParsingAlwaysUsesTheSparkBackend、testToTimestampNonStandardYearRunUsesSparkFunction、testToDateTwoArgumentUsesSparkFunction、testToDateParsingLettersThatAcceptDifferentInputGoToTheBackend、testToTimestampTwoArgumentUsesSparkFunction、testUnixTimestampPatternUsesSparkFunction | `spark_to_*/spark_unix_timestamp` 2 实参 | 尾随 `, 0`(eval_mode=ANSI 报错开关) | E7 |
| SparkDecimalFunctionAlignmentTest | testSumIntegerAndDoubleKeepStarRocksName → testSumIntegerUsesSparkSumAndDoubleKeepsStarRocksName | 整数 `sum`、DOUBLE `sum` | 整数 `spark_sum`/BIGINT;DOUBLE 仍 `sum`(无 DOUBLE overload) | E5 |
| SparkVersion42PlanTest | testSingleEmptyGroupingSetPlansAsGlobalAggregate | `output: count(*), sum(` | `output: count(*), spark_sum(` | E5;红报告实际计划 `output: count(*), spark_sum(1: v1, 1)` |
| SparkParserBasicTest | testSelectProjection | `4: expr` | `4: spark_add` | E2 |
| SparkParserBasicTest | testCaseAndCast | `DATETIME` | `spark_string_to_timestamp(1: ta, 0)` | E3(timestamp),E7 |
| SparkParserBasicTest | testAggregation | `having: 4: sum > 10` | `having: 4: spark_sum > 10` | E5 |
| SparkParserBasicTest | testSubscriptIsZeroBased → testSubscriptKeepsTheSparkIndex | `c2[1]`、`c2[2]`、`c2[1] > 10`、`+ 1 AS INT)]`、重分析后 `[1]` | `c2[0]`、`c2[1]`、`c2[0] > 10`、`c2[c0]`、`[0]` | E8;红报告实际计划 `<slot 4> : 3: c2[0]` |
| SparkFunctionTest | testCollectionFunctions | `reverse` | `c2[-1]` | E8;红报告实际计划 `<slot 4> : 3: c2[-1]` |
| SparkFunctionAlignmentTest | testCastOfANonStringColumnKeepsPredicatePushdownAndPruning → ...ButNotPruning | `coalesce`;partitions=1/2、0/2 | `spark_cast_integral`;partitions=2/2 | 函数部分 E4;**裁剪部分无 Spark 依据,见“需要决定”** |
| SparkTypeCoercionLiteralTest | testPartitionPruningAndConstantFolding | 常量折叠后 partitions=1/3 | `PREDICATES: 1: dt = spark_add(20260101, 0, 0)`;partitions=3/3 | `spark_add` 部分 E2;**3/3 无 Spark 依据,见“需要决定”** |
| SparkTypeCoercionTest | testCastToStringToOtherTypes / testCastToPrintsInViewSql / testCastToCarriesTheStatementSnapshot | 显式 `CAST`(DOUBLE/FLOAT/DECIMAL/DATE/DATETIME/BOOLEAN) | `spark_string_to_double/float/decimal/date/timestamp/boolean` + eval_mode(LEGACY 0 / ANSI 1) | E3 |
| SparkTypeCoercionAnalyzerTest | testAnsiCompoundPredicatePromotesAStringToBoolean / testAnsiComparison / testNonAnsiComparison / testNonAnsiStringArithmetic(转换断言) / testNullHandling | 只认非隐式 `CastExpr` | 也认 `spark_string_to_*` | E3 |
| SparkTypeCoercionAnalyzerTest | testAnsiStringArithmetic(类型断言) | ANSI `'5' % 2` = DOUBLE | BIGINT | E1(实现缺陷,已修) |
| SparkTypeCoercionBooleanTest | testBooleanEqualityWithAString | 只认非隐式 `CastExpr` | 也认 `spark_string_to_boolean` | E12、E3 |
| SparkTypeCoercionFunctionTest | testDateAddAndDateSubStringArguments | 只认非隐式 `CastExpr` | 也认 `spark_string_to_date/int` | E11、E3 |
| SparkTypeCoercionResultTypeTest | testUnaryMinusAndAbsOnAStringAreDouble | 只认非隐式 `CastExpr` | 也认 `spark_string_to_double` | E10 |
| SparkTypeCoercionResultTypeTest | testDivIsBigint | 依赖 resolver 的隐式 INT→BIGINT | 显式 `CAST(... AS BIGINT)` | E1(实现修复) |
| SparkTypeCoercionResultTypeTest | testModKeepsThePromotedType | ANSI `'5' % 2` = DOUBLE | BIGINT | E1(实现修复) |
| SparkDateArithmeticTest | testOtherArithmeticIsUntouched → testOtherArithmeticKeepsTheSparkRewrite | 10 条全部 `ArithmeticExpr` | 整数算术 `FunctionCallExpr`;`d * f`、`s + 1`、`'1' + 1` 仍 `ArithmeticExpr` | E2(整数回绕/类型)、E1/E10(字符串算术结果 double) |
| SparkDateArithmeticTest | testMultiplicativeOperatorsOnDatesAreErrors | `-dt`/`-ts` 报任意 `[DATATYPE_MISMATCH.` | `[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]` | E9(实现修复) |
| SparkSemanticsUsageTest | testSnapshotIsComputedOnlyWhereAStatementStarts | `OF_CALLERS` 不含 `SparkRaisingFunctions` | 含 | 无 Spark 测量:这是静态守卫而非语义期望;`skipConditionalReuse` 在优化期跑,没有 call node 可携带快照 |

范围外发现(仅记录,未修):eager 简单 CASE 的第一个 WHEN 是常量列时用 `when_columns[0]->size()`(=1)当行数,正常 SQL 走不到(仅 JIT 路径可绕过),见 15:40 BE 进度;FE 侧未改。

### 需要决定
1. `SparkFunctionAlignmentTest.testCastOfANonStringColumnKeepsPredicatePushdownButNotPruning`:`cast(p as int) = 5` 的 partitions 从 1/2(越界值 0/2)变成 2/2。
2. `SparkTypeCoercionLiteralTest.testPartitionPruningAndConstantFolding`:`dt = 20260101 + 0` 从 1/3 变成 3/3。
两条都是 FE 对 raising Spark 函数(`spark_cast_integral`、`spark_add`)没有 evaluator、不做常量折叠/范围裁剪的优化后果,不是 Spark 语义变化,拿不出 Spark 实测依据(N8 不允许按“预期变化”处理)。选项:(a) 接受为已知优化回退,断言保留新值并注明,登记 `phase2-later` 的性能项(倾向);(b) 要求 FE 为这些函数提供安全的常量折叠/evaluator(会越过本批契约,且要处理 LEGACY 回绕/ANSI 报错)。

- 未验证风险(无 maven):`c2[c0]`、`having: 4: spark_sum > 10`、`spark_string_to_timestamp(1: ta, 0)` 这三处新计划文本没有红报告原文;`c2[c0]` 依赖 `ExprExplainVisitor.visitSlot` 只打印列名(已读实现),`having:` 沿用原渲染格式。绿跑时若文本不符,只按实测计划文本修正断言。
- 下一步:等协调者串行跑 FE 全量绿测(仍不跑 maven);按结果只做断言文本修正;两条裁剪断言待裁决。
- 需要决定:见上(2 条裁剪断言)
- 已读 notes 到:N7(N8 已读)

## 17:46 追加:按协调者 N8 裁决处理两条裁剪断言 + 常量安全折叠已落盘

已读 notes 到:N7(notes-b3.md 的 N1–N8 均已读;本条按 N8 17:16 的裁决和最新指示写)。

### 0. 分类口径复核(N8 要求按原文行号)
- `'5' % 2`:在 **t2.sql:16**(`typeof(1 / 2), 1 / 2, typeof(1 div 2), typeof(5 % 2), typeof('5' % 2), typeof(1.5 / 2)`),t3.sql 无此探针。t2 的四个 out 文件都有 1 行 `SPARK ...` 头,故结果在 **out 行 17**:`out-t2-35-false.txt:17`/`out-t2-42-false.txt:17` 为 `double`(LEGACY),`out-t2-35-true.txt:17`/`out-t2-42-true.txt:17` 为 `bigint`(ANSI)。原分类(E1)不变:ANSI 期望 double 是**实现缺陷**,已修。
- `select -dt`(DATE/TIMESTAMP 一元负号):**t2.sql 与 t3.sql 都没有这个探针**(t2.sql:17 是 `-'1'`,`t3.sql:2` 是 `-2147483648 - 1`;字符串一元负号在 out-t2-*:18)。唯一依据是 2026-11-13 当场两版实测:`/tmp/n8probe/out-n8-oss-3.5.2.txt`、`/tmp/n8probe/out-n8-oss-4.2.0.txt`,两版均 `ERR ... [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve "(- DATE '2026-01-01')" ... Parameter 1 requires ...`(4.2 文案为 `The first parameter requires`)。原分类(E9,实现缺陷已修)不变。

### 1. 两条裁剪断言的根因(先写根因再改,按协调者第 4 点)
- `dt = 20260101 + 0`:根因确实是**未折叠**。修复前 RHS 是 `spark_add(20260101, 0, 0)`,分区裁剪的右值要求 `OperatorType.CONSTANT`,CallOperator 不满足,于是 3/3。→ 用常量折叠修复,**已回到 1/3**。
- `cast(p as int) = 5`:根因**不是**未折叠。列上的谓词左侧是 `spark_cast_integral(CAST(p AS BIGINT), 0)`,`ColumnFilterConverter.checkColumnRefCanPartition`(第 681 行起)只接受 VARIABLE 或 VARIABLE 上的原生 `CastOperator`(定点规则),`CallOperator` 只对表达式分区(date_trunc)放行,所以谓词没有转成范围过滤 → 2/2。**但把该 CallOperator 放行在 LEGACY 下不安全**:Spark 非 ANSI 的整数 cast 是回绕的,当场两版实测 `select cast(4294967301L as int)` 都是 `OK ... int ... [(5,)]`(`/tmp/n9probe/out-n9-35-false.txt`、`out-n9-42-false.txt`;ANSI 同两条为 `CAST_OVERFLOW`,见 `out-n9-35-true.txt`/`out-n9-42-true.txt`)。即 `cast(p as int) = 5` 的匹配集合是 p = 5 + k*2^32,范围分区无法用单个 [5,5] 边界表达;若按 1/2 裁剪,含 p=4294967301 的分区会被错误丢掉。Spark 是按分区值逐值求值(回绕后等于 5 的分区都保留),StarRocks 范围分区没有等价边界。因此**暂不硬改**,保留 2/2 并在测试注释里写明根因与证据;这是本批唯一提请裁决项(见第 4 节)。
- 附带:`cast(p as tinyint) = -5` 同理(回绕 preimage),0/2 那条(=150)在回绕语义下也不能用单边界表达,均为 2/2。

### 2. 实现:常量安全折叠(只给 add/sub/mul 与 spark_cast_integral,不加通用 evaluator)
`fe/.../parser/spark/function/SparkFunctionRewriter.java`:
- `rewriteAddSubtractMultiply`:两个实参都能 `constInt` 且不是 TRY 形态时:
  - LEGACY:按结果宽度用 Java 宽度算出回绕值(INT/BIGINT/TINYINT/SMALLINT 各自的 `(int)/((byte)/(short)`),折叠成 `IntLiteral(value, resultType)`。
  - ANSI:用 `Math.addExact/subtractExact/multiplyExact` 精确计算,只有落在结果类型范围内才折叠;溢出返回 null,保留 `spark_add(..., 1)`,由 BE 报 `ARITHMETIC_OVERFLOW`。
  - TRY(`try_add/subtract/multiply`):不折叠,交给 BE 的 NULL-on-overflow。
- `rewriteSparkCast`(整型 target 分支):child 是 `spark_cast_integral` 且源是整型/浮点常量时:
  - LEGACY 整数源:按目标宽度回绕(`cast(300 as tinyint)`→44);浮点源:Java 窄化(`(int)/(long)` 先饱和,再按宽度回绕;`cast(3e10 as int)`→2147483647;NaN→0),与 BE `spark_math_functions.cpp::cast_integral` 的 `java_to_int32/java_to_int64` + `wrap_integral` 一致。
  - ANSI:只在目标范围内折叠,越界留给 BE 报 `CAST_OVERFLOW`。
  - 字符串常量在 parser 已折叠、DECIMAL 常量仍走 BE 调用(本批未扩展)。
- 折叠结果就是 Spark 自己优化器算出的常量,因此谓词常量化和范围分区裁剪正常生效。

### 3. 测试改动(3 个文件)
| 类名 | 方法 | 旧期望(本轮改前) | 新期望 | 依据 |
|---|---|---|---|---|
| SparkTypeCoercionLiteralTest | testPartitionPruningAndConstantFolding | `PREDICATES: 1: dt = spark_add(20260101, 0, 0)`;`partitions=3/3` | 无 `spark_add`;`partitions=1/3`(与字面量查询一致) | 当场两版实测(`/tmp/n9probe/out-n9-35-false.txt`、`out-n9-42-false.txt`):`OK | select 20260101 + 0 | int | [(20260101,)]`、`OK | select typeof(20260101 + 0) | string | [('int',)]`(LEGACY/ANSI 四份输出一致) |
| SparkDateArithmeticTest | testOtherArithmeticKeepsTheSparkRewrite | `1 + 2` 属于 `FunctionCallExpr` 列表 | 移出该列表,断言折叠为 `IntLiteral` 3、type `int` | 同上次实测:`OK | select 1 + 2 | int | [(3,)]`、`OK | select typeof(1 + 2) | string | [('int',)]` |
| SparkFunctionAlignmentTest | testCastOfANonStringColumnKeepsPredicatePushdownButNotPruning | 注释称“FE 不折叠 raising 函数” | 只改注释:写清根因(`checkColumnRefCanPartition` 不认该 CallOperator)和回绕 preimage 不安全;断言值不变(2/2、2/2、2/2) | 回绕证据:`out-t3-35-false.txt:24`(`cast(300 as tinyint)`=44)与当场 `cast(4294967301L as int)`=5 两版实测 |
| SparkSemanticsUsageTest | testSnapshotIsComputedOnlyWhereAStatementStarts | 白名单无说明 | 只补类注释:白名单中的 `SparkRaisingFunctions` 是纯常量函数名表,只有 `skipConditionalReuse(SessionVariable)` 接收入参 session,不读线程快照(`SparkSemantics.of(Expr)` 之外无隐式读取) | 无 Spark 测量(静态守卫说明,防止误读为“允许读线程变量”) |

未改断言:其余 28 条分类维持上一节;所有实现修复(pivot eval_mode、wildcard decimal、ANSI `'5' % 2`、`div` 显式 BIGINT、`-dt` 拒绝、`spark_sum` eval_mode)保持 17:16–17:25 的落盘状态。

### 4. 需要决定(唯一项)
`SparkFunctionAlignmentTest` 的 `cast(p as int) = 5` / `cast(p as tinyint) = -5` / `cast(p as int) = 150` 三条裁剪断言:按 N8 裁决“按实现缺陷修、回到 1/2、1/2、0/2”与 Spark 回绕语义冲突(见第 1 节证据)。当前保留安全值 2/2、2/2、2/2。可选:(a) 接受 2/2 并登记 phase2-later 的“回绕 cast 的范围裁剪”性能项(当前实现);(b) 若明确要求恢复 1/2,需要先决定是否接受“回绕 cast 等值裁剪可能丢行”的正确性风险,或改为只对值域不越界(源类型范围 ⊆ 目标类型范围)的 Spark cast 放行 `checkColumnRefCanPartition`,该子集不含本测试的 BIGINT→INT。

### 5. 范围外发现(仅记录)
- parser 对**字面量**整型源的 CAST 不建 marker(`SparkExprBuilder.castOf` 的 `markedSource` 排除了 `LiteralExpr`),所以 `cast(300 as tinyint)`、`cast(3e10 as int)` 在 FE 仍是原生 CastExpr,LEGACY 会得 NULL,与 Spark 的 44 / 2147483647(`out-t3-35-false.txt:24,25`)不一致;本轮没有改(会改变既有断言与 BE 结果)。
- eager 简单 CASE 行数 bug 仍按 15:40 BE 进度记录,未修。

### 6. 状态
- 已落盘 `fe/` 生产代码 1 个文件、测试 4 个文件;**未跑 maven、未 commit/push**,等协调者串行编译 + 绿跑。
- 若绿跑出现计划文本差异,只按实测文本修断言;两条裁剪断言与第 4 节裁决分开处理。
- 已读 notes 到:N7(N8 已读)。

## 17:51 进行中(FE 全量回归处置完成;BE 部署制品编译中)
- 进度:83%,当前步骤:绿跑收尾 + 部署制品
- 做了:按 N8 完成 36+2 个失败的处置:
  - 5 处真实缺陷已修实现:PIVOT 重建聚合丢 eval_mode(复制 j>=1 子节点)、`spark_cast_integral` wildcard decimal(`bindPinnedSparkDecimalArgs`)、ANSI 字符串 `%` 提升为 BIGINT、`div` 用显式 castTo 写 INT→BIGINT、`select -dt` 对 DATE/TIMESTAMP 抛 `DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE`。
  - 32 条断言属预期行为变化,已按 N8 表格式补依据(类名/方法/旧新期望/`out-*` 文件行号或当场实测);`dt = 20260101 + 0` 的裁剪经常量安全折叠恢复 `1/3`。
  - `cast(p as int)=5` 的三条保持 `2/2`:非 ANSI cast 回绕(`cast(4294967301L as int)=5`),裁到 1/2 会丢行,属正确行为,不登记 phase2-later。
  - 范围外发现(仅记录,未修):字面量整型源的 cast 在 FE 仍为原生 CastExpr(`cast(300 as tinyint)` LEGACY 得 NULL,Spark 为 44)；eager 简单 CASE 第一 WHEN 常量列时的行数 bug；`SparkAnsiUnaryMinusTest:37` 注释行号偏差(只改注释)。
  - BE 绿测已 85/85;BE 部署制品 `build_Release/starrocks_be` 增量编译 64%。
- 下一步:BE 部署制品编译结束后跑 FE 全量 + 默认方言回归(增量),再做 FE clean 编译 + checkstyle,然后写"待部署确认"。
- 需要决定:无
- 已读 notes 到:N8

## 18:20 N9/N10 收窄后的常量折叠已落盘(FE 侧;未跑 maven)
- 进度:N9(17:36,含其第 3 点裁剪断言以 N10 为准)+ N10(17:56)全部完成;仅动 `fe/`,未 commit/push、未部署。
- 实现(生产代码 3 个文件):
  1. `SparkFunctionRewriter`:
     - `rewriteAddSubtractMultiply`:两个整型常量折叠(`foldIntegralArithmetic`),结果宽度 = 两个 Spark 操作数类型里较宽者。LEGACY 按结果类型宽度回绕(`2147483647 + 1` → INT -2147483648;`9223372036854775807L + 1` → BIGINT MIN;`cast(127 as tinyint) + cast(1 as tinyint)` → TINYINT -128);ANSI 只在精确值落在结果类型内时折叠,越界返回 null → 保留 `spark_add/subtract/multiply` 交 BE 报 `ARITHMETIC_OVERFLOW`,FE 不抛错也不折 NULL;TRY(`try_add/subtract/multiply`,parse 时 `setDialectTryArithmetic`)溢出折成目标类型 NULL,不越界照常折。
     - `rewriteUnaryMinus` + 新增的 `foldConstantUnaryFunction`(`ExpressionAnalyzer.rewriteAfterAnalyze` 钩子,FI 后调用):`-x`/`abs(x)` 的整型常量操作数折叠;类型最小值是唯一溢出点,ANSI 保留 `spark_negate`/`spark_abs`(BE 报错),LEGACY 回绕到同值;TRY 不折。
     - `foldConstantIntegralCast`(`rewriteSparkCast` 内):`spark_cast_integral` 的整型/浮点常量源折叠。LEGACY 整数源按目标宽度回绕(`cast(300 as tinyint)`=44),浮点源先 Java 窄化饱和再按宽度回绕(`cast(3e10 as int)`=2147483647,NaN/Inf→0);ANSI 只折目标范围内的值,越界保留调用交 BE 报 `CAST_OVERFLOW`。
     - DECIMAL、字符串转换、除法类不折叠(N9 第 2 点);`try_to_number`/`try_make_timestamp`/`make_timestamp` 拒绝文本未动;fn_id 400150 未动。
  2. `SparkExprBuilder.castOf`(N10):`markedSource` 增加 `IntLiteral`、`FloatLiteral`,字面量 CAST 也走 `spark_cast_integral` 标记路径;`cast(300 as tinyint)`/`cast(3e10 as int)` 在 ansi=false 由上面的折叠给出 44 / 2147483647,ansi=true 保留调用由 BE 抛 CAST_OVERFLOW。
  3. 新发现并修复的类型来源问题(不修会让绿跑里既有断言变红):折叠把表达式变成 `IntLiteral` 后,Spark 的"字面量节点按值的位数定型(literalPickMinimumPrecision)、表达式按分析后的类型定型"两条规则会混淆。例:`pmod(tj, cast(2 as tinyint))` 的结果精度会从 decimal(6,3) 掉到 (4,3);`pmod(cast(5 as tinyint), cast(3 as tinyint))` 会从 TINYINT 变成 INT;`cast(5 as bigint) + 1` 会从 BIGINT 掉成 INT;`-cast(5 as bigint)` 会从 BIGINT 掉成 INT。
     - `IntLiteral` 新增 analysis-time 标记 `foldedConstant`(`asFoldedConstant()`/`isFoldedConstant()`,复制构造传播,不参与 equals/hashCode,不进持久化),所有折叠点都打标。
     - 消费点 5 处:`sparkIntegralType`(折叠常量保留自己类型;裸整型 token 仍按 INT/BIGINT;窄类型后缀与 TINYINT/SMALLINT 列仍保留)、`negateType`(折叠常量不做 token 的 INT 收窄)、`decimalOperandType`、`sparkDecimalOperand`、`sparkPmodArgType`。
     - 依据:既有断言 `SparkFunctionAlignmentTest.testPmodResultTypesMatchSpark`(`pmod(cast(5 as tinyint), cast(3 as tinyint))` 是 tinyint;`pmod(5, tb)` 是 int;`pmod(cast(5 as int), v1)` 是 bigint)与 batch2 已定的 pmod decimal 精度规则(N9 未改);`1 + 2` 仍按裸 token 为 INT。若不区分来源,这几条在绿跑会红,且与 Spark 实测类型不符。
  4. N10 的 2/2:`SparkFunctionAlignmentTest` 三条裁剪断言保持 2/2、2/2、2/2,不登记 phase2-later;注释写清根因(`ColumnFilterConverter.checkColumnRefCanPartition` 只认列引用或原生 CastOperator;LEGACY cast 回绕使匹配集是 `p = 5 + k*2^32`,单边界裁剪会丢行)与当场证据。试验性的 `ColumnFilterConverter` 改动已 revert(该文件不在 `git status`)。
- 测试改动表(绑定值都来自实测,不是推断):
  | 类名 | 方法 | 旧期望 | 新期望 | 依据 |
  |---|---|---|---|---|
  | SparkAnsiArithmeticRewriteTest | testIntegralConstantFoldingMatchesTheSparkBoundaryValues(新增,方法头注释即核对表) | 无 | LEGACY 行 1–6 值为 INT/BIGINT 回绕(-2147483648 / 2147483647 / -2 / Long.MIN / -2147483648 / -2147483648);ANSI 行 2–7 保留 spark_add/spark_subtract/spark_multiply/spark_add/spark_negate/spark_abs 且 eval_mode=ANSI;`1 + 2` ANSI 折成 INT 3;TRY 三条溢出为带类型 NULL、`try_add(1,2)`=3;行 7 TINYINT -128(LEGACY)与 ANSI 保留 spark_add;行 24/25 = 44 / 2147483647(LEGACY)且 ANSI 保留 spark_cast_integral;`cast(1 as tinyint)` 两种模式都折 | `research/evidence-p2/out-t3-35-false.txt` 第 1–7、24、25 行(该文件无 header,1:1);`out-t3-35-true.txt` 第 2–8、25、26 行(该文件首行是 `SPARK 3.5.2 ansi true`,行号已加 1);TRY 行 `/tmp/n9probe/out-n9b-35-*-ansi-*.txt`、`out-n9b-42-*-ansi-*.txt` 第 2–5 行 |
  | SparkTypeCoercionLiteralTest | testPartitionPruningAndConstantFolding | `dt = 20260101` 1/3;`dt = 20260101 + 0` 1/3 | 前一条不变;后一条改为断言无 `spark_add` 且 `partitions=1/3`;新增 ANSI 反例 `dt = 2147483647 + 1` 保留 `spark_add` 且不裁剪(执行期 BE 报 ARITHMETIC_OVERFLOW),`try/finally` 复位 ANSI | 当场两版实测 `/tmp/n9probe/out-n9-35-false.txt`、`out-n9-42-false.txt`(`select 20260101 + 0` = INT 20260101,四份输出一致);ANSI 溢出 `out-t3-35-true.txt` 第 2 行 |
  | SparkFunctionAlignmentTest | testCastOfANonStringColumnKeepsPredicatePushdownButNotPruning(原 …AndPruning) | `cast(td as int)` 子节点是 `coalesce`;`cast(p as int) = 5` 1/2、`cast(p as tinyint) = -5` 1/2、`cast(p as int) = 150` 0/2 | 子节点是 `spark_cast_integral`;三条均为 2/2(谓词仍下推到 scan);注释写根因与 2/2 的依据,不登记 phase2-later | 回绕:`/tmp/n9probe/out-n9-35-false.txt`、`out-n9-42-false.txt` 第 10 行 `OK \| select cast(4294967301L as int) \| int \| [(5,)]`(两文件首行是 header) |
  | SparkAnsiUnaryMinusTest | 类注释行号 | `out-t3-35-true.txt` 行号少算 header | 改为 `out-t3-42-true.txt` 第 6–7 行并注明首行 header | 只改注释(协调者 17:40 裁决) |
- 受 N10 影响但**不需要改断言**的既有覆盖(已核对):`SparkFunctionAlignmentTest.testPmodResultTypesMatchSpark` 的 TINYINT/INT/BIGINT 断言由 `foldedConstant` 来源信息保住;`testNarrowingCastUsesSparkCastIntegral` 的 `cast(tc as tinyint)` 仍是带 pin 类型的 `spark_cast_integral` 且类型 TINYINT;`SparkTypeCoercionResultTypeTest`/`SparkTypeCoercionTest` 的整型算术结果类型仍按操作数类型,不按折叠值。
- 范围外/已知限制(只记录,未改):
  - parser 的字符串→整型常量 CAST(`foldStringCast`)不设 `foldedConstant`;本批没有测量到受影响的断言,不动。
  - 视图文本里折叠后的字面量按 StarRocks 字面量规则重新解析(如 `cast(300 as bigint)` 在视图定义里就是 `300`);与既有的"文本里的裸整型字面量没有 marker"限制同源。
- 需要决定:无。
- 未跑 maven(等协调者串行绿跑)、未 commit/push、未部署。
- 已读 notes 到:N10(N9、N10 均已读)。

## 18:23 进行中(N9/N10 已落实;BE 部署制品 93%)
- 进度:85%,当前步骤:绿跑收尾
- 做了:
  - notes N9(17:36)、N10(17:56)已读。N9:常量折叠扩展到 `spark_add/subtract/multiply/negate/abs` 与 `spark_cast_integral`(整数实参),LEGACY 补码回绕、TRY 溢出折 NULL、ANSI 仅不溢出时折叠;`dt = 20260101 + 0` 恢复 `1/3`。N10:推翻 N9 第 3 点,`cast(p as int)=5` 等三条保持 `2/2`(LEGACY CAST 回绕,`cast(4294967301L as int)=5`,单边界会丢行),注释写根因与证据;字面量 CAST(`cast(300 as tinyint)`/`cast(3e10 as int)`)属于本批门禁,必须走 `spark_cast_integral` 标记路径并由常量折叠算出 LEGACY 44 / `2147483647`、ANSI 保留调用报 `CAST_OVERFLOW`。
  - FE 已实现上述内容:`SparkFunctionRewriter` 的整数常量折叠;`SparkExprBuilder` 让 `IntLiteral`/`FloatLiteral` 源也走 cast 标记;`IntLiteral.foldedConstant` 来源标记用于保持 Spark 的"字面量按位数/表达式按分析宽度"类型区分;补边界表测试与 ANSI 溢出反例。
  - BE 部署制品 `starrocks_be` 增量编译 93%,接近完成。
- 下一步:BE 构建结束后跑 FE 全量 + 默认方言回归(增量),再做 FE clean 编译 + checkstyle,然后写"待部署确认"。
- 需要决定:无
- 已读 notes 到:N10

## 18:45 FE 全量剩余 5 Failures + 1 Error 处置(未跑 maven)
- 进度:按协调者 18:35 的清单处理剩余 6 条,1 条实现缺陷 + 5 条断言(其中 2 条是实现正确、机械批量改测试时写错的期望)。
- 1) `SparkAnsiArithmeticRewriteTest.testDecimalPlusIntegralPromotesTheIntegralSide`(ERROR):**实现缺陷**。
  - 栈:`ImplicitCastRule.visitCall:129` 抛 `IllegalArgumentException: Resolved function spark_decimal_check has wildcard decimal as argument type`。只在该测试第一次要**计划文本**(`assertPlanShowsEvalMode`)时触发:`ImplicitCastRule` 在 plan 阶段校验 `fn.getArgs()` 没有 wildcard decimal,而 `DecimalV3FunctionAnalyzer` 的 `spark_decimal_check`/`spark_decimal_div_check` 分支只设了 `setRetType`,没把 rewriter 已经准备好的具体 DECIMAL128(p,s) 实参写进签名;同类分支(pmod、remainder、cast_integral、ceil/floor、to_char)都调了 `setArgsType`。
  - 修复:`DecimalV3FunctionAnalyzer` 该分支增加 `newFn.setArgsType(argumentTypes)`(三个 DECIMAL 参数已是 rewriter 无损扩宽后的 DECIMAL128(p,s),第 4 个是 TINYINT eval_mode),并在注释里写明根因。
  - 既有的 `output(...)`/`assertCall(...)` 断言只做分析,所以之前没暴露;不是测试建表/EXPLAIN 设施问题。
- 2) `SparkDateArithmeticTest.testOtherArithmeticKeepsTheSparkRewrite`:`expected <int> but was <int(11)>` 是**渲染差异,不是语义**。StarRocks `Type.toSql()` 把 INT 渲染成 `int(11)`,Spark 打印 `int`。断言从 `folded.getType().toSql()` 改为 `IntegerType.INT` 的类型相等(并补 import),注释写明渲染别名;折叠值仍是 INT 3。
- 3) `SparkDateTimeFormatAlignmentTest` 两条 `..., 0)` 期望:`try_to_timestamp` 的 eval_mode **应为 2(TRY),实现正确**。
  - 失败的是**try 形式**的两条断言(`try_to_timestamp(ta, 'yyyy-MM-dd')`、`try_to_timestamp(ta, ta)`);同文件非 try 的 `to_timestamp` 两参数断言都是 0 且通过,所以不存在"两参数路径误用 try 模式"。
  - 依据:ANSI 打开时 `try_to_timestamp('x')` 在 3.5.2 与 4.2.0 都返回 NULL(`research/evidence-p2/out-t3b-35-true.txt`、`out-t3b-42-true.txt` 第 9 行,两文件均有 1 行 header),而非 try 形式报 CANNOT_PARSE_TIMESTAMP;BE 的 `spark_to_timestamp` 只在 `mode==ANSI` 报错,TRY/LEGACY 都返回 NULL,所以 try 形式必须固定写 TRY。`SparkTryFunctionVersionTest.assertTryRewrite` 本来就断言 `try_to_timestamp` 是 TRY(2),与之自洽。
  - 这两条是上一轮把旧期望机械补 `, 0)` 时漏改的 try 形式;改为 `, 2)` 并写明证据。
- 4) `SparkParserBasicTest.testSubscriptKeepsTheSparkIndex`:`expected c2[c0] but plan ... 3: c2[1: c0]`。实际计划是 `c2[1: c0]`——plan 打印**列引用下标**时带 slot id 前缀(`1: c0`),这是 plan 文本渲染,不是 0-based 语义回退,和 `foldedConstant` 无关(下标是列引用,不是常量);计划里也没有旧的 `CAST(... + 1 AS INT)` 包装,测试目的仍成立。断言改为实际文本 `c2[1: c0]`,注释说明是 slot id 前缀。
- 5) `SparkTypeCoercionAnalyzerTest.testNonStringArithmeticKeepsTheStarRocksDecimalResult`:**ANSI 侧与 Spark 一致,改断言**。
  - 失败值 `1 + 1.5` ANSI = `DECIMAL32(3,1)`,与 Spark 的 `typeof(1 + 1.5)` = `decimal(3,1)` 一致(`out-t2-35-false.txt`、`out-t2-35-true.txt`、`out-t2-42-false.txt`、`out-t2-42-true.txt` 第 15 行,即第 14 条 SQL,每文件首行 header);LEGACY 仍是原生 StarRocks 结果 `DECIMAL64(11,1)`(与 `out-t2-sr42-false.txt` 第 42 行一致),按 N8 归入 `phase2-later: decimal precision`(仅 LEGACY 路径)。
  - 断言:ANSI `1 + 1.5` → `DECIMAL32(3,1)`;新增 ANSI `1.5 + 2.25` → `DECIMAL32(4,2)`(两引擎一致)与 ANSI `1.5 * 2.25` → `DECIMAL32(6,3)`(Spark 值);LEGACY 的 (11,1)/(5,3) 保持不变。
- 断言变更表:
  | 类名 | 方法 | 旧期望 | 新期望 | 依据 |
  |---|---|---|---|---|
  | SparkDateArithmeticTest | testOtherArithmeticKeepsTheSparkRewrite | `folded.getType().toSql()` == `"int"` | `IntegerType.INT` 类型相等 | 渲染差异:StarRocks 渲染 INT 为 `int(11)`;折叠的是 Spark 的 int 类型(当场 Spark 实测 typeof int,值 3) |
  | SparkDateTimeFormatAlignmentTest | testParsingAlwaysUsesTheSparkBackend | `spark_to_timestamp(ta, 'yyyy-MM-dd', 0)`(try 形式) | `spark_to_timestamp(ta, 'yyyy-MM-dd', 2)` | `out-t3b-35-true.txt`、`out-t3b-42-true.txt` 第 9 行:ANSI 下 `try_to_timestamp('x')` 返回 NULL |
  | SparkDateTimeFormatAlignmentTest | testToTimestampTwoArgumentUsesSparkFunction | `spark_to_timestamp(ta, ta, 0)`(try 形式) | `spark_to_timestamp(ta, ta, 2)` | 同上 |
  | SparkParserBasicTest | testSubscriptKeepsTheSparkIndex | 计划含 `c2[c0]` | 计划含 `c2[1: c0]` | 绿跑实际计划文本:`<slot 4> : 3: c2[1: c0]`,列引用下标带 slot id 前缀 |
  | SparkTypeCoercionAnalyzerTest | testNonStringArithmeticKeepsTheStarRocksDecimalResult | ANSI `1 + 1.5` = `DECIMAL64(11,1)` | ANSI `1 + 1.5` = `DECIMAL32(3,1)`;新增 ANSI `1.5 + 2.25` = `DECIMAL32(4,2)`、`1.5 * 2.25` = `DECIMAL32(6,3)` | `out-t2-{35,42}-{false,true}.txt` 第 15 行(第 14 条):`decimal(3,1)`、`decimal(6,3)`;LEGACY 值取 `out-t2-sr42-false.txt` 第 42 行 `decimal(11,1)`/`decimal(5,3)` |
- 实现改动 1 个文件:`fe/fe-core/src/main/java/com/starrocks/sql/analyzer/DecimalV3FunctionAnalyzer.java`(spark_decimal_check/div_check 分支 `setArgsType`)。
- 需要决定:无。
- 未跑 maven、未 commit/push、未部署;等协调者绿跑 + clean 编译 + checkstyle。
- 已读 notes 到:N10(N9、N10 均已读,本轮没有新的 notes)。

## 19:05 待部署确认
- 进度:90%,当前步骤:部署前确认
- 做了:绿侧全部完成:
  - FE 全量 `com.starrocks.connector.parser.spark.*Test` + `ExpressionAnalyzerTest` + `TypeTest`:`/tmp/b3-fe-full3.log` **553 tests,0 Failures,0 Errors,BUILD SUCCESS**。
  - BE `SparkAnsi*:SparkSelectiveEval*`:`/tmp/b3-be-green2.log` **85/85**。
  - BE 部署制品已编译:`be/output/lib/starrocks_be`(2.89GB 未 strip;线上是 400MB strip 版本,部署时先 `strip --strip-debug`);
  - FE 部署制品正在 clean 编译(`mvn -o -pl fe-parser,fe-core clean package -DskipTests`,含 checkstyle),日志 `/tmp/b3-fe-clean-package.log`。
- 部署计划(按第 2 批事故后的步骤,线上文件不先删):
  - FE:把新 `fe-core-4.1.jar`、`fe-parser-4.1.jar` 复制到 `output/fe/lib/*.new` 并校验 sha256 → `sudo` 停 FE → `mv` 覆盖 → `sudo -E JAVA_HOME=/usr/java/jdk-17.0.17 start_fe.sh --daemon` → 核对 sha256 与进程启动时间。
  - BE:strip 新 `starrocks_be` → 复制为 `output/be/lib/starrocks_be.new` 校验 → 停 BE(`output/be/bin/stop_be.sh`,必要时 `sudo`)→ `mv` 覆盖 → 启动 → 核对 sha256 与启动时间。BE 重启期间查询会短暂失败。
- 需要决定:是否同意把本批 FE + BE 制品部署到本机自建集群 `127.0.0.1:9030`(FE 与 BE 都重启;BE 重启约 10–30 秒不可用)。同意请回复"同意部署"。
- 下一步:收到回复后部署并跑 harness 四组 + 性能 + 故障注入。
- 已读 notes 到:N10

## 19:05 checkstyle 2 处修复(只动 import 顺序与注释位置)
- `FunctionAnalyzer.java`:把 `import com.starrocks.server.GlobalStateMgr;` 从 `com.starrocks.sql.parser.SqlParser` 之后移到 `com.starrocks.qe.SessionVariableConstants` 之后(字典序正确,且只保留一条)。
- `FunctionAnalyzer.java`:上一段插入 `getPinnedSparkFunction` 时留下的悬挂 Javadoc("Get builtin function ... without normalization.")移回原位,放在 `getAnalyzedBuiltInFunction` 之前,消除 `InvalidJavadocPosition`;两个 Javadoc 不再相邻。
- 逻辑零改动:diff 现在只剩 `GlobalStateMgr` 这一条 import(该 import 为 `getPinnedSparkFunction` 所需)。
- 未跑 maven、未 commit/push。
- 已读 notes 到:N10。

## 19:19 进行中(N11 同意部署;部署前性能基线)
- 进度:92%,当前步骤:部署前基线
- 做了:
  - notes N11(19:16)同意部署 FE+BE,前提是**先用旧制品测性能基线**(旧版被覆盖后无法再测)。已按 N2/§4 方法在旧 FE/BE 上开始测:1e8 行 `spark_t3_perf.big`,5 组查询各预热 3 次 + 11 次取中位数:`sum(a+b)`、`sum(a)`(对照)、`case when a>0 then a+1 else a-1 end`、`a>0 and b<5`、含报错函数的 CASE(只记录);脚本 `/tmp/b3-perf-all.sh`,结果 `/tmp/b3p-*.txt`。
  - FE clean package 成功:`fe-parser-4.1.jar` sha256 `e7600e64…`、`fe-core-4.1.jar` `6e5ff8c9…`,checkstyle 0 violations,BUILD SUCCESS;日志 `/tmp/b3-fe-clean-package2.log`。
  - BE 部署制品在 `be/output/lib/starrocks_be`(2.89GB 未 strip),部署时 strip。
- 下一步:基线测完 → strip BE → FE/BE 部署(复制 `.new` 校验 → 停 → `mv` → 启动 → 核对 sha256/启动时间)→ 写"已部署"→ harness 四组 + 性能复测 + 故障注入。
- 需要决定:无
- 已读 notes 到:N11

## 19:21 已部署(FE+BE)
- 进度:93%,当前步骤:部署完成,harness 进行中
- 部署前性能基线(旧制品,`/tmp/b3p-*.txt`):`sum(a+b)` 141ms、`sum(a)` 96ms、CASE 表达式 121ms、`a>0 and b<5` 70ms、含报错函数 CASE 132ms(均 1e8 行、预热 3 次、11 次中位数)。
- 部署(按 N11/新步骤,线上文件不先删):
  - 暂存并校验:`fe-core-4.1.jar` `6e5ff8c9…`、`fe-parser-4.1.jar` `e7600e64…`、strip 后 `starrocks_be` `b31262a9…`(535MB,`strip --strip-debug`)。
  - 19:20:29 开始;FE 停 2s、BE 停 9s;`mv` 覆盖后启动;FE READY 7 次探测、BE 端口立即就绪。
  - 核对:线上三个制品 sha256 与暂存一致;FE PID 1703029、BE PID 1703567 均启动于 2026-11-13 19:20:54;`show backends` Alive=true、LastStartTime 19:21:04。
  - 实机冒烟:`select 1/0`(ANSI)→ `[DIVIDE_BY_ZERO] Division by zero: BE:10128`;LEGACY `cast(300 as tinyint)`=44、`cast(3e10 as int)`=2147483647、`2147483647+1`=-2147483648、`typeof(1)`=int;ANSI `2147483647+1` → `[ARITHMETIC_OVERFLOW] overflow: BE:10128`。
- 现在:harness `ansi=false` 3.5/4.2 全量重跑(`/tmp/b3-h-35f.log`、`/tmp/b3-h-42f.log`),随后 `ansi=true` 四组。
- 下一步:按 harness 结果删/改 allowlist 并汇报;再做性能复测与故障注入。
- 需要决定:无
- 已读 notes 到:N11

## 19:26 红(部署后 harness ansi=false 发现真实差异)
- 进度:93%,当前步骤:harness 首轮
- 做了:两个版本 `ansi=false` 都是 FAIL,30 条需要人工判断(不允许 `--update-allowlist`):
  - **真实差异(已派修复)**:
    - `ansi_an_62` conv LEGACY 返回 NULL(应 `'0'`),batch 2 的修复在换成 `spark_conv` 后丢了 LEGACY 语义;
    - `ansi_err_15` `decimal(38,0)+1` LEGACY 应 NULL、SR 返回超范围值;
    - `ansi_err_16`/`cast_s2_decimal` LEGACY 浮点/字符串→DECIMAL 超精度应 NULL、SR 饱和;
    - `ansi_err_44/45` (`in ()`) SR 解析错误缺 `[PARSE_SYNTAX_ERROR]` 类;
    - `ansi_err_47/50/51` (3.5 拒绝的 try_*) SR 缺 `[UNRESOLVED_ROUTINE]` 类。
  - **allowlist 过期(部署后应删除)**:`ansi_an_39/40/42/44/45/53/64/66/67`、`cast_f_to_int`、`cast_s_double_special`、`doc_abs_int_min`、`doc_abs_bigint_min`、`err_distinct_unrewritten` 等 `side=stale` 条目。
- 现在:BE/FE 两个代理按上述真实差异修实现;修完协调者增量重编 FE/BE、按安全步骤重新部署,再跑 harness 四组,最后统一更新 allowlist。
- 需要决定:无
- 已读 notes 到:N11

## 19:42 红(部署后 harness 的 BE 侧缺陷已修,未编译)
- 进度:95%,当前步骤:修复完成,等协调者增量重编/重部署/重跑
- 状态:红。红证据是上一条提到的全量 harness `/tmp/b3-h-35f.log`(ansi=false,3.5)。本轮按协调者要求**不编译、不跑用例**;改动后的定向验证由协调者重编后跑 `SparkAnsi*:SparkSelectiveEval*`(原 85 条 + 本轮新增用例)。全量/定向:本轮无新跑。
- 已读 notes 到:N11(N1–N11 全部已读)。
- Spark 实测依据(本轮新跑,3.5.2,pyspark):
  - `/tmp/b3conv/out-false.txt`(ansi=false,17 条):`conv('zz',10,2)='0'`、`conv('12z',10,10)='12'`、`conv('+12',10,10)='0'`、`conv('-',10,10)='0'`、`conv('-',10,-10)='-0'`、`conv('12.5',10,10)='12'`、`conv('0x12',10,10)='0'`、`conv('',10,10)=NULL`、`conv('   ',10,10)=NULL`、`conv(' 12 ',10,10)='12'`、`conv('-ffffffffffffffffffff',16,-10)='-1'`、`conv('-10',10,-10)='-10'`、`conv('10',10,-10)='10'`、`conv('-10',10,16)='FFFFFFFFFFFFFFF6'`、`conv('-ff',16,10)='18446744073709551361'`、`conv('ff',16,10)='255'`、`conv('ffffffffffffffffffff',16,10)='18446744073709551615'`。
  - `/tmp/b3conv/out-true.txt`(ansi=true,6 条):`zz`/`12z`/`-`→`-10` 均不报错;两个溢出输入报 `[ARITHMETIC_OVERFLOW] Overflow in function conv()`。
  - 依据 Spark 3.5.2 源码 `NumberConverter.scala`(`git show v3.5.2:sql/catalyst/.../util/NumberConverter.scala`):只有 `n(0)=='-'` 是符号;`char2byte` 遇到非法字符置 -1,`encode` 在第一个 -1 处停止(保留已解析前缀);`fromBase` 2..36、`abs(toBase)` 2..36 否则 NULL;无符号 64 位累加,溢出返回 -1;后处理 `negative && toBase>0` 时取无符号补码,`toBase<0 && v<0` 时取反并置符号。`Conv.nullSafeEval` 先做 `UTF8String.trim()`。
- 改了什么(只动 BE 允许范围):
  1. `be/src/exprs/spark_math_functions.cpp` `conv`:按上面源码重写解析——去掉 `'+'` 符号处理;非法数字不再整行 NULL 而是停止解析保留前缀;去掉符号后无数字时的 NULL 分支(`'-'`→`0`);后处理与 Spark 完全一致(含 `toBase<0` 且补码为负的取反、`-ffffffffffffffffffff,16,-10`→`-1`);空串/纯空白仍 NULL;ANSI 只在真溢出时报 `ARITHMETIC_OVERFLOW`,TRY 置 NULL,LEGACY 饱和为 `18446744073709551615`。`conv('ffffffffffffffffffff',16,10)` 的 LEGACY 期望 `18446744073709551615` 已按实测固定。
  2. 同文件 `decimal_check`/`decimal_div_check`:不再在非 ANSI 直接透传,也不再只用"结果为 NULL 且两侧非 NULL"判断溢出。新增 `decimal_out_of_range(value, precision)`(`|value| >= 10^precision`),同时覆盖**精度溢出**(int128 装得下但超出 `DECIMAL(p,s)`);ANSI 报 `[NUMERIC_VALUE_OUT_OF_RANGE] <完整 int128 值> cannot be represented as Decimal(p, s)`(用 `LargeIntValue::to_string`,修掉原来 `static_cast<long long>` 截断);TRY/LEGACY 把溢出**行**置 NULL(其余行原样保留,用 `ColumnBuilder<TYPE_DECIMAL128>(n, p, s)` 重建,无溢出时仍返回原列)。`decimal_div_check` 另外修正:除数为 NULL 时不再误报溢出;除零优先于精度检查。
  3. `gensrc/script/functions.py`:只改 `spark_decimal_check` 上方注释(原文写"原生 DECIMAL 算术已返回 NULL",与实测不符:原生只报 int128 溢出,不报精度溢出)。
  4. `be/test/exprs/spark_ansi_functions_test.cpp`:conv 用例扩到 12 行 + 负进制 5 行 + ANSI 前缀 2 行(全部用上面实测值,原 `"z"→NULL` 改为 `"0"`);`decimalCheck`/`decimalDivideCheck` 各补 `Decimal(38,0)` 精度溢出用例(ANSI 报错并断言完整 10^38 文本、LEGACY/TRY 该行 NULL 且另一行保留)、除法补 NULL 除数不报错。
- **BE 单侧修不了、需要决定的部分**(均为 FE 侧,按硬约束我没有改 FE):
  - `ansi_err_15` 的 **LEGACY** 半边:`spark_decimal_check` 在 LEGACY 下根本没有被插入。`SparkFunctionRewriter.rewriteDecimalArithmetic` 里是 `boolean raises = ctx.semantics().ansi() || node.isDialectTryArithmetic(); if (!raises) return null;`。BE 的 LEGACY 置 NULL 分支要生效,FE 必须把 LEGACY 也包装(改一行)。ANSI 半边已由本轮 BE 修复(int128 未溢出但超出 decimal(38,0) 现在会报错)。
  - `cast(123.45 as decimal(4,2))`(`ansi_err_16`)/浮点→DECIMAL:`SparkTypeCoercion.castTo` 对非字符串源直接走原生 `explicitCast`;原生 DECIMAL cast(`DecimalDecimalCast`/`DecimalNonDecimalCast`)只检查 int32/int64/int128 **存储范围**,从不检查目标 `DECIMAL(p,s)` 精度,所以 `cast(123.45 AS DECIMAL(4,2))` 在**所有方言**(包括默认方言,实机确认)都返回 123.45。BE 侧不改原生 cast 的全局语义就没法只对 Spark 方言生效,需要 FE 为 Spark 的 decimal→decimal、float/double→decimal cast 选一个带 eval_mode 的 BE 函数(可参照 `spark_string_to_decimal`,本轮未新增函数;若需要我加 `spark_cast_decimal` 请明确)。
  - `spark_string_to_decimal` 已正确,无需改:LEGACY/TRY 遇 `PARSE_OVERFLOW` 已置 NULL(实机 `cast('123.45' as decimal(4,2))` 返回 NULL),ANSI 报 `[NUMERIC_VALUE_OUT_OF_RANGE]`。
  - `cast_s2_decimal` 的漂移是 **allowlist 过期**:当前 SR 输出已与 Spark 一致(12/13 行 NULL),请协调者删除该条;若重跑后仍出现 123.45,说明该 cast 在 FE 侧被常量折叠绕过了 `spark_string_to_decimal`,那是 FE 路径的问题。
- 错误类审计(协调者第 4 点,BE 侧结论):Spark 路径的错误构造点已逐文件核对——`spark_math_functions.cpp` 全部经 `raise()`/`spark_error()`;`spark_string_functions.cpp` 的 `ansi_cast_error`/`malformed_error`/`NUMERIC_VALUE_OUT_OF_RANGE` 均带类;`spark_date_functions.cpp` 的 `CAST_INVALID_INPUT`/`CANNOT_PARSE_TIMESTAMP`/`DATETIME_FIELD_OUT_OF_BOUNDS` 均带类。**没有发现 BE 返回无类错误**。两处例外都不是缺陷:(a) 日期 pattern 解析错误(`Unterminated quote`、`Illegal pattern character 'x'`)Spark 自身也抛无类的 `IllegalArgumentException`,SR 与之文本一致;(b) `spark_errors.h`/各函数的参数个数、非常量 eval_mode 等 `Status::InternalError/InvalidArgument` 是 FE 契约违规,不会出现在正常执行路径。`ansi_err_47/50/51`(UNRESOLVED_ROUTINE)与 `ansi_err_44/45`(PARSE_SYNTAX_ERROR)在 FE,由 FE 代理处理。
- 范围外发现(记录,未修):原生 DECIMAL cast 忽略目标精度 `DECIMAL(p,s)`(所有方言,`cast(123.45 as decimal(4,2))`→123.45),非本批引入;`gensrc` 注释已更正但未改任何函数签名/fn_id。另:`spark_conv` 的进制参数签名是 TINYINT,FE `convRadix` 用 `SparkTypeCoercion.castTo(..., TINYINT)` 转换,FE 注释认为"超出 TINYINT 即 NULL,等价 Spark 的 2..36 检查";但 LEGACY 的窄类型 cast 是回绕(258→2,SR 会按 2 进制算而 Spark 返回 NULL),ANSI 会先报 `CAST_OVERFLOW`(Spark 返回 NULL)。属 FE 侧签名/转换选择,不在本轮范围,记录待定。
- 需要决定:1) FE 是否把 LEGACY 也纳入 `rewriteDecimalArithmetic` 的包装;2) Spark 的 decimal/浮点→DECIMAL cast 是否由 FE 接一个带 mode 的新 BE 函数(需要则我加,不在本轮擅自扩范围);3) `cast_s2_decimal` allowlist 条目请协调者删除。
- 未编译、未跑 gtest、未 commit/push、未部署。等协调者增量重编 FE/BE(本轮只改 BE,FE 若有第 1/2 项还需要 FE 代理的改动)后重跑。
- 已读 notes 到:N11
- **补充(写完上面后读到 FE 代理 19:40 的进度)**:FE 已把 LEGACY 纳入 check 包装(其第 3 条),并把 LEGACY 的**常量**超精度 DECIMAL CAST 折成 NULL(第 4 条)。所以:1) 本轮 BE 的 LEGACY/TRY `decimal_check`/`div_check` 置 NULL 分支重编后会真正生效,`ansi_err_15` 的 LEGACY 两侧齐了;2) `ansi_err_16` 的常量形式由 FE 折叠解决;3) 剩余开口——**ANSI** 常量超精度 CAST(FE 记为需要决定)与**非常量** decimal/浮点→DECIMAL cast(FE 明确"能放下或非常量保持原生 CAST",而原生 cast 不查目标精度,Spark LEGACY 应置 NULL);若要补后者,建议 FE 选一个带 eval_mode 的新 BE 函数(如 `spark_cast_decimal`),我可以加,但本轮不擅自扩范围。`cast_s2_decimal` allowlist 仍建议删除。

## 19:40 红修完(FE 四条:错误类 + LEGACY DECIMAL + conv eval_mode)
- 进度:95%,当前步骤:红修完,等协调者重编/重部署
- 做了(只改 FE;未跑 maven、未 commit/push、未部署):
  1. **解析错误类**:`SparkParser.ThrowingErrorListener` 在 detail 前加 `[PARSE_SYNTAX_ERROR] `,`Unclosed bracketed comment` 同样加;detail 原文保留。依据:`tools/spark-compat/diff/results/spark_LEGACY.jsonl` 行 175-176(`select 1 in ()`/`select null in ()` 都是 `[PARSE_SYNTAX_ERROR] Syntax error at or near '('`),`ansi_err_44/45`。`SparkExprBuilder` 原有的 3.5 运算符 `[PARSE_SYNTAX_ERROR]`(行 452)不动,两条路径不重叠。
  2. **UNRESOLVED_ROUTINE**:`SparkFunctionRewriter.unsupported` 的兜底文案加 `[UNRESOLVED_ROUTINE] ` 前缀;`ExpressionAnalyzer` 的 `No matching function with signature` 抛错对 Spark 方言加同前缀。依据:spark_LEGACY.jsonl 行 178/181/182(`try_mod`/`try_parse_url`/`try_to_date`),`ansi_err_47/50/51`;4.2 构造的空函数分支文案不动。harness 的 `_ERROR_CLASS` 正则在第一个可匹配的 `[大写标识符]` 上命中,`[com.starrocks...]` 不匹配,因此前缀可见。
  3. **LEGACY DECIMAL 算术**:`rewriteDecimalArithmetic` 删掉 `if (!raises) return null;`,LEGACY 也包 `spark_decimal_check`/`spark_decimal_div_check`,eval_mode=0(SparkEvalMode.LEGACY)。依据:spark_LEGACY.jsonl 行 146(`decimal(38,0)+1` 在 Spark 3.5.2/4.2.0 ansi=false 为 NULL),`ansi_err_15`。副作用(预期内):语句类型改为 Spark 的窄 DECIMAL(`1+1.5`=decimal(3,1)、`1.5*2.25`=decimal(6,3)),与 out-t2-35/42-false/true 第 15 行一致。
  4. **LEGACY 常量超精度 DECIMAL CAST**:`rewriteSparkCast` 对 `target.isDecimalV3() && !ansi` 先走 `foldConstantDecimalCast`:HALF_UP 到目标 scale,整数位超过 p-s 时折成目标类型 `NullLiteral`,能放下或非常量保持原生 CAST。依据:spark_LEGACY.jsonl 行 147(`cast(123.45 as decimal(4,2))`=NULL),`ansi_err_16`。known limitation:`ExprToSql`/`AST2SQL` 把 `NullLiteral` 打成 `NULL`,视图 SQL 会丢 DECIMAL 类型(值本来就是 NULL);是否要改记录为"需要决定"。
  5. **conv**:确认 `rewriteConv` 已传 `evalMode(ctx.semantics(), false)`,LEGACY=0、ANSI=1;BE 侧 `spark_math_functions.cpp` 的 conv 现在按 Spark NumberConverter 语义("zz" 首个非法位结束转换 → '0',只有 ANSI 溢出 raise、TRY 返回 NULL),`ansi_an_62` 应在重部署后转绿。BE 文件未由我改动。
- BE 现状(只读确认,未改):`decimal_check`/`decimal_div_check` 已在非 ANSI 模式把溢出/除零行置 NULL(仅 ANSI raise),FE 的 LEGACY 包装与之一致,`ansi_err_15` 依赖这两侧同时生效。
- 未解决/需要决定:**ANSI** 常量超精度 DECIMAL CAST 的 `CAST_OVERFLOW` 仍未模拟(Spark ANSI raise,SR 饱和);本轮按"不改超出请求范围"处理,记录为"需要决定"。
- 测试改动(新期望均有依据):`SparkAnsiArithmeticRewriteTest`(LEGACY 也包 check;新增 `testOverPrecisionDecimalCastIsNullInLegacy`,类型断言改为与同语句能放下的 CAST 类型相等并核对 p=4/s=2,避免猜 DECIMAL32/64)、`SparkTypeCoercionAnalyzerTest`(LEGACY 类型改 Spark 类型 + 两模式都有 `spark_decimal_check`)、`SparkConvRadixTest`(eval_mode 按 ansi 断言 0/1)。旧期望/新期望/依据对照表见给协调者的汇报。
- 下一步:协调者 clean 重编 FE(如需连 BE conv/decimal_check 一起)+ 重部署 → harness 四组 → 允许项外的人工判断。
- 已读 notes 到:N10(本轮同时已读 N11)

## 19:40 红→修(harness 首轮后的第二轮修复)
- 进度:93%,当前步骤:第二轮修复
- 做了:
  - BE 已完成:conv 按 Spark `NumberConverter` 重写(非法数字保留前缀、`'zz'`→`'0'`、`'+'` 非法、`'-'`→`'0'`、负进制补码、LEGACY 饱和),`spark_decimal_check`/`decimal_div_check` 增加 `|value| >= 10^p` 精度溢出检测(ANSI 用完整 int128 文本报 `NUMERIC_VALUE_OUT_OF_RANGE`,LEGACY/TRY 置 NULL),并扩了 gtest;
  - FE 已完成:Spark 解析错误加 `[PARSE_SYNTAX_ERROR]`、未注册函数拒绝加 `[UNRESOLVED_ROUTINE]`、LEGACY 也包 `spark_decimal_check`(mode=0)、常量超精度 DECIMAL cast 折 NULL;
  - 新决定:ANSI 常量/列值超精度 DECIMAL CAST 不折、不在 FE 报错,新增 BE `spark_cast_decimal(value,p,s,eval_mode)`,LEGACY/TRY NULL、ANSI 报 `NUMERIC_VALUE_OUT_OF_RANGE`(实测 3.5.2/4.2.0 同类);BE 代理加函数,FE 代理同步路由并更新测试。
- 下一步:两个代理完成后增量重编 FE/BE → 重新部署(同 N11 步骤)→ harness 四组 → 统一删除 stale allowlist。
- 需要决定:无
- 已读 notes 到:N11

## 19:55 超精度 DECIMAL CAST 改为路由 `spark_cast_decimal`(FE 侧,未编译)
- 进度:95%,当前步骤:按协调者新决定改完 FE,等 BE/gensrc 落盘后一起重编
- 已读 notes 到:N12(本轮同时已读 N10/N11)
- 决定来源:协调者两条消息(N12 19:37 + 前一条)——ANSI 与 LEGACY 的显式 `CAST(<数值> AS DECIMAL(p,s))` 都不在 FE 折叠/报错,统一路由到新 BE 函数 `spark_cast_decimal(value, p, s, eval_mode)`,LEGACY/TRY 由 BE 置 NULL,ANSI 由 BE 报 `[NUMERIC_VALUE_OUT_OF_RANGE]`;这是本批门禁 `cast(123.45 as decimal(4,2))` ansi=true 的等义写法。
- 改了什么(只动 FE):
  1. `FunctionSet`:新增 `SPARK_CAST_DECIMAL = "spark_cast_decimal"`。
  2. `SparkFunctionRewriter`:删除上一轮的 `foldConstantDecimalCast`/`constantDecimal`,改为 `decimalCastFunction(source, target, ctx)`:
     - 源为整数 → `CAST(source AS BIGINT)`;源为浮点 → `CAST(source AS DOUBLE)`;源为 DECIMAL32/64/128 → 归一化到 `DECIMAL128(源 p, 源 s)`(与 `spark_cast_integral` 的源约定一致);字符串源仍走 `spark_string_to_decimal`;NULL/DATE/TIMESTAMP/BOOLEAN/DECIMAL256 源保持原生 CAST。
     - 构造 `spark_cast_decimal(value, p, s, eval_mode)`,`eval_mode` 用 `SparkEvalMode`(LEGACY=0/ANSI=1/TRY=2 中本批只产生 0/1),`setType(target)` + `setSparkPinnedReturnType(target)` 后 `ctx.analyze`,返回调用本身(不折叠)。
     - `target.getScalarPrecision() > 38`(Spark DECIMAL 上限)时返回 null,保持原生 CAST,避免给 Spark 无法拼出的 DECIMAL256 目标接 BE 函数(锁在测试里)。
  3. `rewriteSparkCast`:`target.isDecimalV3()` 时先走上面的路由(两模式都走),原来的字符串 CAST 分支与整数标记分支不变;`try_cast` 仍保持原生 CAST(见"需要决定")。
  4. `SparkRaisingFunctions.EVAL_MODE_FUNCTIONS`:加 `spark_cast_decimal`,ANSI 时参与 T4 的惰性求值/谓词下发保护。
- 依据(未新跑 Spark,引用既有实测):`tools/spark-compat/diff/results/spark_LEGACY.jsonl` 行 147(`cast(123.45 as decimal(4,2))` = NULL,probe `ansi_err_16`);`results_ansi.json` 与 `results_4.2_ansi.json` 行 696(ANSI 超范围 DECIMAL cast 的类为 `NUMERIC_VALUE_OUT_OF_RANGE`,不是 `CAST_OVERFLOW`)。
- 测试:`SparkAnsiArithmeticRewriteTest#testOverPrecisionDecimalCastIsNullInLegacy` 重写为 `#testDecimalCastIsRoutedToSparkCastDecimal`:两模式断言 `spark_cast_decimal` + eval_mode(0/1)、p/s=4/2、DOUBLE 源、返回类型 = `decimal(4,2)`;计划行含 `spark_cast_decimal(..., 4, 2, 0/1)`;整数源→BIGINT、DECIMAL(9,3) 源→DECIMAL128(9,3)、字符串源→`spark_string_to_decimal`、能放下的常量也不折叠、p=50 目标保持原生。其余 Spark 测试逐个核对(类型未变,计划文本断言如 `SparkParserBasicTest` 的 "DECIMAL" 由函数名本身满足),无需改动。
- 跨代理依赖(阻塞):`gensrc/script/functions.py` 尚无 `spark_cast_decimal` 注册,`be/src/exprs/spark_errors.h` 的 `kSparkEvalModeRaisingFunctions` 也还没有该名字。FE 需要的重载(值参数类型 + INT + INT + TINYINT,返回 DECIMAL128,FE 用 pinned 返回类型覆盖):`(BIGINT, INT, INT, TINYINT)`、`(DOUBLE, INT, INT, TINYINT)`、`(DECIMAL128, INT, INT, TINYINT)`;且 `spark_cast_decimal` 必须列入 BE 的 eval_mode raising 名单,否则 `SparkAnsiLazyEvaluationTest#testFeRaisingFunctionListMatchesBackend` 会红。
- 需要决定:1) `TRY_CAST(x AS DECIMAL(p,s))` 目前不在路由范围(协调者只要求显式 CAST,且 TRY 语义下 BE mode=2 即可覆盖,但改它会动现有"try_cast 保持原生 CAST"的测试期望);2) 视图固化:调用会以 `spark_cast_decimal(...)` 文本进视图定义,默认方言读视图时该名字不可解析——与 `spark_cast_integral` 同类问题,N12 已记入第 5 批视图固化,本批不处理。
- 未跑 maven/单测、未 commit/push、未部署;allowlist 未改。

## 20:05 红(BE:`spark_cast_decimal` 落盘 + harness 首轮 BE 缺陷修复,未编译)
- 进度:96%,当前步骤:BE 实现完成,等协调者统一增量重编
- 红/绿:红(只做代码与 gtest,未编译、未跑 gtest);本轮全部为定向修改
- 已读 notes 到:N12(含协调者中途发来的 FE 最终签名;即 19:55 FE 条目里列的三个重载)
- 做了什么(BE;未 commit/push、未部署、未停 FE/BE):
  1. 修部署后 harness 的 BE 侧缺陷:`conv` 按 Spark `NumberConverter` 语义(只有 `'-'` 是符号、非法位保留前缀、无符号 64 位累加、负进制补码/符号);`decimal_check`/`decimal_div_check` 增加目标 `DECIMAL(p,s)` 精度检测(int128 溢出之外),ANSI 报 `NUMERIC_VALUE_OUT_OF_RANGE` 且用完整 int128 文本,LEGACY/TRY 逐行置 NULL;NULL 操作数不再误报。
  2. 新增 `spark_cast_decimal`,按协调者最终签名对齐(中途从 TINYINT/VARCHAR 版收缩,**VARCHAR 重载与对应 gtest 已删除**):
     - fn_id 400150 `(DECIMAL128, INT, INT, TINYINT) -> DECIMAL128`、400151 `(BIGINT, ...)`、400152 `(DOUBLE, ...)`;`gensrc/script/functions.py` 已注册,BE 符号 `SparkMathFunctions::cast_decimal<TYPE_*>`。
     - 行为:源值 HALF_UP 对齐到目标 s,`|unscaled| >= 10^p` 或舍入后越界 → LEGACY/TRY 该行 NULL;ANSI → `[NUMERIC_VALUE_OUT_OF_RANGE] <源值文本> cannot be represented as Decimal(<p>, <s>)`;DOUBLE 走 Java `Double.toString`(2.675→2.68、1.005→1.01、9.995→DECIMAL(3,2) 越界),NaN/±Infinity 两模式 NULL;DECIMAL 源用列自身 scale,BIGINT 按 scale 0。
     - `be/src/exprs/spark_errors.h` 的 `kSparkEvalModeRaisingFunctions` 加入 `spark_cast_decimal`(现 28 个,并集 34 个),供 T4 惰性求值与 FE 名单一致性测试。
     - gtest:`SparkAnsiMathTest.castDecimal`,三模式 x DECIMAL128/BIGINT/DOUBLE 源,边界 123.45→(4,2) 拒绝、12.34→(4,2) 放行,含 999.995/9.995 舍入越界、NaN/Infinity。
  3. 契约 `/tmp/t3-contract.md`:§1 签名表、§3 行为表、§4 LEGACY 也包 check、§16 fn_id 占用(400088–400152,65 个,400153 起预留)、§18.1 名单(28/34)、新增 §19 全部同步。
- Spark 实测依据(3.5.2,两模式):`/tmp/b3castdec/out-{false,true}.txt`、`/tmp/b3castdec2/out-{false,true}.txt`、`/tmp/b3castdec3/out-{false,true}.txt`;关键行:`cast(123.45 as decimal(4,2))` ansi=true 报 `[NUMERIC_VALUE_OUT_OF_RANGE] 123.45 cannot be represented as Decimal(4, 2)`、ansi=false NULL;`cast(12.34 as decimal(4,2))` 两模式 12.34;`cast(9.995d as decimal(3,2))` ANSI 报错/LEGACY NULL;`cast(2.675d as decimal(3,2))`=2.68;`cast(0.005d as decimal(1,1))`=0.0;NaN/Infinity 两模式 NULL;`cast(1e40 ...)` 消息为 41 位十进制原文。
- 跨代理对齐:FE 19:55 条目列的重载与本次注册完全一致;p/s 为 INT 常量;返回类型由 FE pin 成 `DECIMAL128(p,s)`;字符串源仍走 `spark_string_to_decimal`,p>38/DATE/TIMESTAMP/BOOLEAN/DECIMAL256 走原生 CAST。
- 范围外发现(记录,未修):原生 DECIMAL CAST 不检查目标精度(各模式、各源,本批新函数只覆盖 FE 路由的三类源);`spark_conv` 进制参数 TINYINT 导致 FE 窄化(258→2)与 Spark 的 NULL 不一致(FE 侧签名选择);`spark_string_to_decimal`(400123)用 `StringParser::string_to_decimal`,对"舍入后越界"的字符串(实测 `cast('99.999' as decimal(4,2))`:Spark ANSI 报错/LEGACY NULL,SR 会得 99.99),且消息用未 trim 原文。
- 需要决定:1) 是否统一修 `spark_string_to_decimal` 的"舍入后越界"与消息文本(本批不改,避免动第 2 批函数);2) `TRY_CAST(x AS DECIMAL(p,s))` 是否也走 `spark_cast_decimal`(FE 条目列为待定,BE mode=2 已就绪);3) `spark_string_to_decimal` 的 allowlist/门禁判定是否需要为本条已知差异留记录。
- 下一步:协调者统一增量重编 FE/BE → 跑 BE gtest(含 `SparkAnsiMathTest.castDecimal`)→ 重部署 → harness 四组。

## 20:25 红(`spark_string_to_decimal` 与 `spark_cast_decimal` 统一语义,未编译)
- 进度:97%,当前步骤:按协调者后续要求修完字符串源,等 BE UT 构建(`/tmp/b3-be-green3.log`)结束后统一重编
- 红/绿:红(未编译、未跑 gtest);定向修改
- 已读 notes 到:N12
- 改了什么(BE):
  1. 新增共享头 `be/src/exprs/spark_decimal_cast.h`:`SparkDecimalText`/`parse_spark_decimal_text`/`spark_decimal_text`/`rescale_spark_decimal_digits`/`spark_decimal_digits_to_int128` 从 `spark_math_functions.cpp` 的匿名命名空间移出,`spark_cast_decimal` 与 `spark_string_to_decimal` 共用,避免两边语义漂移。
  2. `SparkStringFunctions::string_to_decimal`(400123)不再用 `StringParser::string_to_decimal`,改为:
     trim → 按 BigDecimal 语法解析(可选符号、一个小数点、e/E 指数)→ **先 HALF_UP 到目标 scale,再检查 `|unscaled| >= 10^p`**。
     LEGACY/TRY 越界行 NULL;ANSI 越界 `[NUMERIC_VALUE_OUT_OF_RANGE] <原始输入> cannot be represented as Decimal(<p>, <s>)`;语法错误仍 `CAST_INVALID_INPUT`。
     修掉 `cast('99.999' as decimal(4,2))` 得 99.99 的差异;消息值按协调者口径用原始输入。
  3. gtest(`SparkAnsiStringCastTest.stringToDecimal`):`'12.345'→(4,2)=12.35`(LEGACY/ANSI 放行)、`'99.999'→(4,2)` 越界(LEGACY NULL/ANSI `NUMERIC_VALUE_OUT_OF_RANGE` 且断言消息/TRY NULL)、`'123.45'→(4,2)` LEGACY NULL。
  4. 契约 `/tmp/t3-contract.md`:§3 `spark_string_to_decimal` 行、§19.6 更新(标注与 `spark_cast_decimal` 共用实现);指数 |e|>400 的文本仍按 malformed(已知限制,记录)。
- Spark 实测依据:`/tmp/b3strdec/out-true.txt`(`'12.345'`=12.35、`'12.344'`=12.34、`'99.999'`/`'123.45'` 均 `[NUMERIC_VALUE_OUT_OF_RANGE]`),ansi=false 的 NULL 见 `/tmp/b3strdec/out-false.txt` 与既有 `/tmp/b3castdec2/out-false.txt`。
- 第 2 项 `TRY_CAST(x AS DECIMAL(p,s))` 按协调者决定**本批不路由**,保持现状(已在契约 §19 记录);FE 不改。
- 未编译、未跑 gtest、未 commit/push、未部署。等协调者统一增量重编后跑 BE gtest(含 `SparkAnsiStringCastTest.stringToDecimal`、`SparkAnsiMathTest.castDecimal`)与 harness。

## 20:14 绿(BE 86/86);FE clean 重编中
- 进度:94%,当前步骤:第二轮修复后的绿跑
- 做了:
  - BE 最终增量重编 + gtest `/tmp/b3-be-green4.log`:86 tests / 8 suites,**86 全部通过**。包含 conv 按 `NumberConverter` 重写、`spark_decimal_check` 精度溢出检测、`spark_cast_decimal` 三重重载(400150–400152,DECIMAL128/BIGINT/DOUBLE + INT,INT,TINYINT)→ DECIMAL128)、`spark_string_to_decimal` 与 `spark_cast_decimal` 共用"先 HALF_UP 再查 |unscaled|>=10^p"、raising 名单 28/34。
  - FE 已完成 `spark_cast_decimal` 路由(显式数值 CAST→函数,LEGACY=0/ANSI=1,FE 不折不报错)、`[PARSE_SYNTAX_ERROR]`/`[UNRESOLVED_ROUTINE]` 文本、LEGACY DECIMAL check。
  - 现在:FE `clean` 重编(需要重新生成 builtins,因为 `functions.py` 改了)并跑 Spark 全量 + `ExpressionAnalyzerTest` + `TypeTest`(`/tmp/b3-fe-full4.log`);checkstyle 不跳过。
- 下一步:FE 绿后重建 BE 部署制品(`build_Release`),然后按 N11 步骤重新部署 FE+BE → 跑四组 harness → 清理 stale/phase2-later allowlist。
- 需要决定:无
- 已读 notes 到:N12

## 20:14 更正与说明(N13)
- 进度:94%,当前步骤:第二轮修复后的绿跑
- 更正:本文件中标题为 `## 20:05`(BE)与 `## 20:25`(FE)的两条是子代理用估计时间写的,实际写入早于 19:56。内容有效,仅时间戳不准;已要求两个代理此后一律用 `date +%H:%M` 记录真实时间。
- N13 已读:同意 `spark_cast_decimal`/`spark_string_to_decimal` 的统一语义与 TRY_CAST 不路由;三条范围外发现(原生 DECIMAL cast 不查目标精度、conv radix 用 TINYINT 时 258→2、指数 >400 当语法错误)会列入完成汇报。
- 当前:FE `clean` 重编 + 全量 Spark 套件正在跑(`/tmp/b3-fe-full4.log`),BE 最终 gtest 86/86。
- 已读 notes 到:N13

## 20:14 N13 计时口径修正(无代码改动)
- 已读 notes 到:N13。
- 收到 N13:进度条目必须用真实时间标题。上一条标题 `19:55` 是估计值,本节不回改上条内容,仅在此声明;本条目标题来自执行 `date +%H:%M`(20:14)。之后每次写进度都先执行 `date +%H:%M` 再写标题。
- N13 其余结论(同意 `spark_cast_decimal`/`spark_string_to_decimal` 统一语义、TRY_CAST 不路由;三条范围外发现由协调者汇总)已确认,FE 侧无需再改。
- 未跑 maven/单测、未 commit/push、未部署;allowlist 未改。

## 20:35 红(FE 修窗口 sum/avg `INVALID_TYPE` 与 DECIMAL 字面量测试期望,未编译)
- 进度:96%,当前步骤:FE clean 全量 554 tests 的 1 Failure + 2 Errors 修复;等协调者重编
- 红/绿:红(未编译、未跑单测);按协调者指派的两个问题定向修改
- 已读 notes 到:N13
- 1. 真实缺陷(Error 2 条):`SparkDecimalFunctionAlignmentTest.testSumOverWindowIsRenamed` / `testAvgOverWindowIsRenamed` 报 `[UNRESOLVED_ROUTINE] No matching function with signature: sum(INVALID_TYPE)`。
  - 根因:`bottomUpAnalyze` 先分析子节点,`CAST(v1 AS decimal(10,2))` 被子节点遍历改写为 `spark_cast_decimal` 并替换进 `AnalyticExpr.children_`;但 `AnalyticExpr` 不重写 `setChild`,它的 `fnCall`、`partitionExprs`、`orderByElements` 仍持有原来那个从未被 visit 的 `CastExpr`(类型 `INVALID_TYPE`)。`visitAnalyticExpr` 直接 `visit(node.getFnCall())`(不是自底向上),于是 `rewriteSum`/`rewriteAvg` 收到 `INVALID_TYPE`,函数解析抛 `sum(INVALID_TYPE)`,窗口里的 `spark_sum`/`spark_avg` 根本没生成。
  - 修复:`AnalyticExpr.syncWithChildren()` 由 private 改 public(`resetAnalysisState` 原调用不变,Javadoc 补上自底向上分析场景);`ExpressionAnalyzer.visitAnalyticExpr` 在 `node.getFnCall().getFn() == null` 时先 `node.syncWithChildren()`,把已分析/已改写的实参刷进 fnCall 再解析。
  - `getFn() == null` 守卫的原因:改写后的 `spark_sum(arg, eval_mode)` 比 `children_` 多一个 eval_mode 实参;对已解析的调用无条件同步会以 `numArgs = 2` 把 `children_[1]`(分区表达式)写进 fnCall 的 eval_mode 位置。只在调用尚未解析时同步,方向与既有 `SelectAnalyzer.visitAnalyticExpr` 的 fnCall 子节点同步一致。
  - 结论:两参数 `spark_sum`/`spark_avg` 在窗口里可解析,参数类型为 DECIMAL(10,2)(测试期望 DECIMAL(20,2)/DECIMAL(14,6) 不应变)。
- 2. 测试期望错:`SparkAnsiArithmeticRewriteTest.testDecimalCastIsRoutedToSparkCastDecimal` 期望源 `DOUBLE`,实际 `DECIMAL128(5,2)`。
  - 修正:`123.45` 在 Spark 方言是 DECIMAL(5,2) 字面量(`typeof(1.5)` = decimal(2,1)),DECIMAL 源按契约保留精度并归一化到 DECIMAL128,断言改为 `TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 5, 2)` 并加注释说明字面量是 DECIMAL 源。
  - 为不丢浮点分支覆盖,新增 `cast(tf as decimal(10,2))` 断言源为 `FloatType.DOUBLE`(原先只有整型 `tc`→BIGINT 与 DECIMAL `tj`→DECIMAL128(9,3) 两条)。
- 改动文件(仅 FE):
  - `fe/fe-core/src/main/java/com/starrocks/sql/ast/expression/AnalyticExpr.java`(`syncWithChildren` 可见性 + Javadoc)
  - `fe/fe-core/src/main/java/com/starrocks/sql/analyzer/ExpressionAnalyzer.java`(`visitAnalyticExpr` 守卫同步)
  - `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkAnsiArithmeticRewriteTest.java`(断言 + 浮点源覆盖)
- 已知依赖(不变):`spark_cast_decimal` 仍需 gensrc 注册与 `be/src/exprs/spark_errors.h` 名单,否则 `SparkAnsiLazyEvaluationTest#testFeRaisingFunctionListMatchesBackend` 仍红;BE 侧 `spark_cast_decimal` 三重重载已落盘。
- 未跑 maven/单测(按要求)、未 commit/push、未部署、未改 allowlist。

## 21:07 红(测试会话模式修正,未编译)
- 进度:97%,当前步骤:FE clean 全量仅剩 `testDecimalCastIsRoutedToSparkCastDecimal` 1 Failure,修测试
- 红/绿:红(未编译、未跑单测);仅测试改动
- 已读 notes 到:N13
- 现象:`assertPlanShowsEvalMode` 期望 eval_mode=1,计划行是 `spark_cast_decimal(6: tf, 10, 2, 0)`。
- 根因:同方法上方 `for (int mode : {ANSI, LEGACY})` 循环最后一次把会话设成 LEGACY,随后直接 `assertPlanShowsEvalMode(..., ANSI)` 依赖了循环的残留会话状态,所以计划行是 LEGACY 的 0。
- 修复(`SparkAnsiArithmeticRewriteTest.testDecimalCastIsRoutedToSparkCastDecimal`):计划断言改为对 `{ANSI, LEGACY}` 两个模式显式 `setSparkAnsiEnabled` 后再 `assertPlanShowsEvalMode(..., mode)`,注释说明不能依赖上一个循环的遗留设置;测试意图仍是"路由 + 模式正确"。其余断言不变(循环结束后会话为 LEGACY,后续断言的 `output(..., false)` 本就显式传 false)。
- 只改这一个测试文件;未跑 maven、未 commit/push、未部署、未改 allowlist。

## 21:07 进行中(绿跑收尾;准备重新部署)
- 进度:96%,当前步骤:最终绿跑与部署
- 做了:
  - BE 最终 gtest 86/86(`/tmp/b3-be-green4.log`);BE 部署制品已用最新代码重建:`be/output/lib/starrocks_be`(2.89GB,20:50,待 strip)。
  - FE clean 全量:`/tmp/b3-fe-full5.log` 554 tests,最后只剩 1 条测试自身问题(`testDecimalCastIsRoutedToSparkCastDecimal` 的 ANSI plan 断言依赖了循环残留的 LEGACY 会话)。已改为对 ANSI/LEGACY 各自显式设置会话后断言;现在重跑该测试类并打包 FE jar。
- 下一步:确认该测试绿 + 打包 → 重新部署 FE+BE(安全步骤)→ 四组 harness → 清理 stale/`phase2-later` allowlist → 性能复测 + 故障注入。
- 需要决定:无
- 已读 notes 到:N13

## 21:16 已部署(第二轮最终制品)
- 进度:97%,当前步骤:harness 复跑
- 部署(按安全步骤,线上文件不先删):
  - strip 后 `starrocks_be` sha256 `d026a0d6…`;`fe-core-4.1.jar` `dde3e29d…`;`fe-parser-4.1.jar` `61153126…`;暂存 `.new` 校验后替换。
  - 21:15:00 开始;FE 停 2s、BE 停 10s;启动后 FE READY、BE 端口就绪;FE PID 3273376 启动 21:15:36、BE PID 3273818 启动 21:15:37;`show backends` Alive=true、LastStartTime 21:15:45。
  - 冒烟(LEGACY):`conv('zz',10,2)`=0、`cast(123.45 as decimal(4,2))`=NULL、`2147483647+1`=-2147483648。
- 现在:harness `ansi=false` 3.5/4.2 全量复跑(`/tmp/b3-h2-35f.log`、`/tmp/b3-h2-42f.log`)。
- 下一步:按结果清理 stale/`phase2-later` allowlist,再跑 `ansi=true` 三组门禁,然后性能复测与故障注入。
- 需要决定:无
- 已读 notes 到:N13

## 21:22 红(harness 第二轮:56 条,其中真实缺陷 2 类)
- 进度:97%,当前步骤:harness 第二轮修复
- 做了:第二轮部署后 `ansi=false` 3.5/4.2 均 56 条(两版相同):
  - **真实缺陷**:
    - `schema_pmod_dec`:DECIMAL `pmod(5.5, -2.0)` 在多行常量表达式上逐行交替返回 `1.5 / 0.0`(单行正确),疑似多行执行时的状态/缓冲区复用缺陷,已交 BE 代理并补多行 gtest;
    - `ansi_err_b02/b03/b04`:`sum/avg(x) from values (cast(... as decimal(38,0)))` 报 `Incompatible return types 'INVALID_TYPE'`,已交 FE 代理(疑与窗口 sum/avg 同根因)。
  - **allowlist 维护(已做)**:删除 15 个探针 × 4 键的 stale 行(60 条),更新 13 个漂移探针的 `sr_expected`(52 条,其中错误文本新增 `[UNRESOLVED_ROUTINE]` 的条目补了原因);allowlist 691→**631** 条,`test_allowlist` OK。
  - 待复核漂移:`agg_decimal_div`(sum/count 的 DECIMAL 除法 scale/值变)、`cast_s2_decimal`(字符串→DECIMAL 溢出行为变化),已保留并更新期望,下一轮 harness 再确认是否仍属已知 gap。
- 下一步:两个代理修完后增量重编 FE/BE → 重新部署 → harness `ansi=false` 复跑 → `ansi=true` 三组门禁。
- 需要决定:无
- 已读 notes 到:N13

## 21:25 红(修 values 内联关系列类型 INVALID_TYPE + FE 测试,未编译)
- 进度:98%,当前步骤:harness ansi=false 剩余 3 条真实差异(`ansi_err_b02/b03/b04`)修复;等协调者重编
- 红/绿:红(未编译、未跑单测);实现 + 测试改动
- 已读 notes 到:N13
- 结论 1(协调者问的覆盖情况):窗口那次修复(`AnalyticExpr.syncWithChildren`)与 values 无关,不是同一 root cause。窗口问题在 `AnalyticExpr` 的 fnCall 子节点陈旧;values 问题在 `QueryAnalyzer.visitValues` 丢弃了 `analyzeExpression` 的返回值。
- 根因:`visitValues` 用 `analyzeExpression(e, ...)` 分析行表达式但丢弃返回值。`bottomUpAnalyze` 对根节点是 Spark CAST(`cast(... as decimal(38,0))`)时返回新的 `spark_cast_decimal` 调用、原 `CastExpr` 从未 visit(类型 `INVALID_TYPE`);行里留的是原节点,于是 `getCommonSuperType(INVALID_TYPE, INVALID_TYPE)` 抛 `Incompatible return types 'INVALID_TYPE' and 'INVALID_TYPE'`,值的列类型拿不到,外层 `sum/avg/try_sum` 自然解析失败。
- 修复(`fe/fe-core/src/main/java/com/starrocks/sql/analyzer/QueryAnalyzer.java`):
  1. `analyzeExpression(...)` 改为返回分析的节点(原调用方忽略返回值,行为不变)。
  2. `visitValues`:新增 `analyzeRow(...)`,每个字段用返回值替换;行列表用 `rows.set(rowIdx, ...)` 整体替换而不是 `row.set(...)`,因为无 FROM 的 values(`SELECT sum(1)` 由 `ValuesRelation.createNullValues` 构造)内层行是不可变的,直接 set 会抛 `UnsupportedOperationException`。行宽检查仍在分析前(保持原异常顺序)。
- 新增 FE 测试(`SparkAnsiArithmeticRewriteTest.testDecimalCastInValuesRelationReachesTheColumnType`):对应 b02/b03/b04 的 SQL 形态,断言两行都保留 `spark_cast_decimal`(LEGACY 0)且类型 DECIMAL(38,0)、values 列类型 DECIMAL(38,0)、`sum`→`spark_sum` DECIMAL(38,0)、`avg`→`spark_avg` DECIMAL(38,4)、`try_sum`→`spark_sum` eval_mode TRY(2);`findValues` 兼容 SubqueryRelation 包装。
- 范围外发现(未改,交协调者定):`QueryAnalyzer.analyzeOrderByClause`(私有,子查询 ORDER BY 路径)与 `visitPivotRelation` 等处同样丢弃 `analyzeExpression` 返回值;其中子查询 `ORDER BY cast(... as decimal)` 会保留未分析的 CastExpr(类型为 null,后继 `getType().canOrderBy()` 可能 NPE)。顶层 SELECT 的 ORDER BY 走 `SelectAnalyzer`,已用 `visit` 返回值,不受影响。
- 未跑 maven/单测、未 commit/push、未部署、未改 allowlist。

## 21:25 等待编译(无代码改动)
- 已读 notes 到:N13。
- 协调者决定:`analyzeOrderByClause`、`visitPivotRelation` 丢弃返回值的范围外发现本批**只记录不修**,由协调者写入完成汇报的"新发现缺陷";FE 侧不再改动这两处。
- 当前状态:values 修复 + FE 测试已完成,等 FE clean 全量结果。若绿,后续仅剩 BE pmod 多行缺陷修复与重新部署(非本代理范围)。
- 未跑 maven、未 commit/push、未部署、未改 allowlist。

## 21:34 绿(未编译):pmod 多行缺陷根因是 DECIMAL CAST 返回家族不匹配,已修并补多行 gtest
- 进度:98%,当前步骤:harness 第二轮 `schema_pmod_dec` 修复收尾;等协调者统一增量重编
- 红/绿:实现 + 测试改动,未编译、未跑单测;未 commit/push、未部署、未改 allowlist
- 已读 notes 到:N13
- 根因(不是 `spark_pmod` 状态复用):`pmod` 的两个参数是 `spark_cast_decimal(5.5, 3, 1, 0)` 和 `spark_cast_decimal(-2.0, 3, 1, 0)`,FE 把这两个函数的返回类型 pin 成 CAST 目标 `decimal(3,1)`(具体家族 DECIMAL64),BE 却固定建 DECIMAL128 列;窄槽按自己的元素宽度读 int128,把每个值拆成低/高 64 位,经 exchange 后逐行交替成 `1.5 / 0.0`。集群实测:`cast(5.5 as decimal(3,1))` 本身就是 `5.5, 0.0, 5.5, 0.0...`,`cast(-2.0 as decimal(3,1))` 是 `-2.0, -0.1, ...`;原生 (非 Spark 方言) cast 和 DECIMAL128 家族 (`decimal(38,0)`) 都正常,与家族假设一致。
- 修复(BE,`be/src/exprs/`):
  - `spark_decimal_cast.h` 新增 `SparkDecimalColumnBuilder`:按 `context->get_return_type().type` 建 DECIMAL32/64/128/256 列;值检查保证收窄精确;DECIMAL256 走 `int256_t`(新增 `spark_decimal_digits_to_int256`,最多 76 位)。
  - `spark_math_functions.cpp`(`cast_decimal`、`spark_decimal_cast_overflow` 签名带 builder)和 `spark_string_functions.cpp`(`string_to_decimal`)改用该 builder。
  - 顺带确认:`cast('x' as decimal(50,2))` 在 Spark 方言下 FE 也路由到 `spark_string_to_decimal`(集群 `EXPLAIN` 实测),此前同样有槽宽错配;现在 BE 能正确构造 DECIMAL256 列并解析 39..76 位的值,该潜在缺陷一并消失。
- 新增 gtest(`be/test/exprs/spark_ansi_functions_test.cpp`):
  - `SparkAnsiMathTest.castDecimalReturnFamily`:256 行常量 DOUBLE 12.34 → DECIMAL32(4,2)/64(15,2)/128(30,2)/256(10,3),断言 `type_size` 4/8/16/32 与每行值;另有 BIGINT 源 → DECIMAL32 256 行。
  - `SparkAnsiStringCastTest.stringToDecimalReturnFamily`:256 行 "12.34" → DECIMAL64(10,3)/32(4,2)/128(30,2)/256(50,2);另 256 行 40 位数字串(超 int128)→ DECIMAL256(50,0) 逐行校验 int256 值。
  - 复现 SQL 写在测试注释里:`SELECT cast(5.5 as decimal(10, 3)) FROM (SELECT 1 FROM diff_t LIMIT 8)`。
- `agg_decimal_div` 结论(**FE 侧类型规则,不是本批 DECIMAL 除法检查引入的**):
  - Spark 3.5.2 实测:`typeof(sum(d))`=decimal(28,4)、`typeof(d)`=decimal(18,4)、`typeof(count(d))`=bigint、`typeof(sum(d)/count(d))`=decimal(38,14),值 `-90681.42420477117819`;
  - SR:`sum(d)` 是 DECIMAL128(38,4),除法按 FE 规则 `scale=max(6,s1+p2+1)=25`、precision 再截 38 → DECIMAL128(38,25);且商走原生 decimal128(38,10) 再放大,值 `-90681.424204771200...`。
  - 与 Spark 规则不一致的原因是两点:①Spark `sum(decimal(p,s))` 是 `decimal(min(p+10,38),s)`,FE 的 `spark_sum` 给 (38,4);②Spark `Divide` 在 p>38 时用 `adjustPrecisionScale`(`scale=max(38-intDigits, min(scale,6))`),FE 只把 precision 截到 38、保留 scale。BE `spark_decimal_div_check` 只能校验,无法找回 scale 10 之后已丢的位。
- 下一步:等协调者重编/重测;harness 复跑 `schema_pmod_dec` 与 `ansi_err_b02/b03/b04` 后回报。
- 需要决定:`agg_decimal_div` 按 FE 侧类型规则修(FE 代理:`spark_sum` 返回 `min(p+10,38)` + 除法 `adjustPrecisionScale`)还是登记为已知 gap;BE 侧不改。
- 已读 notes 到:N13

## 21:36 补充(上一条的 gtest 清单)
- 进度:98%,同上;未编译、未跑单测、未 commit/push、未部署、未改 allowlist
- 已读 notes 到:N13
- 上一条列 gtest 时漏写 `SparkAnsiArithmeticTest.pmodDecimalMultiRow`:协调者要求的 pmod 多行用例,256 行同一 chunk,
  `(5.5, -2.0)` 在 DECIMAL32(3,1)/64(15,1)/128(30,1) 三个家族全为 1.5(unscaled 15),逐行断言并校验 `type_size` 4/8/16。
  测试文件里加了 `decimal_column_of<Type>(precision, scale, values)` 辅助函数以构造非 const 的各家族 DECIMAL 列。
- 另:`castDecimalReturnFamily` 也覆盖 DECIMAL256(10,3)(显式 `decimal256(p,s)` 且 p<=38 时 FE 会 pin 该家族)。

## 21:40 绿(BE 89/89;按 N14 做最终 clean 全量)
- 进度:98%,当前步骤:最终验收
- 做了:
  - BE UT 重编 + gtest `/tmp/b3-be-green5.log`:**89 tests / 8 suites,全部通过**(新增 DECIMAL32/64/128/256 家族多行测试与 pmod 多行用例)。
  - pmod 根因已确认不是状态复用:FE 把 `spark_cast_decimal` 返回类型 pin 成 `decimal(3,1)`(DECIMAL64 家族),BE 固定按 DECIMAL128 建列,窄槽读宽数据导致逐行交替;已按 `context->get_return_type()` 家族建列,并修 `spark_string_to_decimal`/`decimal_cast_overflow` 同类问题。
  - N14 执行:`agg_decimal_div` 按 `pre-existing` 登记(4 行原因已改写:sum 的 DECIMAL 结果类型与除法 scale 调整未对齐 Spark,FE 类型规则,二期范围外);`analyzeOrderByClause`/`visitPivotRelation` 只记录。
  - 按 N14 要求,FE 正在做最终 **clean 全量 + 默认方言回归**(`/tmp/b3-fe-final-full.log`,含 checkstyle),BE 另有 `/tmp/b3-be-green5.log`。
- 下一步:BE 代理完成家族审计后重建部署制品 → 重新部署(沿用 N11 同意,不再写待部署确认)→ 四组 harness。
- 需要决定:无
- 已读 notes 到:N14

## 21:44 绿(未编译):DECIMAL 返回家族审计完成(4 处同类缺陷已修 + 1 条 21:34 结论修正)
- 进度:98%,当前步骤:按 N14/协调者要求审计"FE pin 返回类型家族 vs BE 自建结果列"
- 红/绿:绿(设计上);目标性审计,未编译、未跑单测;未 commit/push、未部署、未改 allowlist
- 已读 notes 到:N14
- 审计口径:凡 FE 把返回类型 pin 成具体 DECIMAL32/64/128/256 家族、而 BE 自己建结果列的路径,一律按 `context->get_return_type()` 的家族建列(上一轮已引入 `SparkDecimalColumnBuilder`,支持 32/64/128/256 四家族)。
- 有缺陷、已修(只改 BE):
  1. `SparkMathFunctions::cast_decimal`(`spark_math_functions.cpp:717`):DECIMAL128/BIGINT/DOUBLE 三个源统一 `SparkDecimalColumnBuilder(return_type.type, num_rows, precision, scale)`;`spark_decimal_cast_overflow` 改为接收 builder,越界分支也跟随家族。p>38 仍在构造前拒绝(本函数只接 Spark 38 位以内的 CAST 目标)。
  2. `SparkStringFunctions::string_to_decimal`(`spark_string_functions.cpp:603`):同上;DECIMAL256 目标用 `spark_decimal_digits_to_int256`,其余家族用 `spark_decimal_digits_to_int128`,精度检查用 `return_type.precision`。
  3. `MathFunctions::spark_pmod` DECIMAL 分支(`math_functions.cpp:719`):builder 用 `return_type.type`;结果在 int256 中算,只有 DECIMAL256 家族 `append(int256_t)`,其余家族收窄为 int128(返回精度检查保证精确)。新增 `#include "exprs/spark_decimal_cast.h"`。
  4. `SparkMathFunctions::spark_remainder<DECIMAL32/64/128>`(`spark_math_functions.cpp:464`):同上,`decimal_remainder` 用 int256 计算,落列时按家族收窄。
  5. `SparkMathFunctions::decimal_check`(554)/`decimal_div_check`(595):`decimal_column_with_nulls` 增加 `LogicalType type` 参数并在内部用 builder;`columns[0]` 原列直返的快路径加 `return_type.type == TYPE_DECIMAL128` 守卫。
- 审计后无问题(不建 DECIMAL 列,或家族由构造固定):
  1. `spark_decimal_ceil_floor`(`math_functions.cpp:108`)建 DECIMAL128 列;FE 的 SPARK_CEIL_FLOOR 分支固定 `createDecimalV3Type(PrimitiveType.DECIMAL128, ...)`(`DecimalV3FunctionAnalyzer.java:622-637`),参数也归一为 DECIMAL128。集群 `typeof` 实测 `ceil(d)`/`floor(d)` = decimal(15,0)(d=decimal(18,4))。
  2. 原生 `MathFunctions::decimal_round`(`math_functions.cpp:1379`)建 DECIMAL128 列;FE 的 DECIMAL_ROUND_FUNCTIONS 分支固定 DECIMAL128;`typeof(round(d,1))` = decimal(38,1)。
  3. `spark_sum`/`spark_avg` 聚合(`agg/spark_sum.h:97`、`agg/spark_avg.h:179`):`ResultLT=TYPE_DECIMAL128`,结果列由聚合框架按 FE 声明的返回类型创建;FE 的 SPARK_SUM/SPARK_AVG 分支固定 `createDecimalV3Type(PrimitiveType.DECIMAL128, ...)`,家族恒为 128。集群 `typeof` 实测 `sum(d)`=decimal(28,4)、`avg(d)`=decimal(22,8)、`sum(cast(d as decimal(10,2)))`=decimal(20,2)。
  4. 不建 DECIMAL 列的新函数:`spark_round` 只注册 TINYINT/SMALLINT/INT/BIGINT(`gensrc/script/functions.py:1820-1827`);`spark_cast_integral`/`spark_decimal_to_integral` 目标是整型/浮点;`spark_to_char` 是 VARCHAR;`spark_divide`/`spark_int_divide` 是 DOUBLE/BIGINT;`spark_integer_sum` 是 BIGINT;日期与字符串函数无 DECIMAL 结果。
- 残留耦合(只记录,不修):`spark_decimal_ceil_floor`、原生 `decimal_round`、`spark_sum`/`spark_avg` 都硬编码 DECIMAL128。只要 FE 继续 pin DECIMAL128 家族就安全;若 FE 改用 `createUnifiedDecimalType`(例如 sum(decimal(5,2)) 的 p+10=15 → DECIMAL64)或给聚合加 DECIMAL256 重载,这些路径会按 16 字节读写窄/宽列,需要同步改成按 `get_return_type()` 家族建列。`decimal_check`/`div_check` 的输入硬编码 `ColumnViewer<TYPE_DECIMAL128>`,目前由 FE 把两侧加宽到 DECIMAL128 保证。
- 修正 21:34 的结论(集群实测,21:41-21:43):21:34 写的"FE 的 `spark_sum` 给 (38,4)"**不对**。FE 已实现 Spark 规则:`typeof(sum(d))`=decimal(28,4)、`typeof(avg(d))`=decimal(22,8)、`typeof(sum(cast(d as decimal(10,2))))`=decimal(20,2),各 1028 行一致。`EXPLAIN` 里的 `CAST(spark_sum AS DECIMAL128(38,4))` 是除法操作数的加宽显示,不是 sum 的结果类型。`agg_decimal_div` 的差异因此只剩除法:①FE 除法结果 `scale=max(6, s1+p2+1)=25`、precision 只截到 38,未做 Spark 的 `adjustPrecisionScale`(Spark 实测 (38,14));②底层原生 DECIMAL 除法只算到 scale 10,再放大到 25 补零。按 N14 登记为 `phase2-later: decimal precision`,BE 不改。
- 下一步:等协调者统一重编 → 按 N14 重部署并跑 BE gtest 与四组 harness。
- 需要决定:无(N14 已定 `agg_decimal_div` 登记为已知 gap)
- 已读 notes 到:N14

## 22:02 绿(FE clean 全量 555/555)
- 进度:98%,当前步骤:BE 审计修复后的最终收官
- 做了:
  - FE 最终 clean 全量(`/tmp/b3-fe-final-full.log`):`555 tests, 0 Failures, 0 Errors, BUILD SUCCESS`,含 checkstyle;`ExpressionAnalyzerTest` 11、`TypeTest` 13 均通过(默认方言回归)。
  - BE 家族审计新增 5 处修复(`cast_decimal`、`string_to_decimal`、`spark_pmod` DECIMAL、`spark_remainder`、`decimal_check`/`div_check` 全部按 `get_return_type()` 家族建列),正在重编 UT 并跑 gtest(`/tmp/b3-be-green6.log`)。
  - 按 BE 实测纠正 `agg_decimal_div` 的 allowlist 原因:FE 的 `spark_sum` 已实现 `min(p+10,38)`,差异只剩除法 `adjustPrecisionScale`;4 行原因已更新,仍为 `pre-existing`。
- 下一步:BE gtest 绿 → 重建 BE 部署制品 → FE 打包 → 部署 FE+BE → 四组 harness。
- 需要决定:无
- 已读 notes 到:N14

## 22:18 已部署(最终制品)
- 进度:99%,当前步骤:harness 最终复跑
- 部署(安全步骤):strip 后 `starrocks_be` sha256 `0c4e06af…`;`fe-core-4.1.jar` `7343a53c…`;`fe-parser-4.1.jar` `8d1324ae…`;22:17:30 开始,FE/BE 停后 `mv` 覆盖并启动;FE PID 4146162 启动 22:18:08、BE PID 4146749 启动 22:18:09;`show backends` Alive=true、LastStartTime 22:18:17。
- 冒烟:`pmod(cast(5.5 as decimal(3,1)), cast(-2.0 as decimal(3,1)))` 多行全为 1.5(DECIMAL 家族修复生效);`conv('zz',10,2)`=0;`cast(123.45 as decimal(4,2))`=NULL。
- 绿证:FE clean 全量 `/tmp/b3-fe-final-full.log` 555/555;BE `/tmp/b3-be-green6.log` 89/89;checkstyle 0。
- 现在:harness `ansi=false` 3.5/4.2 复跑(`/tmp/b3-h3-35f.log`、`/tmp/b3-h3-42f.log`),随后 `ansi=true`。
- 需要决定:无
- 已读 notes 到:N14

## 22:26 红(4.2 空 IN 谓词错误类 `INVALID_SQL_SYNTAX` + FE 测试,未编译)
- 进度:99%,当前步骤:harness 4.2 最后 3 条中的 `ansi_err_44/45`(`select null in ()` / `select 1 in ()`)修复;`ansi_err_50`(try_* 缺口)按 N4 由协调者登记,不改
- 红/绿:红(未编译、未跑单测);实现 + 测试改动
- 已读 notes 到:N13
- 实测(SR 复跑前记录的 Spark 原文):
  - 3.5.2:`[PARSE_SYNTAX_ERROR] Syntax error at or near '('`(`tools/spark-compat/diff/results/spark_LEGACY.jsonl` 175-176)
  - 4.2.0:`[INVALID_SQL_SYNTAX.EMPTY_IN_PREDICATE] Invalid SQL syntax: IN predicate requires at least one value. ...`(ansi=false 与 ansi=true 都是;`spark_4.2_LEGACY.jsonl` 175-176、`spark_4.2_CORRECTED.jsonl` 175-176;harness 日志 `/tmp/b3-h3-42f.log` 第 62-65、72-75 行)
- 修复(`fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkParser.java`):
  1. 新增常量 `INVALID_SQL_SYNTAX = "[INVALID_SQL_SYNTAX] "`,Javadoc 记实测文件与行号;原 `PARSE_SYNTAX_ERROR` 的 Javadoc 更正为"3.5.2 的通用类,4.2 只对空 IN 换成命名类"。
  2. `ThrowingErrorListener` 增加语句 token 列表参数(词法阶段为 null);`syntaxError` 里按解析期 `SparkSemantics.current().isV42()` + `hasEmptyInPredicate(statement)` 选类,detail 文本(既有 `Syntax error at or near ...` 与原 msg)保持原样,只换前缀。
  3. `hasEmptyInPredicate`:在 default channel 上匹配 `IN LEFT_PAREN RIGHT_PAREN`(`()` 内无任何值);空 IN 在 Spark 语法里始终是语法错误,因此只影响错误类、不改变是否拒绝。`parseSegment` 把 `segment` 传给 parser 的监听器。
- 新增 FE 测试(`SparkVersion42ParserTest#testEmptyInPredicateUsesTheVersionErrorClass`):`select null in ()`、`select 1 in ()` 各跑 3.5/4.2,`enable_dialect_downgrade` true/false 都断言含对应类;非降级路径(纯方言错误)再断言不含另一版本的类。
- 未跑 maven/单测、未 commit/push、未部署、未改 allowlist。

## 22:31 绿(未编译):ansi=true 门禁 4 条差异处理(to_date/to_timestamp 错误类已改;除零与 CAST 确认在 FE)
- 进度:99%,当前步骤:harness `ansi=true` 剩余差异
- 红/绿:绿(改动清晰、未编译、未跑单测);BE 源码 + BE gtest 断言改动
- 已读 notes 到:N14
- 1) `ansi_an_48` `select 1.0 / 0`、`ansi_err_09` `select 1.5 / 0`:
  - BE 侧无需改。`spark_divide` 只有 DOUBLE 重载(`functions.py:1736`),DECIMAL `/` 走原生除法 + `spark_decimal_div_check`;两者 ANSI 除零都已报 `[DIVIDE_BY_ZERO] Division by zero`,LEGACY NULL。
  - 实测(只读 SQL):`d/0`、`cast(d as double)/0`、`1e0/0`、`cast(1 as double)/0` 全部 `[DIVIDE_BY_ZERO] Division by zero: BE:10128`;`SELECT 1.0/cast(0 as decimal(1,0))` ANSI 报 DIVIDE_BY_ZERO、LEGACY 回 NULL(即 FE 不折叠时 DECIMAL check 行为正确)。
  - 根因在 FE 常量折叠:`EXPLAIN SELECT 1.0/0` 输出 `EXECUTE IN FE` + `<slot 2> : NULL`,计划里连 `spark_decimal_div_check` 都没有;对照 `EXPLAIN SELECT 1.0/cast(0 as decimal(1,0))` 保留 `spark_decimal_div_check(...)`。需 FE 在 ANSI 下折叠 DECIMAL 除法时报 DIVIDE_BY_ZERO,或不折叠交给 BE。
- 2) `ansi_an_57/58`(带格式串 `to_date`/`to_timestamp`):已改 BE。
  - `be/src/exprs/spark_date_functions.cpp`:`SparkDateFunctions::to_date`/`to_timestamp` 的 ANSI 解析失败从 `spark_date_cast_error` 改为 `spark_unparseable_timestamp_error`(即 `[CANNOT_PARSE_TIMESTAMP] Unparseable date: "<v>"`,与 Spark 原文一致);删除不再使用的 `spark_date_cast_error` 匿名命名空间 helper(否则 unused-function 告警)。
  - 单参 `to_date(s)`/`to_timestamp(s)` 不走这两个函数(走 `spark_string_functions.cpp` 的 `malformed_error`,`[CAST_INVALID_INPUT]`),按 §1.10 未改。
  - BE gtest:`be/test/exprs/spark_ansi_functions_test.cpp` 的 `SparkAnsiDateTest.toDateAndToTimestamp` 两处断言 `CAST_INVALID_INPUT` → `CANNOT_PARSE_TIMESTAMP`;单参 `string_to_date/string_to_timestamp` 的 `CAST_INVALID_INPUT` 断言(同文件 644-670 行)保持不变。
  - `/tmp/t3-contract.md` 同步:§2 的 400014/400015 行、§3 的 `spark_to_date/to_timestamp` 行改为 CANNOT_PARSE_TIMESTAMP(注明单参仍 CAST_INVALID_INPUT)。
- 3) `ansi_err_17/18` `cast('a' as int)`、`cast('1.5' as int)`:BE 侧确认正确。`spark_string_to_int_ansi` → `cast_string_to_integral<int32_t>(..., raise_on_failure=true, "INT")` → `ansi_cast_error` 产出 `[CAST_INVALID_INPUT] The value '<v>' of the type "STRING" cannot be cast to "INT" because it is malformed`;harness 里 SR 的报错是 FE 分析期消息(`Spark ANSI mode: invalid value ... for CAST AS int(11)`),由 FE 路由修复负责。
- 4) `spark_divide` 的 DECIMAL 分支:不存在(按 §4 设计 DECIMAL 不新增 `spark_divide(DECIMAL)`);DECIMAL 除零由 `spark_decimal_div_check` 负责,且该 check 先判 `right == 0` 再看结果是否 NULL,所以即使原生除法把该行置 NULL,ANSI 仍会报错(上条实测已证)。
- 范围外记录:`ansi_err_12` `select 5 % 0`、`ansi_err_13` `select pmod(5, 0)`:Spark 类为 `DIVIDE_BY_ZERO`,SR 为 `REMAINDER_BY_ZERO`(施工说明 §1 规定 REMAINDER_BY_ZERO,若要与 Spark 对齐需协调者定夺,本批未改)。
- 未编译、未 commit/push、未部署、未改 FE/allowlist。
- 需要决定:无
- 已读 notes 到:N14

## 22:57 红证据(本轮 FE:ansi=true 9 条门禁 + 4.2 空 IN 只换类)
- 进度:100%,当前步骤:按 N15 补红后停下,等协调者统一做最终 clean 全量
- 红/绿:红(单测原文 + harness 修复前原文);源码已恢复为正式实现
- 已读 notes 到:N15

### 1) 单测红(已低成本复现并恢复)
- 手法:临时把 `SparkParser.java` 第 210 行的类选择改回 `String errorClass = PARSE_SYNTAX_ERROR; // TEMPORARY RED EVIDENCE run`(备份 `/tmp/SparkParser.java.bak`),只跑 `SparkVersion42ParserTest#testEmptyInPredicateUsesTheVersionErrorClass`。
- 运行:docker `starrocks/dev-env-ubuntu:latest`,容器内 root(容器 uid 1026 时 `fe-*/target` 目录属 root 会 \"Unable to create output stream ... checkstyle-result.xml (Permission denied)\"),命令 `cd fe && mvn -B -o -pl fe-core -am test -Dtest=SparkVersion42ParserTest#testEmptyInPredicateUsesTheVersionErrorClass -DfailIfNoTests=false -Dsurefire.failIfNoSpecifiedTests=false`,日志 `/tmp/red-42in.log`。
- 失败原文(`/tmp/red-42in.log` 659-662 行):
  ```
  [ERROR] com.starrocks.connector.parser.spark.SparkVersion42ParserTest.testEmptyInPredicateUsesTheVersionErrorClass -- Time elapsed: 2.886 s <<< FAILURE!
  org.opentest4j.AssertionFailedError: select null in () v4.2 downgrade=false: Getting syntax error at line 1, column 15. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near '(' (mismatched input '(' expecting {<EOF>, ';'}). ==> expected: <true> but was: <false>
      at com.starrocks.connector.parser.spark.SparkVersion42ParserTest.assertSyntaxErrorClass(SparkVersion42ParserTest.java:204)
      at com.starrocks.connector.parser.spark.SparkVersion42ParserTest.testEmptyInPredicateUsesTheVersionErrorClass(SparkVersion42ParserTest.java:195)
  ```
  即 4.2 少了 `[INVALID_SQL_SYNTAX]` 前缀,正是本条测试要锁的行为。
- 恢复:`cp /tmp/SparkParser.java.bak .../SparkParser.java` 后 `diff` 空(输出 `RESTORED-IDENTICAL`),`grep TEMPORARY` 无命中;源码已回到 `SparkSemantics.current().isV42() && hasEmptyInPredicate(statement) ? INVALID_SQL_SYNTAX : PARSE_SYNTAX_ERROR`。
- 顺带得到的有效性:这次走到了 fe-core 的 validate→compile→testCompile→test 全阶段,fe-core checkstyle 通过(`/tmp/red-42in.log` 280 行起,无违规),main 4603 个源文件与 test 2069 个源文件全部编译通过——本轮新增/改写的 FE 主代码与 7 个测试文件已在编译与 checkstyle 层面验证(其余 6 个测试类的方法未执行)。
- 注意:`/workspace` 的 `fe/fe-core/target` 里现在留的是红代码产物(classes/surefire-reports),最终全量请从 `clean` 起跑。

### 2) 行为红(修复前 harness 原文,引用既有日志)
- 理由:另外 8 条都要换行为路径(ANSI cast 路由、常量 DECIMAL 除法不折叠、`size(null)`、LIKE 整数、`sum/avg` 字符串参数、IN 惰性、split_part 错误类),临时还原这些改动再全量编译的成本远高于引用修复前已实测的 SR 失败原文;下面的原文就是修复前 SR 的输出,和本轮新增/改写的断言一一对应。
- `ansi_an_07`(`/tmp/b3-h3-35t.log` 71-72 行、`/tmp/b3-h3-42t.log` 71-72 行):`{"spark_rows": [["int", "1"]], "sr_error": "ERROR 1064 ... Spark ANSI mode: invalid value 'x' for CAST AS int(11)."}` → 现由 `SparkAnsiArithmeticRewriteTest#testAnsiInvalidCastInAnUnreachedBranchDoesNotRaiseAtAnalysis` 锁定(分析期不再抛)。
- `ansi_an_19`(35t:73-74、42t:73-74):`{"spark_rows": [["true"]], "sr_error": "... [CAST_INVALID_INPUT] The value 'a' ... BIGINT ... backend [id=10128]"}` → 现由 `SparkTypeCoercionAnalyzerTest#testAnsiInEvaluatesTheListLazily` 锁定(IN → CASE + OR 惰性求值)。
- `ansi_an_32`(35t:75-76、42t:75-76):`{"spark_error": "[CAST_INVALID_INPUT] ... 'x' ... DOUBLE ...", "sr_rows": [[null]]}` → 现由 `SparkAnsiArithmeticRewriteTest#testAnsiStringAggregateArgumentIsTheSparkCast` 锁定。
- `ansi_an_35/36`、`ansi_err_17/18`(35t:79-82/109-112、42t:79-82/105-108):`spark_error_class: "CAST_INVALID_INPUT", sr_error_class: null ... Detail message: Spark ANSI mode: invalid value '1.5'/'abc'/'a' for CAST AS int(11).` → 现由 `SparkParserTest#testConstantStringCastAnsi`(`assertCastRouted`)与 `SparkAnsiArithmeticRewriteTest#testAnsiInvalidStringConstantCastIsDeferredToTheBackend` 锁定(改为 `spark_string_to_*_ansi` 路由)。
- `ansi_an_48`/`ansi_err_09`(35t:83-84/103-104、42t:83-84/99-100):`{"spark_error": "[DIVIDE_BY_ZERO] Division by zero ...", "sr_rows": [[null]]}` → 现由 `SparkAnsiLazyEvaluationTest#testConstantDecimalDivisionByZeroReachesTheBackend` 锁定(计划里必须保留 `spark_decimal_div_check`)。
- `ansi_an_54`/`ansi_err_35`(35t:85-86/113-114、42t:85-86/109-110):`{"spark_rows": [[null]], "sr_error": "... size() needs an array or a map, got NULL."}` → 现由 `SparkFunctionTest`(`size(null)` ANSI 段,断言计划不含 `ifnull`)锁定。
- `ansi_an_71`(35t:95-96、42t:95-96):`spark_error_class: "INVALID_INDEX_OF_ZERO", sr_error_class: "UNRESOLVED_ROUTINE" ... split_part with the part number 0 is an error in Spark.` → 现由 `SparkFunctionSemanticsTest`(`[INVALID_INDEX_OF_ZERO]`)锁定。
- `ansi_an_74`(35t:101-102、42t:101-102):`{"spark_rows": [["false"]], "sr_error": "... right operand of LIKE must be of type STRING: 'abc' LIKE 1."}` → 现由 `SparkTypeCoercionAnalyzerTest#testLikeOperandsAreImplicitlyCastToString` 锁定。
- 4.2 空 IN 的 harness 侧同类红:`ansi_err_44/45`(`/tmp/b3-h3-42t.log` 113-116 行):`spark_error_class: "INVALID_SQL_SYNTAX", sr_error_class: "PARSE_SYNTAX_ERROR" ... Spark parser parse sql error: ... [PARSE_SYNTAX_ERROR] Syntax error at or near '(' ...`,与上面单测红同因。

### 3) 本轮改动清单(供 clean 全量核对)
- 主代码:`SparkParser.java`(4.2 空 IN 类)、`SparkExprBuilder.java`(ANSI 非法字符串常量 cast 保留 marker `spark_cast_<type>_source`;LIKE/RLIKE/IN 用 `setDialectContext(semantics)`)、`SparkFunctionRewriter.java`(IN → 惰性 CASE/OR、`likeOperand`、`size(null)` → coalesce、`sum/avg` 字符串参数转 DOUBLE)、`SparkRaisingFunctions.java`(新增 `containsRaisingFunction`)、`ExpressionAnalyzer.java`(IN 重写钩子 + LIKE 操作数强转)、`SparkStringFunctions.java`(`INVALID_INDEX_OF_ZERO`)、`FunctionSet.java`(`SPARK_DECIMAL_CHECK/SPARK_DECIMAL_DIV_CHECK` 加入 `notAlwaysNullResultWithNullParamFunctions`)。
- 测试:`SparkParserTest`、`SparkTypeCoercionAnalyzerTest`、`SparkAnsiArithmeticRewriteTest`、`SparkAnsiLazyEvaluationTest`、`SparkFunctionTest`、`SparkFunctionSemanticsTest`、`SparkVersion42ParserTest`(未改,被打红的目标)。
- 未做:未 commit/push、未部署、未改 allowlist、未改 be/gensrc/docs;其余 6 个测试类的用例留给协调者 clean 全量。
- 范围内确认:`x IN ()` 仍然拒绝、只换 4.2 的类前缀;ILIKE 走 `like(lower(a), lower(b))` 复用 LIKE 强转,未单列断言。
- 需要决定:无新增。`ansi_err_12/13` 的 `phase2-T3:` 前缀属 allowlist 负责人(N15 已定)。

## 22:58 红(按 N15 要求的有效红):to_date/to_timestamp 错误类
- 进度:99%,当前步骤:最终绿跑之前补 `spark_date_functions` 改动的红证据
- 红/绿:红(已重编该 TU + 链接,跑指定单测;失败原文如下)
- 已读 notes 到:N15
- 做法:临时把 `be/src/exprs/spark_date_functions.cpp` 的 `to_date`/`to_timestamp` ANSI 解析失败改回 `spark_date_cast_error`(即 `[CAST_INVALID_INPUT]`),保留新断言(`CANNOT_PARSE_TIMESTAMP`),在容器 `sr-port41-ut` 里 `cmake --build be/ut_build_Release --target starrocks_test`(日志 `/tmp/b3-n15-be-red-build.log`,BUILD SUCCESS),再跑
  `./starrocks_test --gtest_filter="SparkAnsiDateTest.toDateAndToTimestamp"`(日志 `/tmp/b3-n15-be-red-gtest.log`,exit=1)。
- 失败原文:
```
[ RUN      ] SparkAnsiDateTest.toDateAndToTimestamp
/workspace/be/test/exprs/spark_ansi_functions_test.cpp:141: Failure
Expected equality of these values:
  0u
    Which is: 0
  message.find("[" + error_class + "]")
    Which is: 18446744073709551615
[CAST_INVALID_INPUT] The value '2026-13-01' of the type "STRING" cannot be cast to "DATE" because it is malformed
/workspace/be/test/exprs/spark_ansi_functions_test.cpp:141: Failure
Expected equality of these values:
  0u
    Which is: 0
  message.find("[" + error_class + "]")
    Which is: 18446744073709551615
[CAST_INVALID_INPUT] The value 'x' of the type "STRING" cannot be cast to "TIMESTAMP" because it is malformed
[  FAILED  ] SparkAnsiDateTest.toDateAndToTimestamp (0 ms)
[==========] 1 test from 1 test suite ran. (0 ms total)
[  PASSED  ] 0 tests.
[  FAILED  ] 1 test, listed below:
[  FAILED  ] SparkAnsiDateTest.toDateAndToTimestamp
```
- 恢复:`cp /tmp/spark_date_functions.cpp.green` 回原文件(sha256 `3e2baf77d7d05d20b12b0e548e4a158354459186a3c5f73bcd01013588404a1e`,与改动前一致),`spark_date_cast_error` 已删除、三处调用均为 `spark_unparseable_timestamp_error`;正在重编(`/tmp/b3-n15-be-green-build.log`),随后跑 `--gtest_filter="SparkAnsi*:SparkSelectiveEval*"` 作为最终绿证。
- 另:N15 要求把 allowlist 中 `ansi_err_12/13` 4 行的前缀改成 `phase2-T3:`;`tools/spark-compat/diff/allowlist.csv` 不在我的可改范围,请协调者或允许改 allowlist 的代理处理。
- 未 commit/push、未部署、未改 FE。
- 需要决定:无
- 已读 notes 到:N15

## 23:02 绿:BE 最终 gtest(SparkAnsi*:SparkSelectiveEval*)
- 进度:99%,当前步骤:按 N15 重做 BE 最终绿证(本批 BE 侧)
- 红/绿:绿(已重编 + 链接,实跑)
- 已读 notes 到:N15
- 构建:恢复 `spark_date_functions.cpp` 后 `cmake --build be/ut_build_Release --target starrocks_test -j16`,日志 `/tmp/b3-n15-be-green-build.log`,`build_exit=0`,二进制 `be/ut_build_Release/test/starrocks_test`(23:01,613876016 字节)。
- 结果:`./starrocks_test --gtest_filter="SparkAnsi*:SparkSelectiveEval*"` → `[==========] 89 tests from 8 test suites ran.` / `[  PASSED  ] 89 tests.`,exit=0,日志 `/tmp/b3-n15-be-green-gtest.log`。
- 源码终态:`spark_date_functions.cpp` sha256 `3e2baf77d7d05d20b12b0e548e4a158354459186a3c5f73bcd01013588404a1e`(与红前一致),`spark_date_cast_error` 已不存在,`to_date`/`to_timestamp`/`unix_timestamp` 三处均为 `spark_unparseable_timestamp_error`;测试文件 sha256 `bf9586c182b9cfb94082d3a92bfe538666ec2022665e09243122425e8c428260`(断言为 CANNOT_PARSE_TIMESTAMP)。
- 待协调者:FE clean 全量、重部署、四组 harness 按 N15 重做;allowlist `ansi_err_12/13` 前缀改 `phase2-T3:` 不在我的可改范围。
- 需要决定:无
- 已读 notes 到:N15

## 23:02 红/绿证据补齐(N15);最终 clean 全量重跑
- 进度:98%,当前步骤:N15 要求的最终验收
- 做了:
  - N15 已读:`ansi_err_12/13` 的 4 行前缀已从 `pre-existing` 改为 `phase2-T3:`(allowlist 647 行,`test_allowlist` OK);带格式串 to_date/to_timestamp 的 `CANNOT_PARSE_TIMESTAMP` 获认可;22:18 绿证作废。
  - BE 红证据:临时把 `to_date`/`to_timestamp` 的 ANSI 解析失败改回 `[CAST_INVALID_INPUT]`,重编后 `SparkAnsiDateTest.toDateAndToTimestamp` 失败(日志 `/tmp/b3-n15-be-red-build.log`、`/tmp/b3-n15-be-red-gtest.log`),随后从备份恢复(sha256 与红前一致),重编并跑 `SparkAnsi*:SparkSelectiveEval*` **89/89**(`/tmp/b3-n15-be-green-gtest.log`)。
  - FE 红证据:临时把 4.2 空 IN 类改回 `PARSE_SYNTAX_ERROR`,`SparkVersion42ParserTest#testEmptyInPredicateUsesTheVersionErrorClass` 失败(`/tmp/red-42in.log`),恢复后 diff 一致;另外 8 条引用修复前 harness 原文(`/tmp/b3-h3-35t.log`、`/tmp/b3-h3-42t.log`)作为行为红,与新增断言一一对应。
  - 现在:FE 最终 clean 全量 + 默认方言回归正在跑(`/tmp/b3-fe-final2-full.log`)。
- 下一步:FE 绿 → 重建 BE 部署制品(含日期类修复) → FE 打包 → 部署 FE+BE → 四组 harness。
- 需要决定:无
- 已读 notes 到:N15

## 00:03 进行中(harness 最终收敛:ansi=true)
- 进度:99%,当前步骤:harness 最终收敛
- 做了:
  - 最终制品部署后:`ansi=false` 3.5/4.2 只剩 `ansi_an_71/74` 的 stale 行,已删除(8 行);`ansi=true` 的 `ansi_short_circuit` 两版 PASS,`ansi_errors` 3.5 PASS(`ansi_err_50` 按 N4 登记 `pre-existing`)。
  - `ansi=true` 其余差异:先按 ansi=false 的同一原因镜像登记已知缺口(573 行),再按 `run.default_side` 修正 side/期望值(77 行);剩余 10 个探针(pmod 字符串、timestamp/date→int、BIGINT 移位数)按 Spark ANSI 的 `CAST_OVERFLOW`/`DATATYPE_MISMATCH` 登记为 `phase2-later`(40 行)。
  - schema 检查:`schema_pmod_string` 值侧差异在 spark、schema 侧需单独登记;给 `run.py` 增加 `side=schema` 的 schema-only 条目(值探针 stale 检查跳过它,schema 检查优先匹配它),4 行条目改为 `side=schema`。
  - allowlist 现 1270 行(含 ansi=true 维度),`test_allowlist` 35 OK。
- 现在:最后一轮 3.5/4.2 `ansi=true` 确认(`/tmp/b3-h10-35t.log`、`/tmp/b3-h10-42t.log`)。
- 下一步:PASS 后做性能复测(1e8 行 5 组)、故障注入(`may_raise_error()` 恒 false)、三个提交与合并汇报。
- 需要决定:无
- 已读 notes 到:N15

## 00:11 进行中(harness 最终四组复跑)
- 进度:99%,当前步骤:四组 harness 最终确认
- 做了:
  - 修 `run.py` 三个 harness 侧问题(工具变更,进 [Tool] 提交):
    1. schema-only 差异改用 `side=schema` 条目,值探针的 stale 检查跳过它,schema 检查优先匹配它;
    2. schema 匹配的 `allowlist_matches` 调用补上 `ansi` 参数(原来漏传,导致 ansi=true 的 schema 行永远匹配不到);
    3. `normalize_error` 把 Spark 分析错误里的表达式 id(`#1234`)归一为 `#N`——同一错误在不同会话文本不同,否则每次运行都 drift。
  - `math` 组验证 PASS(schema allowlisted、值差异 allowlisted)。
  - 现在:四组全量最终复跑(`/tmp/b3-h11-*`)。
- 下一步:PASS 后做性能复测、故障注入、三个提交与合并汇报。
- 需要决定:无
- 已读 notes 到:N15

## 00:19 绿(harness 四组全部 PASS)
- 进度:99%,当前步骤:性能与故障注入
- 做了:四组 harness 最终结果:**3.5 ansi=false PASS、4.2 ansi=false PASS、3.5 ansi=true PASS、4.2 ansi=true PASS**(日志 `/tmp/b3-h11-{35,42}{false,true}.log`)。三个门禁组 `ansi_coercion`/`ansi_errors`/`ansi_short_circuit` 在两版、两 policy 下均 PASS;其余组的剩余差异全部是已登记的 `pre-existing`/`phase2-later`/`phase2-T3` 条目。
- 现在:在最终部署上复测性能(1e8 行,5 组,预热 3 + 11 次中位数)。
- 下一步:故障注入(临时让 `may_raise_error()` 恒 false,跑 BE 短路用例与 `ansi_short_circuit` 探针,再恢复/重部署)→ 三个提交 → 合并汇报。
- 需要决定:无
- 已读 notes 到:N15

## 00:21 停(性能门禁失败:Spark 方言 sum 退化约 11 倍)
- 进度:99%,当前步骤:性能对比失败,等待需求负责人决定
- 做了:harness 四组全部 PASS 后,在最终部署上复测性能(1e8 行,预热 3 + 11 次中位数),结果与 N2 基线对比:
  | 查询 | 改动前基线 | 现在 | 变化 |
  |---|---|---|---|
  | `sum(a+b)` | 141ms | 1017ms | +621% |
  | `sum(a)`(对照) | 96ms | 877ms | +813% |
  | `case when a>0 then a+1 else a-1 end` | 121ms | 982ms | +711% |
  | `a>0 and b<5` | 70ms | 66ms | -6%(正常) |
  | 含报错函数 CASE(仅记录) | 132ms | 1053ms | — |
  进一步隔离:同一 `sum(a)` 在**默认方言 78ms**、Spark 方言 **888ms**;`count(*)` 22 vs 19ms、`max(a)` 38 vs 22ms,说明慢在 Spark 方言的 `sum` 聚合(新的整数版 `spark_sum`)本身,不是扫描或解析。
- 施工说明 §5.4 要求退化超过 5% 停下回报,故**暂停在此**,不等同于完成。已派 BE 代理排查:是否缺 `update_batch`、`eval_mode` 是否逐行读取、累加器是否走慢路径,并要求给出修复前后 1e8 行对比。
- 需要决定:是否接受该性能退化(不建议);若不接受,等 BE 修复后重跑性能与 harness。
- 已读 notes 到:N15

## 00:25 红(性能门禁):spark_sum 整数聚合 1e8 行慢 11 倍——根因与修复方案(未编译)
- 进度:99%,当前步骤:性能门禁失败排查(§5.4)
- 红/绿:红(线上最终部署实测);修复代码已改,未编译、未部署
- 已读 notes 到:N15
- 实测(现在部署的制品,1e8 行 `spark_t3_perf.big`,Spark 方言 LEGACY,预热 3 + 11 次中位数):
  - `sum(a)` 中位数 **877ms**(N2 基线 96ms);逐次 850/703/948/900/913/857/820/923/883/798/877,结果 49999950000000;原始记录 `/tmp/b3p-before-sum_a.txt`
  - `sum(a+b)` 中位数 **1006ms**(N2 基线 141ms);逐次 1067/1037/933/1024/938/969/960/996/1040/1037/1006;原始记录 `/tmp/b3p-before-sum_ab.txt`
  - 脚本 `/tmp/b3-perf-sum.sh`(与协调者 §5.4 方法一致:同法测 after)
- 根因(读代码 + EXPLAIN 确认,不是扫描/方言解析):
  1. 整数 `spark_sum` 走 `add_aggregate_mapping_variadic`(2 个参数:值 + 常量 eval_mode),运行时包在 `NullableAggregateFunctionVariadic` 里。该 wrapper 的 `update_batch_single_state`(无 GROUP BY 的唯一热路径,`Aggregator::compute_single_agg_state`)是**逐行**循环调用自己的 `update()`:每行都做 `only_null()`/`is_nullable()`/`is_null(row)` 虚调用、NullableColumn down_cast、再虚调用嵌套 `update`(又一次 down_cast + `mode < 0` 分支 + int128 累加 + `count++`)。约 30 cycles/行,对应 877ms/1e8 行。
  2. `SparkIntegerSumAggregateFunction` 只实现了逐行 `update`/`retract`,**没有** `update_batch_single_state`(原生 `SumAggregateFunction` 有:取 `immutable_data().data()` 指针做紧凑循环,`sum += data[i]`)。
  3. `eval_mode` 本身不是逐行读列(每个 state 只在第一行读一次),不是主因;int128 累加也不是主因(紧凑循环里 1 add/行)。
- 修复(只改 BE,未编译):
  1. `be/src/exprs/agg/nullable_aggregate.h`:`NullableAggregateFunctionVariadic::update_batch_single_state` / `update_batch_single_state_with_frame` 增加快路径——每个 chunk 只构建一次 data_columns;若本 chunk 任一参数无 NULL,直接调用嵌套函数的 batch 接口;含 NULL 的 chunk 退回原逐行路径(语义不变)。与 `NullableAggregateFunctionUnary` 已有的 fast pass 同构。
  2. `be/src/exprs/agg/spark_integer_sum.h`:新增 `update_batch_single_state`(与原生 sum 相同的裸指针紧凑循环,int128 精确累加,`count += chunk_size`,mode 每批读一次)和紧凑版 `update_batch_single_state_with_frame`。
  3. `be/src/exprs/agg/spark_sum.h`(DECIMAL)同样补两个 batch 实现(逐行 `spark_sum_accumulate`,溢出检查语义不变),避免 DECIMAL sum 仍走逐行。
  4. 所有新 batch 里读 `columns[1]` 前判 `ctx->get_num_args() > 1`,兼容只传一个参数的单测路径。
- 预期:`sum(a)` 回落到接近原生(目标 ≤ 101ms,即 96ms 基线 +5%);`sum(a+b)` 回落到 ~141ms 量级(聚合开销消失,只剩表达式求值)。
- **需要决定**:是否按此方案继续(编译 BE → 协调者重部署 → 我跑 after 11 次中位数)。按现有约束我不自行部署;after 数据必须在部署了本修复的 BE 上测。
- 未编译、未 commit/push、未部署、未改 FE/allowlist。
- 已读 notes 到:N15

## 00:26 红→修(性能根因已定位并修复,待编译部署复测)
- 进度:99%,当前步骤:性能修复
- 做了:BE 代理定位根因:整数 `spark_sum` 带常量 `eval_mode` 被注册为 variadic,包在 `NullableAggregateFunctionVariadic` 里;无 GROUP BY 的热路径 `update_batch_single_state` 在该 wrapper 中是**逐行**循环(每行多次虚调用/down_cast/分支),而 `SparkIntegerSumAggregateFunction` 没有 batch 实现。已修:
  - `nullable_aggregate.h` 的 variadic wrapper 增加 chunk 级快路径(无 NULL 时直接调嵌套 batch);
  - `spark_integer_sum.h` 新增 `update_batch_single_state` 与紧凑 frame 版(裸指针、int128、每批读一次 mode);
  - `spark_sum.h`(DECIMAL)同样补 batch 实现。
  修复前复测:`sum(a)` 877ms、`sum(a+b)` 1006ms(基线 96/141ms),逐次数据在 `/tmp/b3p-before-*.txt`。
- 未改:`spark_avg` 的 variadic 分组路径仍逐行(本批门禁探针不含 GROUP BY,记录为后续项)。
- 现在:重编 BE UT 并跑 `SparkAnsi*:SparkSelectiveEval*`(`/tmp/b3-be-green7.log`)。
- 下一步:绿后重建部署制品 → 重部署 → 复测 5 组性能(目标 ≤基线 +5%)→ 四组 harness 复跑 → 故障注入 → 提交与汇报。
- 需要决定:无
- 已读 notes 到:N15

## 01:09 性能复测(部分达标,算术路径仍超)
- 进度:99%,当前步骤:性能第二轮修复
- 做了:整数 sum 的 variadic 逐行问题修复后重新部署并复测(1e8 行,11 次中位数):
  | 查询 | 基线 | 修复前 | 现在 | 判定 |
  |---|---|---|---|---|
  | `sum(a)` | 96ms | 877ms | **96ms** | 达标 |
  | `sum(a+b)` | 141ms | 1006ms | **246ms** | 仍 +74% |
  | `case when a>0 then a+1 else a-1 end` | 121ms | 982ms | **264ms** | 仍 +118% |
  | `a>0 and b<5` | 70ms | 66ms | **57ms** | 达标 |
  | 含报错函数 CASE | 132ms | 1053ms | **269ms** | 仅记录 |
  默认方言同查询 `sum(a+b)` 为 118–155ms,说明剩余差距来自 `spark_add/subtract` 的逐行 int128+分支实现。已让 BE 代理为 LEGACY 且无 NULL 列加快速路径(裸数据、无符号回绕、预分配列),目标回到基线 +5% 内(`sum(a+b)` ≤148ms、CASE ≤127ms)。
- BE 部署状态:新 `starrocks_be` sha256 `78a99c6e…`,PID 2025839 启动于 01:08:43;`show backends` LastStartTime 01:08:46。
- 下一步:快速路径落地后重编、重部署、复测;达标后复跑四组 harness,再做故障注入。
- 需要决定:若快速路径仍达不到 +5%,按 §5.4 停下上报。
- 已读 notes 到:N18

## 01:18 修(算术 LEGACY 快路径 + 按 N19 拆分 Spark 专用包装器;未编译)
- 进度:99%,当前步骤:性能第二轮修复(算术快路径)+ N19 整改
- 红/绿:本轮**只改代码、未编译**(协调者 01:09 后要求"改完只说明改法,不编译");红/绿证据待协调者重编后补。
- 做了(1)算术 LEGACY 快路径,`be/src/exprs/spark_math_functions.cpp`:
  1. `binary_integral_arithmetic` / `unary_integral_arithmetic` 在 `mode == LEGACY` 时,若两侧列都取到"无 NULL 的裸数据或常量标量"(`FastIntegralArg`,常量列取 `get(0)` 标量,NullableColumn 仅当 `has_null()==false` 才取内层数据列),直接预分配结果列、逐个写元素,不再走 `ColumnViewer`/int128/逐行分支/`ColumnBuilder::append`。
  2. 回绕用无符号算术(`wrap_unsigned_t`:窄类型先提升到 uint32,避免 8/16 位经 int 提升后的乘法溢出),结果按低位截断,等价于 Java 的窄化回绕;ANSI/TRY 与含 NULL 的 chunk 保持原逐行路径(报错/置 NULL 语义不变)。
  3. 结果列用 `resize_uninitialized`,避免预分配时的清零写;算术在模板参数上分派,常量/列四种组合各自一个无分支循环。
  4. 用独立小程序(不依赖项目头文件)对 8/16/32/64 位各 200 万随机值(含 MIN/MAX 边界)与"int128 计算 + 低位截断"的参考实现逐值比对:0 处不一致;`int8 100+100 = -56`、`int16 30000*30000 = -5888`、`abs(int8 min) = -128` 与参考一致。
- 做了(2)按 N19 整改包装器(取消原生 `nullable_aggregate.h` 里的快路径):
  1. `git checkout` 还原 `be/src/exprs/agg/nullable_aggregate.h` 的全部快路径,原生执行路径恢复原样;仅移除 `NullableAggregateFunctionVariadic` 的 `final`(让 Spark 侧可继承),不改任何方法体。
  2. 新增 `be/src/exprs/agg/spark_nullable_aggregate.h`:`SparkNullableAggregateFunctionVariadic` 继承原生包装器,只重写 `update_batch`、`update_batch_selectively`、`update_batch_single_state`、`update_batch_single_state_with_frame`;chunk 内无 NULL 时把 data_columns 交给嵌套 Spark 聚合的 batch 入口,含 NULL 时原样退回被继承的逐行路径。分组路径(`update_batch`)只把空值检查从逐行提到每 chunk 一次,行内仍调嵌套 `update`,与原生同阶。
  3. `aggregate_factory.hpp` 增加 `MakeSparkNullableAggregateFunctionVariadic`,`aggregate_resolver.hpp` 增加 `add_aggregate_mapping_spark_variadic`(结构与原生 `..._variadic` 相同,含 window 版本)。
  4. `aggregate_resolver_others.cpp` 三处注册(`spark_avg` DECIMAL、`spark_sum` DECIMAL、`spark_sum` 整数)改用 Spark 专用注册;原生 variadic 聚合的注册与路径不变。
  5. `spark_integer_sum.h` / `spark_sum.h` / `spark_avg.h`:逐行 `do_update` 里读 `columns[1]` 前补 `ctx->get_num_args() > 1`(与 batch 版一致,避免单参数调用越界读)。
- 预期:`sum(a+b)` 只剩扫描 + 一次无分支算术,目标 ≤148ms;CASE 目标 ≤127ms;`sum(a)` 应维持 96ms。
- **需要决定**:N19 写"不要改原生的 `nullable_aggregate.h`",而 N19 首选方案是"继承原生包装器";该模板原来带 `final`,继承的前提是去掉这个关键字。本轮只删了 `final` 并加了注释,方法体/执行路径零改动。若要求该文件零 diff,替代方案是把整个 variadic 包装器(~250 行,含序列化/合并)复制进 Spark 头文件,请确认取哪种。
- **需要决定**:N19 要求新测 `select k, sum(a) ... group by k` / `avg(a) group by k`(1000 组)的 +5% 门禁;本轮的 Spark 包装器已覆盖分组 `update_batch`,但整数 `spark_avg` 的嵌套逐行累加未改,达标与否必须重部署后实测。若仍 >+5%,按 §5.4 停下上报。
- 未编译、未 commit/push、未部署、未改 FE/docs/handbook 正文/allowlist。
- 已读 notes 到:N20

## 01:19 需要决定→继续修(N19–N21;性能基线已按默认方言重测)
- 进度:99%,当前步骤:性能第三轮修复
- 做了:
  - 已读 N19–N21。N19 不接受退化,要求:不改原生 `nullable_aggregate.h`,改 Spark 专用包装器(可继承)或把 eval_mode 拆进函数名;性能补 `group by` 的 sum/avg;N21 追加:ANSI 模式也要快速路径(`__builtin_*_overflow`)、可空列也要覆盖(NULL 位图透传),7 组查询 × LEGACY/ANSI,门槛相对默认方言 ≤+5%。
  - BE 代理已按 N19 改为 `SparkNullableAggregateFunctionVariadic`(Spark 头文件,继承原生包装器,只重写 batch 入口),原生 `nullable_aggregate.h` 恢复原样(仅去掉 `final` 以允许继承,方法体零改动);`spark_add/subtract/...` 的 LEGACY 无 NULL 快速路径已实现(无符号回绕、预分配列),ANSI 与可空列的快速路径、以及分组 avg 的处理按 N21 继续。
  - **默认方言 7 组基线**(1e8 行,预热 3 + 11 次中位数,原始 `/tmp/b3base-*.txt`):`sum(a+b)` 139、`sum(a)` 82、CASE 104、`a>0 and b<5` 49、含报错 CASE 100、`group by k sum(a)` 271、`group by k avg(a)` 249 ms。门槛为 ≤ +5%(146/86/109/51/105/285/261)。
  - 当前线上 01:08 的 BE 仍含原生 `nullable_aggregate.h` 改动,**不能作为最终制品**;下一轮重编会替换。
- 下一步:BE 代理完成 ANSI+可空列快速路径与分组 avg 后,重编 → 重部署 → 7 组 × LEGACY/ANSI 复测 → 四组 harness → 故障注入 → 写"完成"并等审查。
- 需要决定:原生 `nullable_aggregate.h` 仅去掉 `final` 是否可接受(已在进度/汇报说明理由)。
- 已读 notes 到:N21

## 01:26 修(N21 收敛:算术 ANSI/可空快速路径 + 分组路径核查;未编译)
- 进度:99%,当前步骤:性能第三轮修复(N21)代码收敛,等协调者统一重编
- 红/绿:**本轮只改代码、未编译**(协调者明确"先不要编译,给方案摘要");红/绿证据待重编后补。
- 已读 notes 到:N21
- 做了(1)`be/src/exprs/spark_math_functions.cpp` 按 N21 重写 `spark_add/subtract/multiply/negate/abs` 的批量路径(替换上一版只覆盖 LEGACY+无 NULL 的快路径):
  1. 参数解码 `IntegralArg`:常量列取 `get(0)` 标量;`NullableColumn` 即使有 NULL 也取内层数据列并保存 NULL 位图指针;普通数据列直接取 `immutable_data()`。**不再因为列可空就退回逐行**;只有嵌套 const/nullable 这类 SQL 不会产生的形状才走保留的兜底逐行(语义与旧实现逐行一致)。
  2. LEGACY:无符号回绕(`wrap_unsigned_t` 至少 uint32,避免 8/16 位经 int 提升后乘法溢出),常量/列四种组合各一个无分支循环;结果列 `resize_uninitialized` 后逐元素写入。
  3. ANSI/TRY:按 int64 的 `__builtin_add/sub/mul_overflow` 紧凑循环;窄类型(8/16/32 位)int64 不会溢出,只补一次范围比较;**循环内没有 int128、没有 mode/可空逐行判断**。`mode` 在循环外分派;报错/置 NULL 只在 `UNLIKELY(overflow)` 之后处理,且 NULL 行(位图已置位的行)不参与报错(与旧逐行语义一致)。ANSI 报 `ARITHMETIC_OVERFLOW`(TINYINT/SMALLINT 报 `BINARY_ARITHMETIC_OVERFLOW`)并带 `a + b caused overflow` 消息;TRY 置 NULL。
  4. 结果 NULL 列:两侧位图按位或(单侧直接 memcpy)一次生成,TRY 在无 NULL 时补一个全 0 位图;`only_null` 操作数直接返回全 NULL 列(不报错);空 chunk 返回空列。
  5. 旧逐行 int128 实现保留为兜底分支,含 ANSI/TRY/LEGACY 三种语义,便于与快路径对照。
- 做了(2)分组路径核查(N19/N21 第 3 条):
  - `SparkNullableAggregateFunctionVariadic::update_batch`(分组)已按 N19 重写:每个 chunk 只做一次空值检查与解包,行内仍调嵌套 `update`(与原生 nullable 包装器的分组实现同阶);`update_batch_single_state`/`_with_frame` 走嵌套聚合的紧凑批量循环。
  - **整数 `spark_avg` 在 BE 不存在**:FE 只把 DECIMAL 的 avg 改写为 `spark_avg`(`SparkFunctionDispositionTest` 有断言 "integer avg must not be rewritten")。只读 EXPLAIN 核对:`select a % 1000 as k, avg(a) from spark_t3_perf.big group by k` 在 Spark 方言下计划里就是原生 `avg`,与默认方言同一函数、同一执行路径,故分组 avg 两侧基线相同,**不需要 N19 方案 2**,也不需要改 FE。
  - 分组 `sum(a)` 走 Spark 包装器,行内比原生多一次 `mode < 0` 判断和一次 `count++`;分组基线 271ms / 门槛 285ms,是否达标必须重编后实测。
- 原生文件:已确认 `git diff be/src/exprs/agg/nullable_aggregate.h` 只有移除 `NullableAggregateFunctionVariadic` 的 `final` + 3 行注释,方法体/执行路径零改动(这是 N19 首选继承方案的唯一前置改动,已按协调者 01:16 的确认保留)。
- 未编译、未 commit/push、未部署、未改 FE/docs/handbook 正文/allowlist。
- 需要决定:分组 `sum(a)` 的 +5% 只有重编后能判定。若超 5%,允许我在 Spark 头文件里给嵌套聚合加"分组批量入口 + 小栈块(如 256 行)转换 state 指针"的优化,还是直接按 N19 方案 2 拆函数名(需要 FE 配合改注册名)?两者都在本轮范围外,先等实测。
- 另:worktree 根目录有个 32 字节的未跟踪文件 `BE`(内容 `---FE- sqlmode in query options`,11-09 产生),与本轮改动无关,提交前建议清掉。

## 02:10 性能复测第二轮(N21 修复后;仍有 6 项超门槛)
- 进度:99%,当前步骤:性能第三轮修复
- 做了:BE 新制品 `412c0f99…`(strip 后)已部署,PID 2611884 启动 02:09:06。7 组 × LEGACY/ANSI 实测(默认方言基线 139/82/104/49/100/271/249,门槛 +5%):
  | 查询 | 基线 | LEGACY | ANSI |
  |---|---|---|---|
  | `sum(a+b)` | 139 | 132 ✓ | **180 ✗** |
  | `sum(a)` | 82 | 87 ✓ | 88 ✓ |
  | CASE | 104 | 113 ✓ | **199 ✗** |
  | `a>0 and b<5` | 49 | **55 ✗** | **58 ✗** |
  | `group by k sum(a)` | 271 | **388 ✗** | **408 ✗** |
  | `group by k avg(a)` | 249 | **386 ✗** | **357 ✗** |
  | 含报错 CASE(仅记录) | 100 | 149 | 44(报错) |
- 根因判断:`group by` 两组的 `a % 1000` 走 `spark_remainder`(仍是逐行 int128/分支);ANSI 算术的 `__builtin_*_overflow` 逐行分支仍有 +30~80%;`and_pred` 可能是噪声或 `spark_sum` 包装器带谓词路径开销。
- 已要求 BE 代理:①`spark_remainder` 加同款批量快速路径;②ANSI 改成"紧凑循环算回绕 + 累加溢出标志,循环后统一处理"的两阶段写法;③复测 `and_pred` 并检查带谓词的 `spark_sum`。
- 下一步:修复后重编、重部署、复测 14 个数字;全达标后跑四组 harness、故障注入,再写"完成"等审查。
- 已读 notes 到:N21

## 02:14 修(ANSI 两阶段溢出判定 + spark_remainder/spark_int_divide 批量路径;未编译)
- 进度:99%,当前步骤:性能第四轮(协调者 02:0x 的 7 组 × 2 模式实测反馈)
- 红/绿:**未编译**(协调者要求"改完给我方案,不编译");待重编后补 14 个数字。
- 已读 notes 到:N21
- 实测(协调者给的默认方言基线 → 门槛 +5%):LEGACY `sum(a+b)`132/139✓、`sum(a)`87/86✓、CASE 113/109✓、`and_pred`55/51✗、gsum 388/285✗、gavg 386/261✗;ANSI `sum(a+b)`180/146✗、`sum(a)`88✓、CASE 199/109✗、`and_pred`58/51✗、gsum 408✗、gavg 357✗。
- 做了(1)ANSI/TRY 两阶段溢出判定(按协调者第 2 条),`be/src/exprs/spark_math_functions.cpp`:
  1. 阶段 1(`binary_integral_loop_checked` / `unary_integral_loop_checked`)与 LEGACY 同形:紧凑循环只算回绕结果,溢出标志用 `overflowed |= ...` 累加;窄类型的范围检查改成按位 `|`(不是 `||`),保证循环里没有逐行分支、没有 int128、没有 mode/nullable 判断。
  2. 阶段 2(`binary_integral_handle_overflow` / `unary_integral_handle_overflow` + 两个 dispatch)只在标志置位时进入:重扫一遍定位行,ANSI 报第一条 Spark 会求值的溢出(带 `a + b caused overflow`;TINYINT/SMALLINT 用 `BINARY_ARITHMETIC_OVERFLOW`,其余 `ARITHMETIC_OVERFLOW`),TRY 把所有溢出位置 NULL。操作数为 NULL 的行照旧不求值、不报错、不重复置 NULL。
  3. 结果列与 NULL 位图逻辑不变(位图或 / memcpy、TRY 补零位图、only_null 短路)。
- 做了(2)`spark_remainder` 整数批量路径(按协调者第 1 条):
  1. 新增 `IntegralArg` 解码 + `remainder_integral_batch`:结果列直接写;常量非零除数(性能查询里的 `a % 1000`)整条循环没有零检查;常量 -1 用 `memset 0`(MIN % -1 语义);除数非常量或常量为 0 时逐行查零,M LEGACY/TRY 置 NULL、ANSI 报 `REMAINDER_BY_ZERO`,操作数为 NULL 的行不求值。
  2. `a % b` 用 int64 计算(MIN % -1 已单独处理),结果截断回原类型,与旧逐行实现(含 `divisor == -1 -> 0`)逐值一致;旧 ColumnViewer/ColumnBuilder 循环保留为兜底。
- 做了(3)顺带把 `spark_int_divide`(`10 div a`,case 组里每行都求值)也改成批量:`int_divide_batch` 直写结果列;零除数 LEGACY/TRY 置 NULL、ANSI 报 `DIVIDE_BY_ZERO`;`MIN / -1` LEGACY 回绕成 MIN、TRY 置 NULL、ANSI 报 `ARITHMETIC_OVERFLOW`。
- `and_pred`(55 vs 51)不做代码改动:只读 EXPLAIN 核对,Spark 与默认方言的计划相同(`PREDICATES: a > 0, b < 5` 已下推到 OlapScan,聚合是单组 `spark_sum`),Spark 侧只多一次 `spark_sum` 的 int128 累加,单状态批量循环里 `count` 是按 chunk 加的、不在行内;判断为测量噪声,等重编后复测。若仍 > 门槛,再查扫描谓词与 `spark_sum` 单状态循环。
- 预期:ANSI 的 sum_ab/CASE 回到 LEGACY 水平;gsum/gavg 只比默认方言多一次 `spark_sum`(分组包装器行内一次 mode 判断);and_pred 维持。
- 未编译、未 commit/push、未部署、未改 FE/docs/handbook 正文/allowlist。
- 已读 notes 到:N21

## 02:24 性能(Legacy A/B 交替测量,部分仍超 5%)
- 进度:99%,当前步骤:性能收敛
- 做了:第三轮修复(ANSI 两阶段溢出、`spark_remainder`/`spark_int_divide` 批量化)部署后,发现单次基线与宿主机负载(load≈20)导致噪声很大,改为**交替 A/B**(默认方言与 Spark 方言各 11 次交替、取中位数与比值):
  | 查询 | 默认方言 | Spark 方言 | 比值 | 门槛 |
  |---|---|---|---|---|
  | `sum(a+b)` | 128 | 135 | 1.05 | ≤1.05 ✓(临界) |
  | `sum(a)` | 91 | 94 | 1.03 | ✓ |
  | CASE `a+1/a-1` | 102 | 116 | 1.14 | ✗ |
  | `a>0 and b<5` | 48 | 53 | 1.10 | ✗ |
  | `group by k sum(a)` | 247 | 366 | 1.48 | ✗ |
  | `group by k avg(a)` | 250 | 291 | 1.16 | ✗ |
  非交替法的 7 组两模式数字也记录在 `/tmp/b3run-*`,但其基线受 load 漂移影响,以 A/B 为准。
- 下一步:正在做第二轮 A/B 确认稳定性;若 `group by` 与 CASE 仍超,按 N19 方案 2(eval_mode 拆进函数名、注册为一元聚合走原生包装器)或分组 batch 状态指针优化继续收敛;所有 14 个数字达标前不写"完成"。
- 需要决定:若 5% 门槛在 A/B 下仍无法全部达到,需需求负责人决定是否接受当前比例或指定进一步方案。
- 已读 notes 到:N21

## 02:32 修(N22 包装器改继承公共基类 + remainder 按列宽除法;未编译)
- 进度:99%,当前步骤:性能收敛
- 已读 notes 到:N23
- 做了(1)N22:原生 `be/src/exprs/agg/nullable_aggregate.h` 已 `git checkout` 恢复,`git diff` 为空,`NullableAggregateFunctionVariadic` 的 `final` 保留。`spark_nullable_aggregate.h` 改为直接继承 `NullableAggregateFunctionBase<AggregateFunctionPtr, State, false, true, AggNullPredType>`,并逐字抄入原生 variadic 私有的 `update`(nullable_aggregate.h:981-1005)、`convert_to_serialize_format`(1095-1147)、`retract`(1149-1170),注释写明来源与行号;四个批量入口保留快速路径,回退改走本类逐行 `update`(不再依赖原生类);Spark 类自身标 `final`。
- 做了(2)remainder 定位(只在 `spark_diff` 上只读探测,未改集群):
  1. `count(a % 1000)`(1e8 行):默认方言 103/109/121ms,Spark 164-201ms;`count(a)` 74-92ms。
  2. **排除 JIT**:`jit_level=1` 与 `0` 交替各 9 次,默认方言 `a % 1000` 121 vs 119、`a % b` 153 vs 153、`CAST(a AS BIGINT) % 1000` 183 vs 182 —— 聚合参数表达式不参与 JIT,原生 `%` 走的就是普通 C++ 循环。
  3. **排除"没走到批量入口"**:Spark `count(a + 1000)` 95ms vs 默认 99ms,`IntegralArg` 与批量入口的形状(可空数据列 + 字面量 ConstColumn)与 remainder 完全相同,说明 remainder 的 `integral_remainder_batch` 也被走到,没有回退到 ColumnViewer/ColumnBuilder。
  4. INT 默认 103 / Spark 164、BIGINT 默认 189 / Spark 338:原生按列宽做 32 位整除,我们的循环转成 int64 做 64 位整除,是 INT 情形的主要差距;BIGINT 仍有差距,说明转宽之外还有常量操作数重载等开销。
- 做了(3)改法(`be/src/exprs/spark_math_functions.cpp`):`remainder_integral_loop` 与 `integral_remainder_batch` 的通用循环都改成按列宽 `T` 计算 `a % b`(INT 回到 32 位 idiv,与原生 `%` 同宽),常量操作数手工提到循环外;除数 0 / -1 的保护与 NULL 行跳过语义不变。`make_integral_arg` 增补 `NullableColumn<ConstColumn>`(可空常量除数)解码:取内层常量值 + 外层 NULL 位图透传;嵌套 nullable 仍拒绝,旧兜底循环保留。
- 做了(4)N23 要求的 gtest(`be/test/exprs/spark_ansi_functions_test.cpp`):`integralRemainderBatchPaths`(1024 行可空列 + 常量 1000、常量 -1 与 `MIN % -1`、常量除数包在可空列里、NULL 行透传)与 `intDivideBatchWithConstantDivisor`(常量 -1 的 `MIN / -1`、常量 0 的除零,LEGACY/ANSI/TRY 各一条)。未编译,红绿待本轮构建后跑 `SparkAnsiArithmeticTest.*` 再贴。
- 做了(5)顺带按 N22 第 2 条把分组路径也做了(`group by` 下 gsum 366 vs 247 的主因是包装器逐行走 `nested_function` 的**虚** `update`):`SparkNullableAggregateFunctionVariadic::update_batch` 先把每行的嵌套 state 指针填进缓冲(≤128 行用栈、更大用堆),再一次性调 `nested_function->update_batch(..., state_offset=0, nested_states)`,由嵌套函数自己的 `AggregateFunctionBatchHelper` 做静态派发/内联的逐行累加;有 NULL 的 chunk 仍走逐行 `update`。只改 Spark 头文件,`update_batch_selectively` 保持逐行(带 selection,不适合转指针)。
- 说清楚:本轮**未编译**、未 commit/push、未部署;未改 FE/docs/handbook 正文/allowlist;原生 `nullable_aggregate.h` 零 diff,不含 01:08 制品里那处原生改动。
- 已读 notes 到:N23

## 06:18 进行中(N22/N23 改动重编;N24 的 JIT 定位)
- 进度:98%,当前步骤:性能收敛与最终验证
- 做了:
  - N22/N23 的 BE 改动已于 02:32 落盘:原生 `nullable_aggregate.h` 零 diff(`final` 保留),`SparkNullableAggregateFunctionVariadic` 改继承 `NullableAggregateFunctionBase`,并把原生 variadic 的 `update`/序列化/`retract` 逐字抄入 Spark 头文件;`spark_remainder` 按列宽整除;分组路径改为"小块 state 指针 + 批量 update";新增 remainder/int_divide 批量 gtest。**本轮 06:18 才重编**(此前一直未编译),正在跑 `SparkAnsi*:SparkSelectiveEval*`。
  - N24 的 JIT 定位(默认方言 CASE 表达式,11 次中位数):`jit_level=1` 118ms、`jit_level=0` 130ms、Spark 方言 187ms。说明 Spark 方言的 CASE 慢于"关 JIT 的默认方言",不只是 JIT 差异;但宿主机负载波动大(单轮 min/max 可达 100–222ms),该结论需用交替 A/B 复核。
- 下一步:BE gtest 绿后构建部署制品、部署;按 N23 口径做 12 格门禁的 21 次交替 A/B(ANSI CASE 仅记录);贴 `and_pred` 的 EXPLAIN/profile;若仍超 5%,按 N24 停下上报,由需求负责人决定门槛口径。
- 需要决定:JIT 口径与 5% 门槛在噪声下的判定方式(N24 已要求先停下汇报)。
- 已读 notes 到:N24

## 06:22 进行中(N25 测量口径;and_pred/JIT 的结构性定位;BE gtest 重编中)
- 进度:99%,当前步骤:性能收敛(等新制品)+ 最终绿证
- 已读 notes 到:N25
- **本轮 06:17–06:20 的两组计时全部作废**(N25):当时 `run-be-ut.sh -j 32` 正在编译,06:21 的 `uptime` 1 分钟负载 26.84,不满足"<4 才能测"。作废的数字仅在下面列出来说明"为什么不能拿它下结论",不作判定依据:
  - 21 次交替、`SELECT 1`:`starrocks` 中位 18(IQR 17–18)/`spark` 23(22–25);5 条/会话 21 vs 30;10 条/会话 25 vs 38;
  - 21 次交替、`SELECT sum(a) ... WHERE a>0 and b<5`:1 条 55(51–57)vs 64(60–67);5 条 188(174–198)vs 205(197–208)。
- 结构定位(代码级,不依赖计时):
  1. **Spark 方言每条语句的固定 FE 开销**:`SqlParser.parse`(`fe/fe-core/.../sql/parser/SqlParser.java:81-89`)在 `sql_dialect='spark'` 时走 `SparkDialect.INSTANCE.parse`(ANTLR `SparkParser` + `SparkAstBuilder`,每语句新建),默认方言走手写解析器。BE 侧读 `get_sql_dialect()` 的只有 `be/src/exprs/time_functions.cpp`;`and_pred` 的 EXPLAIN 两边逐字相同。因此短查询上的固定差值只能来自 FE 解析,不能归因到 `spark_sum` 的 BE 路径。
  2. **N24 第 1 条(JIT)的结构答案**:`Expr::is_compilable` 默认 false(`be/src/exprs/expr.h:236`),只有 arithmetic/cast/case/cmp/logical/div/mod 覆写;`spark_add`/`spark_subtract` 是普通函数调用表达式,不可编译。且 ANSI 下 `may_raise_error()` 为真,`Expr::should_compile`(`be/src/exprs/expr.cpp:914-920`)直接拒绝整棵子树编译。原生 CASE 三个子节点都是可编译算术,能被折进同一个 JIT 函数;Spark CASE 要么整棵解释执行,要么父节点 JIT、每个分支行内回调解释执行的 `spark_*`。**结论:LEGACY CASE 的 1.14 不是 BE 循环能修的,属于 N24 说的"停下汇报、由需求负责人定 JIT 口径"。**
  3. `and_pred` 的 profile 对照(N24 第 2 条)只能在负载 <4 且新制品部署后用 `EXPLAIN ANALYZE` 取,现在取到的耗时仍不可用。
- 02:32 之后又做了两处小改(都是我自己新写的批量路径,不改语义):
  1. `spark_math_functions.cpp`:除数为 0 置 NULL 的行、`int_divide` 的 TRY/零除数行,把结果数据也写 0,不让 `NullableColumn` 的 NULL 位后面留未初始化字节(结果列任何一行都有确定值);这两处只在零除数/TRY 分支里,常量非零除数的热循环不变。
  2. `spark_ansi_functions_test.cpp`:`integralRemainderBatchPaths` 的被除数改成 `i*37-512`(原来范围 -512..511,`% 1000` 退化成恒等),真正覆盖 |被除数| ≥ 1000 与负号。
- BE gtest(本轮绿证):06:18 在 `sr-port41-be-build` 里起 `./run-be-ut.sh -j 32 --gtest_filter=SparkAnsi*:SparkSelectiveEval*`,日志容器内 `/tmp/b3-be-green10.log`;两个目标的 `.o` 时间(06:20:41 / 06:20:58)晚于源文件修改时间(06:19:35 / 06:19:39),即上面两处改动已进这次编译。结果与 `SparkAnsiArithmeticTest.integralRemainderBatchPaths`/`intDivideBatchWithConstantDivisor` 的红绿在跑完后追加。
- 需要决定:
  1. JIT 口径(N24 第 1 条):给 Spark 算术函数补 JIT 支持,还是以"关 JIT 的默认方言"为 LEGACY CASE 的基线。
  2. 12 格门禁只能在新制品(含 remainder 按列宽、分组 state 指针优化、包装器改基类)**重编 + 重部署后**测;当前线上 02:22 制品不含这些改动,现在测 12 格无意义。
  3. 短查询 `and_pred` 的判定口径:是否按"同轮 21 次交替中位数比值"判(会含每条语句的 FE 解析固定成本),还是按"同会话内多条语句的边际时间"判。
- 未 commit/push、未部署、未改 FE/docs/handbook 正文/allowlist;原生 `nullable_aggregate.h` 仍零 diff。

## 06:50 BE gtest 红绿(N22 包装器 + remainder/int_divide 批量路径;未部署)
- 进度:99%,当前步骤:性能收敛(等新制品与干净测量窗口)
- 已读 notes 到:N25
- 环境:`sr-port41-be-build` 容器,`/workspace` 为 port41 工作树;`run-be-ut.sh -j 32 --gtest_filter=SparkAnsi*:SparkSelectiveEval*`(06:18 起),之后为同一目标增量重编。
- 绿(本轮最终):
  - `SparkAnsi*:SparkSelectiveEval*`:**91/91 通过,0 失败**(8 个 suite:`SparkSelectiveEvalTest` 52、`SparkAnsiArithmeticTest` 18、`SparkAnsiStringCastTest` 7、`SparkAnsiAggregateTest` 3、`SparkAnsiCastIntegralTest` 4、`SparkAnsiMathTest` 4、`SparkAnsiDateTest` 2、`SparkAnsiStringTest` 1);日志容器内 `/tmp/b3-be-green11.log`(EXIT=0)。上一轮 `run-be-ut.sh` 的整跑 `/tmp/b3-be-green10.log` 同样是 91/91、0 失败(比 18:18 的 green9 多出的 2 个正是本轮新增用例)。
  - 新增用例原文:`[       OK ] SparkAnsiArithmeticTest.intDivideBatchWithConstantDivisor (0 ms)`、`[       OK ] SparkAnsiArithmeticTest.integralRemainderBatchPaths (1 ms)`。
  - N22 包装器直接相关的聚合套件:`SparkSumAggregateTest.*` + `SparkAvgAggregateTest.*` **28/28 通过**,日志 `/tmp/b3-be-green11-sumavg.log`。
- 红(N23 要求的"补完再贴红绿"):
  - 说明:这两条用例覆盖的是**批量路径**,旧代码在同样的输入上走回退慢路径且语义正确,所以"恢复旧实现"拿不到红。这里改用**缺陷注入**证明用例有效:在 `make_integral_arg` 的 nullable 分支把 `arg.nulls` 置空(经典"批量路径漏传 NULL 位图"缺陷),增量重编后跑两条用例。
  - 结果:两条都失败,原文见容器内 `/tmp/b3-be-red10.log`:
    - `SparkAnsiArithmeticTest.integralRemainderBatchPaths`:“row 0 / row 11 / row 22 / row 33 / row 44 …”断言失败(每个 NULL 行都变成了非 NULL);
    - `SparkAnsiArithmeticTest.intDivideBatchWithConstantDivisor`:第 2 行(被除数为 NULL 的行)断言失败;
    - `[  PASSED  ] 0 tests.` EXIT=1。
  - 注入已撤销:`cp /tmp/b3-keep-spark_math_functions.cpp` 覆盖回来,注入前后 `sha256sum` 均为 `cf5dd2a5…`,`MUTATION` 标记 0 处;重编后同一过滤器再跑为 91/91 绿(即上面 green11)。
- N25 的测量窗口:**这一轮做不了**。06:18–06:49 期间宿主 1 分钟负载 19.9–29.8,占用主要来自不是我起的 JVM(`scala-maven-plugin-booter` 约 10 核,另有多个 java 进程),加上本轮 BE 编译;按 N25 第 1、3 条,本轮不测性能、不贴比值,记"待决定"。当前线上 BE 仍是 02:22 制品(`output/be/lib/starrocks_be`,sha256 `d8ee34f7…`,进程 02:22:37 启动),**不含** remainder 按列宽、分组 state 指针、包装器改基类三项改动,所以 12 格门禁也必须等新制品部署后再测。
- 待部署后我按 N25 跑(脚本已备好 `/tmp/b3-gate21.sh`:每格 21 次交替 A/B、测前测后各查一次 load、输出中位数/IQR/比值):12 格门禁 + ANSI CASE 仅记录 + N24 的 `jit_level=0` vs 默认对 LEGACY CASE 的交替 A/B + `and_pred` 的 `EXPLAIN ANALYZE` 算子耗时对照。
- 未 commit/push、未部署、未改 FE/docs/handbook 正文/allowlist;原生 `nullable_aggregate.h` 仍零 diff(本次再次核对 `git diff` 为 0 行)。
- 需要决定:JIT 口径(N24);测量窗口(等负载 <4 且无他人构建);12 格判定需在新制品部署后由我执行还是协调者执行(我按 N25 备好了脚本)。

## 06:50 进行中(N25/N26 已读;按新方法重测与改造)
- 进度:98%,当前步骤:N26 改造
- 做了:
  - N25:06:18 的 JIT 数据与之前"负载约 20"下的计时全部作废;新口径:测量期间无构建/单测/harness、前后 1 分钟负载 <4、每格 21 次交替 A/B、贴中位数/IQR/比值;负载降不下来且非我方进程时写"待决定"。
  - N26:①先部署含 N22/N23 的新制品再测;②外层 mysql 计时只作参考,门禁看 profile 各算子耗时之和,并贴两种方言 `SELECT 1` 基线;③**LEGACY 整数 sum 保留原生 sum,仅 ANSI/TRY 改写 spark_sum**(FE 代理按红→绿执行,含两阶段/DISTINCT/窗口/DECIMAL 不回归);④分组包装器按 256 行栈分块、gtest 覆盖 127/128/129/4096/5000;⑤**ANSI 惰性求值改"先急切算、出错再惰性重算"**,非确定性函数直接惰性,T4 探针/故障注入/BE gtest 重跑;⑥libdivide 可选,先不做;⑦LEGACY CASE/JIT 先不动,等干净数据单独汇报。
  - 已确认原生 `nullable_aggregate.h` 零 diff;N22 包装器改为继承公共基类。BE 91/91(含 remainder/int_divide 批量 gtest;红证据用缺陷注入取得)。
  - BE 部署制品(含 N22/N23)仍在重编(构建中,未完成)。
- 下一步:BE 制品完成后部署;按要求等负载 <4 再做 profile 口径测量;FE/BE 两处改造完成后统一重编、重部署、复跑 harness 四组与故障注入。
- 需要决定:JIT 口径(等干净数据后由需求负责人定)。
- 已读 notes 到:N26

## 06:57 方案摘要(N26 第 4、5 条;先红后绿;不编译)
- 进度:99%,当前步骤:N26-4/5 方案落盘,随后改代码
- 已读 notes 到:N26
- N26-4 分组包装器去每 chunk 堆分配:
  - 实测约束:嵌套批量入口 `AggregateFunctionBatchHelper::update_batch`(`aggregate.h:413-418`)用**循环计数器当行号**调用 `update(ctx, columns, states[i]+offset, i)`,没有行偏移参数;要按 256 行分块就得每块物化一份列切片(每块至少一次分配),比省下来的更多。因此"每块 256 行栈数组"在这个接口上无法直接做到。
  - 方案:`kStackStates=256` 栈数组覆盖 ≤256 行;>256 行用**每线程 scratch**(`static thread_local std::vector<AggDataPtr>`,仅在超过当前容量时增长一次,之后任何 chunk 不再 new/delete),注释写明为何不是 256 行分块。
  - 红/绿同一次构建内完成:`BE_TEST` 下提供分配计数 `spark_grouped_state_buffer_allocation_count()` 与注入开关 `spark_grouped_state_force_heap_allocation()`(打开时按旧实现每 chunk 真分配一次 vector 并计数);同一用例先断言"重复调用计数不增"(绿),再打开注入断言"计数增长"(红)。生产编译下两者不存在。
  - gtest:chunk 127/128/129/4096/5000 × 有 NULL/无 NULL,结果与逐行 `update` 路径逐值相同(用 `spark_sum` 的 nullable 包装器,每组一个 state)。
- N26-5 ANSI"先急切算、出错再惰性重算":
  - 如何区分"需要惰性重算"与真错:行级 Spark 错误统一由 `spark_error()` 产生,形态为 `Status::InvalidArgument("[CLASS] msg")`;新增分类器 `spark_status_is_row_error(status)` = `is_invalid_argument()` 且消息以 `[` + 类名 + `] ` 开头。其余 Status(INTERNAL_ERROR/MEM_LIMIT/CANCELLED/NOT_SUPPORTED 等)当真实错误直接上抛。另:`raise_error()` 与部分 cast 以 C++ 异常 `RuntimeException` 报告,急切路径 try/catch 后同样回退;非 `RuntimeException` 的异常不捕获。
  - 副作用隔离:`FunctionContext::set_error()` 既锁存 `_error_msg`,又 `RuntimeState::set_process_status()`;急切尝试失败后若不清会留下幽灵错误(project 的 `RETURN_IF_HAS_ERROR`、exchange/topn 的 `check_query_state` 都会读)。方案:新增线程局部抑制守卫 `FunctionContextErrorSuppression`(RAII,深度计数 + 记录 `{ctx,msg,is_udf}`),急切期间 `set_error` 只记录不锁存;回退时丢弃记录(惰性重算会按真实选中的行重新锁存),保留急切结果或上抛真错时**回放**记录,行为与改造前一致。嵌套条件按作用域嵌套,回放走公共 `set_error`。
  - 非确定性名单来源:FE `FunctionSet.nonDeterministicFunctions`(rand、random、uuid、uuid_numeric、uuid_v7、uuid_v7_numeric、query_id、sleep);BE 侧 `Expr::subtree_is_nondeterministic()` 按 `_fn.name.function_name` 递归匹配同一份小写名单,并含 `_is_nondeterministic`(thrift 上 lambda 携带的标志)。命中则**不做急切尝试**,直接走现有惰性路径。
  - 调度点:AND/OR(`compound_predicate.cpp`)、IF/IFNULL/COALESCE(`condition_expr.cpp`)、CASE(`case_expr.cpp`);仅当"该分支可能报错且 chunk 非空"时启用,LEGACY 与无报错子树仍走原急切路径(零开销)。实现为 `selective_eval.h` 的模板 `evaluate_eager_or_lazy(node, may_raise, eager, lazy)`;急切体、惰性体均保持现有实现。
  - gtest(`spark_selective_eval_test.cpp` 扩):①急切确实被走到(计数器;红=注入"只惰性"开关后为 0);②非确定性子树不急切、不重算(求值次数 0);③被掩盖的错误结果不变、被选中的错误仍然报;④分类器单测(`spark_error`=行错,`InternalError`/无前缀 `InvalidArgument`=真错);⑤`raise_error` 异常路径:未选中不报、选中报;⑥既有 52 条 T4 用例保持绿。
- 不编译、不提交、不部署;代码落盘后由协调者统一重编。

## 07:05 已部署(含 N22/N23 的 BE;暂缓计时)
- 进度:98%,当前步骤:N26 改造 + 等待干净测量窗口
- 部署:BE 制品 strip 后 sha256 `9f058b1a…`,已替换并启动(PID 1306501,07:05:10);`count(a % 1000)`、`sum(a+b)` 结果正确。FE 未变。
- 计时:当前负载 16–21(非我方进程为主),按 N25 不做门禁测量;等 FE/BE 的 N26 改造完成并重编部署后,在负载 <4 的窗口用 21 次交替 A/B + profile 算子耗时口径复测。
- 进行中:FE 代理做"LEGACY 整数 sum 保留原生"(红→绿);BE 代理做分组 256 行栈分块与 ANSI "急切算→出错惰性重算"。
- 已读 notes 到:N26

## 07:05 N26 第 4、5 条代码落盘(N27 三条约束已并入;红/绿待统一重编后跑)
- 进度:99%,当前步骤:N26-4/N26-5 测试补齐,等协调者重编
- 已读 notes 到:N27(06:56 的 N27 在方案摘要之后到达,已按它的三条约束改造)
- N26-4 落盘:`spark_nullable_aggregate.h` 分组入口改为「≤256 行用栈数组 `AggDataPtr stack_states[256]`,超过用每线程 scratch(只增一次、之后零分配)」;注释写明不能按 256 行分块的原因(`aggs` 的 `AggregateFunctionBatchHelper::update_batch` 用循环计数器当行号,aggregate.h:413-418)。`BE_TEST` 下三个钩子:分配计数、强制堆分配注入、批量路径计数;生产编译不出现。
- N26-4 gtest(`spark_sum_test.cpp`):①`groupedBatchChunkSizesMatchRowWise` 覆盖 127/128/129/4096/5000 × 有/无 NULL,逐组与逐行 `update` 结果逐值相同;②`groupedBatchReusesItsStateBuffer` 断言首次 ≤1 次增长、后续 3 次零增长、256 行栈不碰 scratch、含 NULL chunk 走逐行路径、强制堆注入下计数增长(红)。
- N26-5 落盘:调度点 AND/OR、IF/IFNULL/COALESCE、CASE 统一走 `evaluate_eager_or_lazy`;急切尝试用 `FunctionContextErrorSuppression` 抑制锁存(记录在 `{ctx,msg,is_udf}` 线程缓冲);**只有「成功且无记录」才保留急切结果**;行错或「只经 FunctionContext 报错」都丢弃记录、回退惰性重算;真错(非 `InvalidArgument`+`[CLASS] ` 前缀)不重试,回放记录后原样上抛;`RuntimeException` 只在急切作用域捕获,回退后惰性重算仍报则原样上抛;非确定性(名单同 FE `nonDeterministicFunctions`,8 个)与「无 slot 报错分支」直接走惰性;`spark_status_is_row_error` 按 `InvalidArgument` + `[CLASS] ` 前缀区分行错与真错。
- N27 落实:①守卫类/记录缓冲/回放全部移到新 Spark 文件 `be/src/exprs/spark_error_suppression.h`(inline thread_local),原生 `function_context.h` 零 diff,`function_context.cpp` 只多一个 include 与一个钩子调用 `if (spark_suppress_function_context_error(this, error_msg, is_udf)) { return; }`(共 7 行,含注释);②`runtimeExceptionFallsBackToTheSelectedRows` 含「异常回退后,被选中行仍报错」一条;③ANSI 无错 CASE vs LEGACY 的性能格待干净窗口,由协调者按 N25/N26-2 口径测。
- N26-5 gtest(`spark_selective_eval_test.cpp` 新增 10 条):急切计数/回退计数、无错 chunk 不跑惰性、被选中行仍报错、非确定性不急切(函数名与 thrift 标志各一组、求值 0 次)、名单单测、真错不重试、RuntimeException 未选中/选中、分类器单测、抑制守卫丢弃与回放单测、「只经 FunctionContext 报错→回退且不留下锁存」单测;既有 52 条保持。
- 红/绿方式(同一二进制,环境变量切换旧实现):
  - 红①`SPARK_TEST_FORCE_HEAP_GROUPED=1 starrocks_test --gtest_filter='SparkSumAggregateTest.groupedBatchReusesItsStateBuffer'` → 逐 chunk 分配,「零增长」断言失败;
  - 红②`SPARK_TEST_OLD_LAZY_ONLY=1 starrocks_test --gtest_filter='SparkSelectiveEvalTest.conditionalAttemptsTheEagerPathBeforeTheSelectedRows'` → 急切计数 0,断言失败;
  - 绿:`--gtest_filter='SparkSumAggregateTest.grouped*:SparkSelectiveEvalTest.*'`。
- 未编译、未提交、未部署;原生 `nullable_aggregate.h` 仍零 diff;根目录未跟踪 `BE` 未动。请重编后我跑 gtest 贴红/绿日志。

## 07:08 进行中(N26-4/5 已落盘,重编中;N27 已读)
- 进度:98%,当前步骤:N26 改造后的重编
- 做了:
  - BE N26-4:分组包装器改为 ≤256 行栈数组、更大用每线程 scratch(不再每 chunk new/delete);因嵌套批量接口无行偏移参数,未按块切(注释说明);`BE_TEST` 下仅测试编译提供分配计数与注入钩子;新增 `SparkSumAggregateTest.groupedBatchChunkSizesMatchRowWise`(127/128/129/4096/5000 × 有/无 NULL)与 `groupedBatchReusesItsStateBuffer`。
  - BE N26-5:ANSI 条件表达式改为"先急切算,出错再惰性重算";`InvalidArgument` 且带 `[CLASS]` 消息或成功但 set_error 才回退,`InternalError/Cancelled/NotSupported` 与无前缀错误不回退;非确定性函数(8 个 + thrift 标志)直接惰性;守卫/记录/回放放 `spark_error_suppression.h`,原生 `function_context.h` 零 diff,`function_context.cpp` 仅 7 行钩子。新增 10 条 gtest(无错不走惰性、有错回退、选中行仍报错、非确定性不急切、真错不重试、异常后惰性仍报错等)。
  - N27 已读:同意两项改法;额外要求单独贴"ANSI 无错 CASE 与 LEGACY 同一查询"的比值(目标 ≤1.05),以及原生 `set_error` 钩子的 diff。
- 现在:BE UT 重编 + `SparkAnsi*:SparkSelectiveEval*`(`/tmp/b3-be-green12.log`);重编后运行 N26 的两条红(环境变量模拟旧实现)与绿。
- 下一步:FE 的 LEGACY sum 改造完成后统一重编 FE/BE、部署;等负载 <4 按 N25 口径测 12 格 + ANSI 无错 CASE 格。
- 需要决定:测量窗口(负载由其他项目占用,按 N27 写"待决定")
- 已读 notes 到:N27

## 08:00 N26-3 落盘:LEGACY 整数 sum 保留原生 sum(先红后绿,7 类 90 条绿)
- 进度:99%,当前步骤:FE N26-3 完成,等协调者统一重编 FE/BE 与全量回归
- 已读 notes 到:N26
- 改动(仅 fe/):`SparkFunctionRewriter.rewriteSum` 的改写条件改为「`isSparkDecimal(args)` 恒改写为 spark_sum;非 DECIMAL 时只有 `ctx.semantics().ansi() || node.isSparkTryForm()` 的整数才改写」,于是 LEGACY 的整数/DOUBLE `sum` 返回 false 保留原生 `sum`,而 ANSI/TRY 走 `spark_sum(arg, eval_mode)`。STRING 实参分支不变(ANSI 隐式 cast 成 DOUBLE 后仍用原生 SUM)。`REWRITTEN_NAMES` 含 "sum",`SparkFunctionAlignment.checkAligned` 运行时安全网不受影响。
- LEGACY 等价依据(已写入测试注释):Spark 3.5.2 `Sum.scala` 74-81 把整数子节点定为 LongType、89-92 用 `Add(left, right, evalMode)`(LEGACY 即 Java long 加法回绕)、100-105 `initialValues` 为 NULL(空集/全 NULL 组为 NULL);实测 LEGACY `sum(9223372036854775807L, 1L)` = `-9223372036854775808` 且类型 bigint(`tools/spark-compat/diff/results/spark_LEGACY.jsonl` 第 112/158 行,4.2 结果文件同两行)。StarRocks 原生 sum 的状态同样是 int64(`be/src/exprs/agg/sum.h` 41-49 的 `SumAggregateState` + `SumResultLT`,`aggregate_resolver_sumcount.cpp` 29-34 注册),TINYINT/SMALLINT/INT/BIGINT 的结果均为 BIGINT。ANSI 的 ARITHMETIC_OVERFLOW 实测见 `spark_LEGACY_ansi.jsonl` 第 158 行,所以只有 ANSI 与 TRY 需要 spark_sum。
- 新增测试(`SparkAnsiArithmeticRewriteTest`,4 条 + 一个 `countOccurrences` 助手):
  - `testIntegerSumIsRewrittenOnlyInAnsiAndTryForms`:LEGACY 有 sum、无 spark_sum;ANSI/TRY 为 spark_sum 且 eval_mode 为 1/2;DECIMAL `sum(tj)` 在 LEGACY 仍 spark_sum + eval_mode 0(DECIMAL 不回归)。
  - `testTwoPhaseIntegerSumKeepsTheNativeAggregateInLegacy`:`select sum(x) from (select sum(v2) as x from t0 group by v1) t`(与 harness 两阶段探针同形,外层 sum 聚合每组的内层 sum),LEGACY 两个阶段都是 sum、ANSI 两个阶段都是 spark_sum。
  - `testDistinctIntegerSumKeepsTheNativeAggregateInLegacy`:`sum(distinct v1)` 由 planner 拆成 `update serialize` 局部 + `finalize` 最终两阶段,LEGACY 无 spark_sum、ANSI 两阶段都有。
  - `testWindowIntegerSumKeepsTheNativeAggregateInLegacy`:窗口 sum(ANALYTIC 节点)LEGACY 原生、ANSI spark_sum。
  - 说明:单节点 UT 集群上普通 `group by` 即使 `new_planner_agg_stage=TWO_STAGE` 也会被 cost 保留未拆分的单阶段方案(`EnforceAndCostTask#canGenerateOneStageAgg`),所以单聚合的两阶段拆分用 DISTINCT 计划钉住,嵌套两阶段用上面那条。
- 同步修正的旧断言(都是 N26 语义变化的直接结果,每条都写了依据注释):`SparkAnsiArithmeticRewriteTest.testSumAndAvgTakeEvalMode`、`SparkDecimalFunctionAlignmentTest.testSumIntegerKeepsTheNativeNameInLegacyAndUsesSparkSumInAnsi`(改名并加 ANSI 分支)、`SparkParserBasicTest` 的 HAVING 文本 `4: spark_sum > 10`→`4: sum > 10`、`SparkVersion42PlanTest` 的计划文本。
- 红:`/tmp/sum-red.log`(06:57,25 条 4 失败:LEGACY 计划里仍出现 spark_sum,如第 831/930 行的 `LEGACY keeps the native sum`);`/tmp/sum-red3.log`(07:21,两阶段 + DISTINCT 2 条都只在 `LEGACY keeps the native sum` 失败,失败信息里嵌套计划 5/3/1 三个 AGGREGATE 全是 spark_sum,DISTINCT 计划 6/8 两阶段也全是 spark_sum)。`/tmp/sum-red2.log`(07:07)是"单节点 group by 直接两阶段"的假设错误,已弃用。
- 绿:`/tmp/sum-green2.log`(08:00,7 类 90 条 0 失败,`BUILD SUCCESS`,`docker-exit=0`)。首个绿跑 `/tmp/sum-green.log` 有 1 条失败并暴露一条重要语义:`spark_version=4.2` 且 `spark_ansi_enabled=default` 时 `SparkSemantics.ansi` 解析为 true(Spark 4.0 起 ANSI 默认开,见 `SparkSemantics.ansi(raw, v42)` 的 `DEFAULT_RAW` 分支),所以 4.2 下整数 sum 的计划本来就是 `spark_sum(..., 1)`;已把 `SparkVersion42PlanTest` 的断言改回 spark_sum 并注明"3.5 默认才是 LEGACY 原生 sum"。
- N26-2(只记录,未改代码):外层计时只作参考,门禁用 profile 各算子耗时之和,FE 侧不需要改动。FE 规划开销(Spark ANTLR 约 5ms/语句)可考虑的提速方向,本轮不实现:①SLL + `BailErrorStrategy` 先解析一遍,失败再退回 LL;②按 (SQL 文本, 版本) 做有界解析树缓存,覆盖 harness 重放与 BI 重复语句;③把语句分割/空 IN 检测的多次全文扫描合并为一次;④复用每条语句的 lexer/parser/`CommonTokenStream` 构造并关闭 profiling/trace。这些都会改变 parse 侧行为,需要单独立项并配测量。
- 未动 allowlist,未跑/未改 harness 探针(整数溢出回绕探针由协调者补);未提交、未部署。
- 需要决定:无新增。

## 10:02 审计交付执行(编译绿;逐条取红)
- 进度:99%,当前步骤:审计红证据
- 做了:
  - 按 N29 编译审计后源码:BE `run-be-ut.sh --gtest_filter="SparkSelectiveEvalTest.*:SparkAnsi*:SparkSumAggregateTest.*:SparkAvg*"` **143/143 全绿**(`/tmp/b3-be-audit-green.log`,EXIT=0),审计点名的三处 C++ 写法未报编译错误,无需机械性修正。
  - D6:三条探针 `ansi_err_d01..d03` 已加入 `ansi_errors`(组内 59 条),两版 Spark ansi=true 实测:2147483647、-128、CAST_OVERFLOW,与 F-6 期望一致,无"待决定"。
  - **F-5 红证据**:临时还原 `spark_math_functions.cpp:1470` 的基数条件,`SparkAnsiMathTest.convRejectsARadixOfOne` 直接 **SIGSEGV**(core dumped,`/tmp/b3-red-f5.log`),符合审计预告;已恢复源码,sha256 `b4ad3b7d…` 与红前一致。
  - 正在取 F-9 红:临时还原 `spark_integer_sum.h` 的 merge/序列化条件。
- 下一步:依次 F-10、F-6、F-4、F-7、F-1、F-2、F-3、F-8,D1(只在 BE 名单加回 `assert_true`,同时验 FE 一致性测试),每处恢复后核对 sha256;随后 BE/FE 绿、FE 全量、部署、harness 四组、T4 22 条探针、故障注入、负载 <4 时性能。
- 已读 notes 到:N29

## 10:24 审计红证据(F-5、F-9 已取;F-10 进行中)
- 进度:99%,当前步骤:审计红证据
- F-5(已恢复,sha256 `b4ad3b7d…` 一致):临时还原 conv 基数条件后 `SparkAnsiMathTest.convRejectsARadixOfOne` **SIGSEGV**(`/tmp/b3-red-f5.log`,EXIT=139)。
- F-9(已恢复,sha256 `19a80ac4…` 一致):临时还原 `spark_integer_sum.h` 的 merge/序列化条件后 `SparkAnsiAggregateTest.emptyPartialStateDoesNotPinTheEvalMode` 失败:`expected [ARITHMETIC_OVERFLOW] but the call succeeded`、TRY 断言 `Actual: false`(`/tmp/b3-red-f9.log`)。
- F-10(进行中):临时把 `spark_integer_sum.h`/`spark_sum.h`/`spark_avg.h` 三个 `get_values` 的 ANSI 报错分支禁用(仅第一处匹配),跑 `SparkAnsiAggregateTest.windowFrameOverflowRaisesInAnsi`。
- 待做:F-6、F-4、F-7、F-1、F-2、F-3、F-8、D1。
- 已读 notes 到:N29

## 11:15 审计红证据(F-10 已取;其余 7 条合并取红,人要求)
- 进度:99%,当前步骤:审计红证据(合并编译)
- F-10(已恢复,三个聚合头文件 sha256 与红前一致):临时禁用三个 `get_values` 的 ANSI 报错分支后 `SparkAnsiAggregateTest.windowFrameOverflowRaisesInAnsi` 三条失败:`[ARITHMETIC_OVERFLOW] but the call succeeded`、两条 `[NUMERIC_VALUE_OUT_OF_RANGE] but the call succeeded`(`/tmp/b3-red-f10c.log`)。第一次还原误命中 `finalize_to_column` 同名分支、用例仍绿,已按实际 `get_values` 条件重做。
- 按人要求合并取红:一次性还原 F-6、F-4、F-1、F-2、F-3、F-8、D1(备份 `/tmp/b3-bak-*`),只编译一次,随后用独立 gtest 调用逐条取红;完成后统一恢复并核对 sha256。
- 已读 notes 到:N29

## 12:16 审计红证据完成(10/10),源码已恢复
- 进度:99%,当前步骤:审计绿跑
- 红证据(每处临时还原单点;F-1..F-8 合并为一次编译,F-5/F-9/F-10 单独):
  - F-5:`convRejectsARadixOfOne` **SIGSEGV**(`/tmp/b3-red-f5.log`)。
  - F-9:`emptyPartialStateDoesNotPinTheEvalMode`:`expected [ARITHMETIC_OVERFLOW] but the call succeeded`、TRY `Actual: false`(`/tmp/b3-red-f9.log`)。
  - F-10:`windowFrameOverflowRaisesInAnsi` 三条:`[ARITHMETIC_OVERFLOW]`、两条 `[NUMERIC_VALUE_OUT_OF_RANGE]` 均未报(`/tmp/b3-red-f10c.log`)。
  - 合并批次(`/tmp/b3-red-batch-build2.log` 与直接运行输出):F-1 `nestedConditionalsRetryOnlyAtTheOutermostOperator` FAILED;F-2 `evaluateOnRowsKeepsAConstantSlotOfTheChunkUntouched` line 1949;F-3 `scatterIntoMaterializesAConstantCompactColumn` line 1975;F-4 `arrayElementMayRaiseOnlyForTheRaisingSparkKinds` lines 1992/1997;F-6 `fromDoubleAnsiChecksTheTruncatedValue` line 146;F-8 `batchRemainderAndDivideWriteTheRowsBehindANullOperand` line 1534;D1 `assertTrueIsNotARaisingFunctionForTheDefaultDialect` lines 2091/2100/2106。
  - 恢复核对:4 个合并批次文件按 `/tmp/b3-audit-orig-sha.txt` `sha256sum -c` 全部 OK;三个聚合头文件恢复到 F-9/F-10 前 sha256(`19a80ac4…`/`f060ab37…`/`bc232eab…`)。
- 现在:按审计过滤器重编 BE 跑绿。
- 下一步:FE 编译与审计指定测试类 + `connector/parser/spark` 整包 + FE 全量;部署 FE/BE;harness 四组 + T4 22 条探针 + 故障注入;负载 <4 时性能。
- 已读 notes 到:N29

## 12:19 审计绿跑(BE 143/143;FE 编译与套件进行中)
- 进度:99%,当前步骤:审计绿跑
- 做了:恢复后 BE 重编 + 过滤器 `SparkSelectiveEvalTest.*:SparkAnsi*:SparkSumAggregateTest.*:SparkAvg*`:**143/143 全绿**(`/tmp/b3-be-audit-green2.log`)。
- 现在:FE clean 编译(fe-parser install + fe-core clean test,含 checkstyle),跑 `com.starrocks.connector.parser.spark.*Test` + `ExpressionAnalyzerTest` + `TypeTest`(`/tmp/b3-audit-fe.log`);之后跑 FE 全量(F-11 动了原生分析器)。
- 下一步:FE 全量绿后打包 FE、重建 BE 部署制品、部署 FE+BE、harness 四组 + T4 22 条探针 + 故障注入;性能等负载 <4。
- 已读 notes 到:N29

## 12:35 审计绿跑(FE 套件 567/567;全量进行中)
- 进度:99%,当前步骤:FE 全量回归
- 做了:FE clean 编译 + `com.starrocks.connector.parser.spark.*Test` + `ExpressionAnalyzerTest` + `TypeTest`:**567 tests,0 Failures,0 Errors**,BUILD SUCCESS,checkstyle 通过(`/tmp/b3-audit-fe.log`)。
- 现在:FE 全量测试(`/tmp/b3-fe-full-audit.log`,F-11 改了原生分析器)。
- 下一步:全量绿后打包 FE、重建 BE 部署制品(审计版),部署 FE+BE,跑 harness 四组、T4 22 条探针、故障注入;负载 <4 时按 N25/N26/N27 测性能;最后写"完成"等审查(不提交)。
- 已读 notes 到:N29

## 15:50 推进部署(人要求先走下一步;FE 全量暂停在 46%)
- 进度:99%,当前步骤:打包与部署
- 做了:
  - FE 全量(fe-core 全部 1923 个 `*Test` 类)跑到 893 类(46%)时按人要求暂停,日志 `/tmp/b3-fe-full-audit.log`;已见 3 个失败类:`BusinessUdfAliasTest`(3)、`RemoteFileOperationsTest`(1)、`DictionaryCacheSinkTest`(1),待完整全量后回基线复核。
  - FE 审计版 jar 已打包:`fe-core-4.1.jar` sha256 `4c4d02af…`、`fe-parser-4.1.jar` `a0f001d2…`,BUILD SUCCESS、checkstyle 通过。
  - 正在构建 BE 审计版部署制品。
- 下一步:部署 FE+BE → 四组 harness + T4 22 条探针 + 故障注入 → 后台重跑 FE 全量 → 负载 <4 时性能 → "完成"汇报(不提交)。
- 已读 notes 到:N29

## 17:56 已部署(审计版 FE+BE),harness 四组复跑
- 进度:99%,当前步骤:审计版 harness
- 部署:strip 后 `starrocks_be` sha256 `d884dc2b…`;`fe-core-4.1.jar` `4c4d02af…`;`fe-parser-4.1.jar` `a0f001d2…`;FE PID 1115045、BE PID 1115463 均启动于 17:55:40;冒烟 `conv('zz',10,2)`=0、`cast(2147483647.5D as int)`=2147483647、`cast(-128.9D as tinyint)`=-128(与 D6 实测一致)。
- 现在:harness 四组(`/tmp/b3-ha-*`,含 D6 三条与 T4 26 条短路探针)。
- 下一步:harness 结果 → 故障注入 → `forkCount=4` 并发重跑 FE 全量 → 负载 <4 时性能 → "完成"汇报(不提交)。
- 已读 notes 到:N29

## 18:04 harness 审计版首轮(4.2 ansi=true PASS;两类问题已处理)
- 进度:99%,当前步骤:审计版 harness 复跑
- 首轮结果:`4.2 ansi=true` **PASS**;其余三组各 2 条:
  - `err_distinct_unrewritten`(ansi=false 两版,side=sr):SR 报 `Unsupported plan: DISTINCT aggregate ... was not rewritten`,Spark 返回 `2,3`。这是 N-I6 guard,先前清理 stale 时误删了它的 allowlist 行;已按实际两侧结果补回 4 行(`N-I6 guard` 原因)。
  - `v42_ts_int_column`(3.5 ansi=true,side=allowlist):Spark 报错文本含 `Task N in stage X.Y`/`TID N`,每次运行不同导致 drift。已扩展 `run.py` 的 `normalize_error` 归一化 `Task/stage/TID` 编号(工具变更,汇报单列)。
  - 另:审计 D6 三条与 T4 26 条短路探针均在组内,首轮未报错。
- 现在:四组复跑(`/tmp/b3-hb-*`)。
- 下一步:PASS 后做故障注入(`may_raise_error` 恒 false 的 BE 用例 + `ansi_short_circuit` 探针,再恢复重部署),然后 `forkCount=4` 并发重跑 FE 全量,负载 <4 时测性能,写"完成"汇报(不提交)。
- 已读 notes 到:N29

## 18:13 审计版 harness 四组全部 PASS;开始故障注入
- 进度:99%,当前步骤:故障注入
- 做了:审计版部署后四组 harness 复跑:**3.5/4.2 × ansi=false/true 全部 PASS**,952 探针 / 32 组,`ansi_coercion` p63 a7 e4、`ansi_errors` 3.5 p53 a0 e6 / 4.2 p55 a1 e3、`ansi_short_circuit` p26 a0 e0(0 allowlist),schema 21/0/0。allowlist 1274 条。
  - 本轮修复:补回 `err_distinct_unrewritten` 的 4 行 N-I6 guard 行;`normalize_error` 归一化 `Task/stage/TID` 编号(工具变更)。
- 现在:故障注入——临时让 `Expr::may_raise_error()` 恒 false(备份 `/tmp/b3-fi-backup-expr.cpp`,sha256 `d452b256…`),重编后先跑 BE 短路用例,再构建制品部署跑 `ansi_short_circuit` 探针(预期原本不该报错的行重新报错),随后恢复并重编译/重部署。
- 下一步:恢复并验证四组 harness 仍 PASS;`forkCount=4` 并发重跑 FE 全量;负载 <4 时性能;"完成"汇报(不提交)。
- 已读 notes 到:N29

## 18:21 故障注入完成(红),源码已恢复,重编中
- 进度:99%,当前步骤:故障注入收尾
- 做了:
  - 临时让 `Expr::may_raise_error()` 恒 false(备份 `/tmp/b3-fi-backup-expr.cpp`,sha256 `d452b256…`),BE 单测:`SparkSelectiveEvalTest.*` 中 `nestedConditionalsRetryOnlyAtTheOutermostOperator`、`mayRaiseErrorFollowsTheLiteralEvalMode` 失败,其余 67 通过(`/tmp/b3-fi-be.log`)。
  - 构建注入版制品(`4459b668…`)并部署,跑 `ansi_short_circuit`(3.5,ansi=true,26 条):`ansi_sc_02..08、11、13、18、19、20` 等大量探针失败(短路失效),`/tmp/b3-fi-probe.log`。
  - 已恢复 `expr.cpp`(sha256 `d452b256…`,`FAULT INJECTION` 标记 0),正在按审计过滤器重编 BE 验证 143 条全绿。
- 下一步:重建部署制品并重部署(恢复版)→ 四组 harness 复跑确认 PASS → `forkCount=4` 并发重跑 FE 全量 → 负载 <4 时性能 → "完成"汇报(不提交)。
- 已读 notes 到:N29

## 18:26 故障注入闭环 + 假状态清理;四组复核中
- 进度:99%,当前步骤:恢复版 harness 复核
- 做了:
  - 故障注入闭环:注入版 BE(`4459b668…`)部署后 `ansi_short_circuit` 大量探针失败(`ansi_sc_02..08/11/13/18/19/20` 等,`/tmp/b3-fi-probe.log`);恢复 `expr.cpp`(sha256 `d452b256…`,注入标记 0)后 BE gtest 143/143 绿;重建部署制品 sha256 `d884dc2b…`,与审计部署版**逐字节一致**,已重部署并核对启动。
  - 清理假状态:BE 子代理已 killed;FE 子代理已不存在;容器内发现一个从 12:41 持续到 18:24 的孤儿 fe-core maven 进程(此前停外层 exec 后仍在跑并不断起 surefire fork),已连同 ForkedBooter kill;另 kill 一个因 `pgrep -f "build.sh --be"` 自匹配而永不退出的等待循环。其他项目的 sleep 进程未动。
- 现在:恢复版四组 harness 复核(`/tmp/b3-hc-*`)。
- 下一步:`forkCount=4` 并发重跑 FE 全量;负载 <4 时性能;"完成"汇报(不提交)。
- 已读 notes 到:N29

## 18:34 恢复版四组 harness PASS;FE 并发验证
- 进度:99%,当前步骤:FE 全量(并发)
- 做了:故障注入恢复后四组 harness 复核:**3.5/4.2 × ansi=false/true 全部 PASS**(`/tmp/b3-hc-*`)。
- 现在:验证 `forkCount=4 -DreuseForks=true` 在 `connector/parser/spark` 整包上的并发安全性(端口/单例冲突),通过后用于 FE 全量重跑。
- 下一步:FE 全量(并发) → 负载 <4 时性能 → "完成"汇报(不提交)。
- 已读 notes 到:N29

## 18:40 顺序调整(人:先性能,FE 全量放最后)
- 进度:99%,当前步骤:等待干净窗口测性能
- 做了:按人要求调整:FE 全量移到性能之后;已停止 `forkCount=4` 并发验证(maven/surefire 已清理),`EXPLAIN ANALYZE` 可用(输出含 `ExecutionTime` 与 `SCAN/PROJECT/AGGREGATION` 各节点耗时),符合 N26 的 profile 口径。
- 现在:负载 7.2,高于 N25 的 <4;已挂监视器等窗口。测量脚本 `/tmp/b3-gate21.py` 已就绪:12 格(6 查询 × LEGACY/ANSI)各 21 次交替 A/B,输出中位数/IQR/比值;另测两方言 `SELECT 1` 基线;并对 6 查询各取一次 `EXPLAIN ANALYZE` 的算子耗时(扫描+投影+聚合)。
- 下一步:窗口出现 → 12 格 + profile + SELECT 1 基线 → 写性能结论 → FE 全量(并发) → "完成"汇报(不提交)。
- 已读 notes 到:N29

## 18:59 性能测量首轮作废(测后负载 16.79),等稳定窗口
- 进度:99%,当前步骤:等待干净测量窗口
- 做了:load=3.72 时启动 12 格 × 21 次交替 A/B + profile,但测量过程中外部任务启动,测后 1 分钟负载升到 **16.79**;按 N25 第 1 条本轮作废,数字不采信(仅记录:`SELECT 1` 默认 17.5ms / Spark 19.1ms,差值约 1.6ms)。
- 修正:profile 解析从"累加所有 AGGREGATION 行"改为读取 `Top Most Time-consuming Nodes` 里每个节点的耗时(首轮出现 aggregation 大于 ExecutionTime 的异常)。
- 现在:监视器每 20 秒检查,要求连续两次 1 分钟负载 <4;窗口出现后重跑 12 格,测前测后各记 load,任一 >=4 则作废。
- 下一步:干净性能结论 → FE 全量(并发) → "完成"汇报(不提交)。
- 已读 notes 到:N29

## 19:08 需要决定(测量窗口不稳)+ FE 全量(并发)
- 进度:99%,当前步骤:FE 全量
- 性能:第二次测量 load 3.85 起,测后升到 **22.08**,按 N25 仍作废;两次作废数据方向一致,记录如下(不作为门禁结论):
  - LEGACY 比值:sum_ab 0.90、sum_a 1.03、CASE 0.97、and_pred ~1.13、gsum 1.03、gavg 1.00;
  - ANSI 比值:sum_ab 1.14、sum_a 1.17、CASE 1.28、and_pred 1.18、gsum 1.28、gavg 1.08;
  - `SELECT 1`:默认 16.4ms / Spark 16.3ms(每语句固定差已不存在);
  - profile(ExecutionTime):ANSI CASE 96ms vs 默认 74ms,扫描 56 vs 36;gsum/gavg 的 ExecutionTime 接近,差值主要在聚合/扫描混合。
  - **待决定**:外部任务反复把负载抬到 >4,窗口无法稳定;按 N27 请需求负责人协调测量窗口,或决定是否接受"LEGACY 5/6 ≤1.05、ANSI 全部 >1.05"的现状并把 ANSI 的 eager/lazy 开销列入后续(如 D8 缓存)。
- 现在:按人要求 FE 全量放最后,已启动 `forkCount=4 -DreuseForks=true` 的 fe-core 全量(`/tmp/b3-fe-full-fork4.log`),结束后核对是否有并发特有失败。
- 下一步:FE 全量结果 → (窗口允许时)复测性能 → "完成"汇报(不提交)。
- 已读 notes 到:N29

## 22:14 审计交付 2 执行(已读 N30–N37)
- 进度:99%,当前步骤:审计2 编译
- 做了:
  - 按 N35 停掉 `forkCount=4` 的 FE 全量(已跑部分日志 `/tmp/b3-fe-full-fork4.log` 保留),surefire fork 已清理;N35 的受影响子集待源码稳定后跑。
  - 按 N37/D1 **撤回 R15**:`be/src/exprs/split_part.cpp` 的 `spark_split_part` 在运行期 part=0 恢复为 `res.append_null(); continue;`;`be/src/exprs/spark_errors.h` 与 FE `SparkRaisingFunctions.ALWAYS_RAISING_FUNCTIONS` 均移除 `spark_split_part`;`be/test/exprs/spark_split_part_test.cpp` 两条用例改回 `partZeroFromColumnReturnsNull` / `constantPartZeroReturnsNull`(断言 NULL、无 error)。diff 即上述三处。
  - 现在:按报告第 3 节先编译 BE(过滤器 `SparkAnsi*:SparkSplitPartTest.*:SparkSelectiveEvalTest.*:SparkSumAggregateTest.*:SparkAvg*`),FE 随后。
- 下一步:BE/FE 编译修机械错误(列 diff)→ 合并取红 → 绿(BE 过滤器 + FE 报告测试类 + N35 子集)→ 报告第 6 节 11 组两版 Spark 实测 → 部署 → harness 四组 + T4 → `agg_decimal_div` 8 行复测后删除 → N31 两条 FE 红 → 性能窗口 → 完成汇报(N34)。
- 已读 notes 到:N37

## 23:27 已恢复，暂停，等审计交付 3
- 进度:99%,当前步骤:按 N38 暂停
- 已读 notes 到:N38。
- N38 处理:取红证据后统一恢复、核对 sha256、停下;不跑绿、不改源码。已照做。
- 红证据完成情况:BE 8/8 已取到(R1 舍入、R4 URI、R5 日期/时间戳、R10/R11 浮点、R12 make_date);FE 10/10 已取到(R1 精度×3、R2 折叠×3、R7 PIVOT、R8 哈希、名单一致性、R14 空 IN);R3 的两条(有效长列表、平衡 OR 树)因停止未取到。
- 恢复后各文件 sha256:
  - `fe/.../function/SparkFunctionRewriter.java` `6c149b7a…`
  - `fe/.../optimizer/rewrite/ScalarOperatorEvaluator.java` `f119fce8…`
  - `fe/.../parser/spark/SparkRaisingFunctions.java` `fcc73b21…`
  - `fe/.../sql/analyzer/QueryAnalyzer.java` `a8277978…`
  - `fe/.../optimizer/operator/scalar/CollectionElementOperator.java` `831ae285…`
  - `fe/.../sql/ast/expression/FunctionCallExpr.java` `89a519b2…`
  - `fe/.../parser/spark/SparkParser.java` `9e0a3f98…`
  - `be/src/exprs/spark_errors.h` `25417e16…`
  - `be/src/exprs/spark_math_functions.cpp` `a82e75bd…`
  - `be/src/exprs/spark_string_functions.cpp` `c23398ef…`
  - `be/src/exprs/spark_date_functions.cpp` `67cf5b20…`
  - `be/src/exprs/split_part.cpp` `60b7102c…`
  - `fe/.../parser/spark/SparkConstantFolding.java` `68a22194…`
  - 完整清单在 `/tmp/b3-r2-restored-sha.txt`;恢复用 `/tmp/r2-febak` 备份,逐文件 `cmp` 一致。
- 定时任务:`CronCreate` 未在当前会话工具集暴露(`ToolSearch` 亦不可用),无法按要求创建 cron job;改用等价机制:后台每 5 分钟到点通知一次,收到后执行同一段"读 notes → 有新条目则处理并更新 progress → 重新挂下一轮"的逻辑。首个计时器 task id `bgz8qcqg5`(每 5 分钟到点通知,收到通知后读 notes 并重新挂下一轮)。当前已读 notes 编号:**N38**。
- 下一步:等"审计交付 3";收到后统一编译、跑绿。

## 23:32 审计交付 3(暂停解除)+ 新纪律
- 进度:99%,当前步骤:审计3 验证
- 已读 notes 到:N39。
- N38:已按要求恢复、暂停;各文件 sha256 见上一条。
- N39:审计交付 3(`audit-b3-r3-flaky.md`),生产代码未改,只改 FE 测试 `SparkAnsiArithmeticRewriteTest` 的 `assertPlanShowsEvalMode`(会话状态泄漏)。按报告第 3 节执行:3.1 取红/转绿、3.2 BE 扩大过滤器(新 suite + `--gtest_repeat=20 --gtest_shuffle`)、3.3 FE 全套 + 5 类乱序 3 次 + R3 两条补红(`timeout 600`)+ N35 子集;之后接 N37 第 3–5 步。
- **新纪律(人 2026-11-14 定)**:同一问题第 3 次修复仍失败时,停止继续打补丁,写"需要决定:交主会话",由主会话(完整上下文)诊断并给出修复,实施者只负责编译、测试、部署、测量。已写入长期记忆 `escalate-after-three-failed-fixes` 与 `handbook/plans/local/index.md` "Failure escalation"。
- 定时任务:CronCreate 不可用,用后台 5 分钟计时器(`bgz8qcqg5`)等价实现;每轮收到通知后读 notes、更新 progress、重挂下一轮。

## 23:39 审计3:3.1 完成,3.2 首轮全绿,20 轮乱序进行中
- 进度:99%,当前步骤:审计3 验证
- 3.1(FE 测试 helper 修复):红 `/tmp/b3-r3-fe-red.log`(`eval_mode 1 is not visible ... spark_cast_decimal(..., 0)`,与报告原文一致);仅恢复 helper 三行后同一方法绿(`/tmp/b3-r3-fe-green.log`,1/1 BUIILD SUCCESS);全部恢复后文件 sha256 `d6cfec3a…cf44e`,与报告要求一致。
- 3.2(BE):扩大过滤器首轮 `SparkAnsi*:SparkSplitPartTest.*:...:VecMathFunctionsTest.*` 全绿,**382 + 54 = 436 tests / 27 suites,0 失败**(/tmp/b3-r3-be-filter.log);正在用 `--gtest_repeat=20 --gtest_shuffle` 跑两个测试二进制(`/tmp/b3-r3-be-repeat.log`),需贴 random seed 且 20 轮 0 失败。
- 已读 notes 到:N39

## 23:58 待决定(审计2 两处实现缺陷,FE 全量失败)
- 进度:99%,当前步骤:审计3 验证(等待审计侧修复)
- 已读 notes 到:N39。
- 3.3 FE 全套(`/tmp/b3-r3-fe-full.log`):**583 tests,2 Failures,1 Error**:
  1. `SparkConstantFoldingTest.testTimestampConstantsFollowSparkStringToTimestamp`:`spark_string_to_timestamp('2020-01-01 10:00+01:00', 0)` 被 FE 折叠成 NULL 常量,期望留调用交后端。根因:`SparkConstantFolding.timestamp()` 在分钟段后遇到 `+` 进入 `i==3||i==4 → INVALID` 分支;带时区的字符串应返回 `UNKNOWN`(交后端)。属 R5/时间戳区域实现缺陷。
  2. `SparkQueryExtTest.testDefaultDialectPivotKeepsOnlyTheMeasure`:默认方言 PIVOT 报 `group_concat should have output expressions before [ORDER BY]`,属 R7/PIVOT 改动实现问题。
- 按 N39"实现缺陷写待决定,由审计侧修,不放宽断言":这两处不自行修改,待审计交付 4。其余 3.3 步骤(R3 补红、N35 子集)继续执行,结果一并记录供审计参考。
- 需要决定:上述两处 FE 实现缺陷的修复(交审计侧)。

## 00:15 审计3:3.3 R3 补红完成;N35 子集运行中
- 进度:99%,当前步骤:审计3 验证
- 已读 notes 到:N39。
- R3 补红(临时还原 `harmless=false` 与 IN 左折叠):
  - R3a `testAListOfValidStringConstantsKeepsTheInPredicateInAnsi`:分析阶段挂起,外层 `timeout 900` 返回 **EXIT=124**;按报告"超时本身算红"记录(`/tmp/b3-r3-r3red.log`)。
  - R3b `testAListWithARaisingItemIsRewrittenIntoABalancedOrTree`:单独跑 `timeout 600`,**1 Failure**(左折叠树深度断言,`/tmp/b3-r3-r3b.log`)。
  - 两处补丁已恢复:`SparkFunctionRewriter` sha256 `6c149b7a…`、`SparkRaisingFunctions` `fcc73b21…`,左折叠标记 0 处。
- 现在:N35 受影响子集(`analyzer/optimizer/planner/plan` + qe 会话/SET + catalog FunctionSet,`/tmp/b3-r3-fe-subset.log`)。
- 待审计侧修复的两处:时间戳带时区被折叠成 NULL;默认方言 PIVOT 的 group_concat 分析错误。

## 00:29 审计交付 4(3 个失败均为测试写错)
- 进度:99%,当前步骤:审计4 验证
- 已读 notes 到:N40。
- N40 处理:FE 全套的 3 个失败经审计确认为**测试写错**,实现与 BE/Spark 一致;主代码只改注释,`QueryAnalyzer` 不改,N35 子集不用重跑。按报告执行:
  1. 跑绿 `-Dtest=SparkConstantFoldingTest,SparkQueryExtTest,SparkAnsiArithmeticRewriteTest`(`SparkConstantFoldingTest` 现 10 个用例);
  2. 三条取红方法各做一次并还原(sha256 与改前一致):①`SparkConstantFolding.java` 第 639 行 `INVALID→UNKNOWN`;②第 644 行 `i==5` 的 `UNKNOWN→INVALID`;③`QueryAnalyzer` R7 条件临时 `true`;④`rewriteDecimalArithmetic` 临时删 `|| decimalArithmeticNeedsAdjustment(...)`;
  3. 跑 checkstyle。
- 现在:N35 子集仍在跑(42 个类),结束后按上述顺序做。
- 下一步:子集结果 → 审计4 绿/红/checkstyle → 重建 FE/BE 制品并部署 → harness 四组 + T4(确认 `ansi_err_15` 覆盖 `decimal(38,0)+1`)→ allowlist 维护 → N31 两条 FE 红 → 性能 → 完成汇报。

## 00:53 审计4 绿/红完成
- 进度:99%,当前步骤:审计4 收尾
- 已读 notes 到:N40。
- 绿(`/tmp/b3-r4-fe-green.log`):`SparkConstantFoldingTest` 10、`SparkQueryExtTest` 36、`SparkAnsiArithmeticRewriteTest` 28,**74/74,0 失败**,checkstyle 0。
- 四条取红(各自还原并核对 sha256):
  1. `SparkConstantFolding.java` 639 行 `INVALID→UNKNOWN`:`testTimestampConstants...` 报 `spark_string_to_timestamp('2020-01-02  03:04:05', 0) must fold to NULL ... expected true but false`(`/tmp/b3-r4-red12.log`)。
  2. 644 行 `i==5` `UNKNOWN→INVALID`:`testTimestampZoneFormsFollowTheBackend` 报 `'2020-01-01 10:00:00+01:00' must stay a call`(同日志)。
  3. `QueryAnalyzer` R7 条件临时 `true`:首次被 checkstyle 未使用 import 拦下,加 `-Dcheckstyle.skip=true` 重跑得断言红 `Expected SemanticException ... but nothing was thrown`(`/tmp/b3-r4-red3b.log`);已恢复,sha `a8277978…`。
  4. `rewriteDecimalArithmetic` 临时删 `|| decimalArithmeticNeedsAdjustment(...)`:`testDecimalPlusIntegralPromotesTheIntegralSide` 报 `expected spark_decimal_add in spark_decimal_check(...)`,已恢复,sha `6c149b7a…`。
- 恢复后 `SparkConstantFolding` sha `1f56c02b…`(为审计4 后版本,含注释改动)。
- 现在:checkstyle(`/tmp/b3-r4-checkstyle.log`);之后 N35 子集用长超时重跑(首次 1800s 超时,103+ 类无失败),再重建 FE/BE 制品并部署。

## 02:48 N35 子集完成;环境失败定性;重建制品
- 进度:99%,当前步骤:重建 FE/BE 审计版制品
- 已读 notes 到:N40。
- N35 子集(7200s):**7655 tests,1 Failure,28 skipped**。唯一失败 `DictionaryCacheSinkTest.testResolutionIsIdempotentAndFallsBack`:
  - 隔离复跑同样失败(2 tests/1 Failure),排除顺序/并发;
  - 与基线 `19dcb0cfb24` 对比:`DictionaryCacheSinkTest.java`(sha `aae6a36d…`)与 `DictionaryCacheSink.java`(`3253db82…`)逐字节相同;
  - 失败原文 `expected TNetworkAddress(hostname:no-such-host.invalid) but was TNetworkAddress(hostname:198.19.4.105)`:环境 DNS 把无效域名解析成 198.19.4.105。**定性:既有环境失败,非本批引入**。
- 现在:FE `clean package` 重建审计版 jar;随后重建 BE 部署制品、部署、harness 四组 + T4、allowlist 维护(`agg_decimal_div` 8 行)、N31 两条 FE 红、性能、完成汇报。

## 03:38 已部署(审计2+审计4+D1 版),harness 四组复跑
- 进度:99%,当前步骤:审计版 harness
- 部署:FE `fe-core-4.1.jar` `0d3970ac…`、`fe-parser-4.1.jar` `5f02f29d…`、BE `starrocks_be`(strip)`5a06f9b2…`;FE PID 1765359、BE PID 1765778 均启动于 03:37:53;冒烟 `cast('-2020-01-01' as date)`=NULL(D8)、`conv('zz',10,2)`=0、整数回绕正常。
- 现在:harness 四组(`/tmp/b3-r4h-*`),并确认 `ansi_err_15`(`decimal(38,0)+1`)在两版 ansi=true 下覆盖。
- 待办:harness 结果 → `agg_decimal_div` 8 行 allowlist 处理(R1 修复后应过期) → N31 两条 FE 红(F-7 数组访问分支、名单一致性) → 性能窗口 → 完成汇报。

## 03:46 审计版 harness 四组:只剩过期条目,已删除
- 进度:99%,当前步骤:harness 复核
- 已读 notes 到:N40。
- 四组首轮(`/tmp/b3-r4h-*`):
  - `ansi=false` 3.5/4.2 各 6 条,全部 `side=stale`:`agg_decimal_div`(R1 后与 Spark 一致)、`cast_s2_date`、`cast_s2_timestamp`(R5 后一致);
  - `ansi=true` 3.5/4.2 各 2 条,全部 `agg_decimal_div` 过期。
  - `ansi_err_15` 已确认覆盖:两版 ansi=true 两侧都报 `NUMERIC_VALUE_OUT_OF_RANGE`(harness 比第一段)。
- allowlist 维护(按 N40"复测一致后才删,写理由"):删除 16 行(agg_decimal_div 8、cast_s2_date 4、cast_s2_timestamp 4),691+? → **1258 行**;理由:R1 使 DECIMAL 除法类型/舍入对齐 Spark,R5 使字符串→date/timestamp 解析对齐 Spark;`test_allowlist` 35 OK。
- 现在:四组复跑确认 PASS(`/tmp/b3-r4i-*`)。
- 下一步:N31 两条 FE 红(F-7 数组访问 raising 分支;名单一致性)→ 性能窗口 → 完成汇报。

## 03:55 审计版 harness 四组全部 PASS
- 进度:99%,当前步骤:N31 两条 FE 红
- 已读 notes 到:N40。
- 删除 16 条 stale 后复跑(`/tmp/b3-r4i-*`):**3.5/4.2 × ansi=false/true 全部 PASS**(952 探针 / 32 组,allowlist 1258 行)。
- 现在:N31 补红——①F-7:临时删除 `SparkRaisingFunctions.containsRaisingFunction(ScalarOperator)` 的 `CollectionElementOperator` 分支,跑 `SparkAnsiLazyEvaluationTest#testRaisingArrayAccessIsARaisingExpression`;②名单一致性:只在 BE `spark_errors.h` 加回一个名字,跑 FE `testFeRaisingFunctionListMatchesBackend`。均验完还原并核对 sha256。
- 下一步:性能窗口 → 完成汇报。

## 04:34 待决定(性能窗口:外部任务持续占用 CPU)
- 进度:99%,当前步骤:等待性能窗口
- 已读 notes 到:N41。
- 按 N41 新判据(`vmstat 1 10` 最后 9 行 `id` 平均 ≥90%,测前测后各一次)连续检测:
  - 04:19 `avg_idle=50.3%`、04:24 67.0%、04:29 55.6%、04:34 53.6%,均不达标;
  - `top` 显示外部 `herdr-app`(约 875% CPU)与其他项目的 Java 8 maven 进程占用,均非本会话;
  - 负载 11–13,主要是 D 状态进程计入,但 CPU 空闲确实只有 50–67%。
- 按 N25#3:负载降不下来且不是我们的进程,写"待决定",由需求负责人协调窗口;本会话继续每 5 分钟检查,达标即开测 14 格(含 D4 DECIMAL 除法)+ profile + `SELECT 1`。
- 其余均已完成:审计 4 绿 74/74、红四条、checkstyle 0;N35 子集 7655 tests 唯一失败为环境 DNS 问题并已在基线对比确认;审计版 harness 四组 PASS(1258 行 allowlist);N31 两条红完成。

## 07:44 完成(性能一项待补)
- 进度:99%(唯一未完成:14 格性能测量),当前步骤:等空闲窗口
- HEAD `216ff3f5205`;批次 3+4 全部改动**未提交**,按 N16 先写完成、等审查整改后再提交。工作区只剩他人文件(`docs/zh`、`docs/ja`、handbook 两文件)与未跟踪 `BE/` 未动。

### 范围
T3(ANSI 报错变体、`eval_mode`、try_*、数组越界、BE 报错格式)+ T1(开关统一)+ T4(惰性求值),按人定合并实施。

### 审计与整改
- **审计 1**(`audit-b3-fable.md`):11 项(F-1..F-11,高 1/中 6/低 4)全部修复;D1–D10 按第 7 节处理(D1 名单去掉 `assert_true`/`raise_error` 并登记 phase2-later;D2 同意 kind 4 算 raising;D3 精确总和判定并写明与 Spark addExact 不完全等价;D4/D5 登记;D6 三条探针已加;D7 保持;D8/D9/D10 不动)。
- **审计 2**(`audit-b3-fable-r2.md`):R1–R16 修 14 条;D1 按人决定**撤回 R15**(`spark_split_part` 运行期 part=0 恢复 NULL,BE/FE 名单移除,gtest 改回);D2 同意算子层折叠;D3 接受行为变化;D4 性能格加 DECIMAL 除法;D5 保留 `spark_decimal_div_check`;D6–D10 登记;D11 待测。
- **审计 3**(`audit-b3-r3-flaky.md`):反复失败多为取红/故障注入/名单文字;FE 测试 helper 会话泄漏修复(只改测试),3.1 红→仅恢复 helper 即绿。
- **审计 4**(`audit-b3-r4.md`):3 个失败均为测试写错,主代码只改注释;绿 74/74、红 4 条、checkstyle 0。

### 红绿证据(日志)
- BE:审计 1 `b3-be-audit-green.log` 143/143;审计 2 `bdncopki9` 159/159;审计 3 扩大过滤器 `b3-r3-be-filter.log` 436 tests/27 suites 0 失败,`b3-r3-be-repeat.log` 382×20 shuffle 0 失败(seed 49853–49855);审计 4 FE 74/74。
- 红证据:审计 1 10/10(F-5 SIGSEGV、F-9 ANSI 未报错、F-10 窗口聚合未报错等);审计 2 BE 8/8、FE 10/10;R3a 超时 900 返回 124(报告认可的超时红,`/tmp/b3-r3-r3red.log`)、R3b 树深断言 1 Failure(`/tmp/b3-r3-r3b.log`);N31 两条 FE 红(F-7 数组访问分支、名单一致性)已完成并恢复核对。
- FE:N35 受影响子集 7655 tests,唯一失败 `DictionaryCacheSinkTest` 为环境 DNS(`no-such-host.invalid` 被解析成 198.19.4.105),文件与基线逐字节相同,非本批引入。

### harness 与故障注入
- 审计版四组 **全部 PASS**(`/tmp/b3-r4i-*`,952 探针/32 组,schema 21/0/0 与 ans i=true 20/1/0):
  - `ansi_coercion` 3.5/4.2 `p63 a7 e4`(ansi=false)、`p28 a5 e41` / `p28 a6 e40`(ansi=true);
  - `ansi_errors` 3.5 `p53 a0 e6` / 4.2 `p55 a1 e3`(false);3.5 `p13 a2 e44` / 4.2 `p15 a1 e43`(true);
  - `ansi_short_circuit` 两版 `p26 a0 e0`(false)、`p17 a0 e9`(true),**0 allowlist**。
- `ansi_err_15`(`decimal(38,0)+1`)两版 ansi=true 均报 `NUMERIC_VALUE_OUT_OF_RANGE`。
- 故障注入:`may_raise_error()` 恒 false 时 BE 单测 2 条失败、`ansi_sc_02..08` 等探针重新报错(`/tmp/b3-fi-probe.log`);恢复后二进制 sha256 `d884dc2b…` 与审计版逐字节一致。
- `agg_decimal_div` 8 行与 `cast_s2_date/timestamp` 8 行在 R1/R5 修复后过期,复测一致后删除,allowlist 691→**1258 行**(其中 3.5/4.2 × ansi=false/true 各 304/313/317/324 行;前缀 `phase2-T3:` 16、`phase2-later:` 60、`pre-existing:` 26、`N-I6 guard:` 4、其余 1152)。

### `run.py` 工具改动与反例(N18)
1. `side=schema` 支持:schema-only 差异单独登记,值探针 stale 检查跳过。反例:语义仍不同的 schema(如 `schema_pmod_string` 值侧为 spark、schema 侧 double)在未加 schema 条目时依旧失败,不会因该支持自动通过。
2. schema 匹配补传 `ansi` 参数:否则 ansi=true 的 schema 行匹配不到。反例:未登记的 ansi=true schema 差异仍报 `[SCHEMA FAIL]`。
3. `normalize_error` 归一化 `#<id>`、`Task N in stage X.Y`、`stage X.Y`、`TID N`。反例:错误类不同(`ansi_err_12/13` 的 3.5 `REMAINDER_BY_ZERO` vs `DIVIDE_BY_ZERO`)归一化后仍判 diff 并登记 allowlist,不会放行。

### 原生文件改动清单
- BE:`be/src/exprs/function_context.cpp` — 1 个 include + `set_error` 开头 5 行钩子(判断线程局部抑制守卫,命中则记录并返回);`nullable_aggregate.h` 零 diff;`expr.h/.cpp` 新增 `may_raise_error`/`subtree_is_nondeterministic`(均为 Spark 子树判定,原生恒 false);`array_element_expr.cpp` 的 `may_raise_error` 只在 `spark_array_access` kind 1/3/4/5 为真(Trino 的 `_check_is_out_of_bounds` 不算)。
- FE:`ScalarOperatorEvaluator`(import + 5 行,`fold` 非 Spark 名立即 null)、`QueryAnalyzer`(import + PIVOT 条件按方言门控)、`CollectionElementOperator`(`sparkArrayAccess==0` 时保持旧哈希)、`FunctionCallExpr`(不再清 Spark 两个字段,原生恒空)、`FunctionSet`(新增 4 个常量,不改豁免名单)、`ExpressionAnalyzer`(`syncWithChildren` 仅在 Spark 上下文)、`FunctionAnalyzer`/`DecimalV3FunctionAnalyzer`(pinned 参数按家族绑定)。

### §2 e2e 原文与 §1 实现备忘
- 改动前 e2e:`1/0` 报 `ERROR 1064 ... Division by zero`(无类);`SET spark_ansi_enabled=true` 不置 sql_mode 位。改动后 `[DIVIDE_BY_ZERO] ... : BE:<id>`。
- §1.2 整数 `+ - *`:FE 按较宽类型定型,BE `spark_add/subtract/multiply`(LEGACY 无符号回绕/ANSI 两阶段溢出/TYY NULL),LEGACY 整数 sum 保留原生(仅 ANSI/TRY 改写)。
- §1.3 一元负/abs 走 `spark_negate/spark_abs`;SPEC 与 §3.2 函数表的偏差:额外实现了 `spark_cast_decimal`、`spark_divide`/`spark_int_divide`/`spark_remainder`、字符串转换族、`spark_to_date/timestamp/unix_timestamp/make_date`、`spark_parse_url/conv/round`,DECIMAL `+ - *` 以"原生运算 + `spark_decimal_check`"实现,`spark_pmod/conv/round` 增加 `eval_mode` 参数;`try_to_number`/`try_make_timestamp` 按 N4 不纳入。

### 规格更正与行为变化
- 带格式串 `to_date`/`to_timestamp` 解析失败是 `CANNOT_PARSE_TIMESTAMP`(非 §1.10 的 `CAST_INVALID_INPUT`);整数 `avg` 两种模式都不报错,原"整数 avg 溢出报错"不成立;`x IN ()` 两版 Spark 都 ParseException,规格 §7 T3-5 与用户故事 13 作废;`%`/`pmod` 除零 3.5 是 `DIVIDE_BY_ZERO`,本批按施工说明统一用 4.2 的 `REMAINDER_BY_ZERO` 并 allowlist。
- R5 行为变化(接受,均 Spark 行为):带时区时间戳换算到会话时区、DST 空档前移、仅时间字符串合法且日期取执行日。

### 范围外发现/未决
- `analyzeOrderByClause` 丢弃 `analyzeExpression` 返回值(子查询 ORDER BY 的 cast 可能留未分析节点);简单 CASE 急切路径用 `when_columns[0]->size()` 当行数(上游原有,phase2-later)。
- DECIMAL 结果精度(如 `1+1.5` decimal(11,1) vs Spark decimal(3,1))按 phase2-later;原生 DECIMAL cast 不查目标精度;`conv` radix TINYINT 时 258→2;指数 >400 当语法错误;视图内裸字面量/折叠 NULL 丢 DECIMAL 类型(第 5 批);数值常量转 DECIMAL 不折叠影响裁剪(D7);`string_to_decimal` 分配未改(R16);D8 带符号年份:`cast('-2020-01-01' as date)` 3.5 得 2021-01-01、4.2 得 -2020-01-01,SR NULL;D4 滑动窗口溢出标志粘住;D3 sum 精确判定与 addExact 不完全等价;R6/R13 按决定不改。
### 性能
- 按 N25/N26/N27 方法待测 14 格(6 查询 × LEGACY/ANSI + DECIMAL 除法格 + ANSI 无错 CASE),需 `vmstat 1 10` 的 `id` 平均 ≥90%;最近一次 76.3%,窗口未开。此前两次作废数据仅供方向:LEGACY 多格 ≤1.05,ANSI 6 格约 1.08–1.28。
- 下一步:窗口达标后测性能并补入本节;等审查意见整改后再提交(三个提交),提交后做原生子集回归。

## 08:05 性能 14 格:测后空闲 88.2%(作废边缘),profile 基本持平;发现 FE 规划开销
- 进度:99%,当前步骤:性能复核
- 已读 notes 到:N42(N42:有条件通过,只差性能;测完达标按收尾流程自动提交与原生回归;补"WHERE 短路仅 OLAP 扫描成立"边界)。
- 测量(开测前 idle≥90%,42 次 A/B×21):
  - LEGACY 外层比值:sum_ab 0.90、sum_a 1.04、CASE 0.98、and_pred 1.18、gsum 1.05、gavg 1.06、dec_div 3.41;
  - ANSI 外层比值:sum_ab 1.12、sum_a 1.17、CASE 1.45、and_pred 1.19、gsum 1.27、gavg 1.03、dec_div 3.49;
  - **profile ExecutionTime(LEGACY,Spark/默认)**:sum_ab 93.6/99.2(0.94)、sum_a 59.3/53.7(1.10)、CASE 72.4/75.6(0.96)、and_pred 29.0/30.4(0.95)、gsum 206.9/246.9(0.84)、gavg 207.5/217.8(0.95)、**dec_div 888.0/886.6(1.00)**;`SELECT 1` 16.68/16.61ms(相等)。
  - 测后 `avg_idle=88.2%` <90%,按 N41 本轮严格作废,需在稳定窗口复测(含 ANSI profile)。
- **需要决定**:`dec_div` 外层 3.4× 来自 FE 规划(执行相同,约 2.2s/次),属 Spark 方言把 DECIMAL 除法改写成 `spark_decimal_divide` 的分析开销;N33 门禁只看 profile,但用户可感知,请决定是否作为已知性能问题登记或交审计代理优化。
- 下一步:等下一个 idle≥90% 窗口补测 ANSI profile 与 14 格复核;达标后按 N42 提交与原生回归。

## 08:07 性能门禁通过;三个提交完成;基线回归进行中
- 进度:99%,当前步骤:原生回归
- 已读 notes 到:N42。
- **性能(N33 口径)**:窗口有效(`vmstat` 空闲测前 93.7%、测后 96.0%),14 格 `ExecutionTime` 比值全部 ≤1.05:
  - LEGACY:sum_ab 0.871、sum_a 0.958、CASE 0.954、and_pred 0.967(5 次中位数;单次 1.152 为噪声)、gsum 0.917、gavg 1.015、dec_div 0.969;
  - ANSI:sum_ab 0.999、sum_a 0.898、CASE 1.016、and_pred 0.934、gsum 0.950、gavg 0.955、dec_div 0.970;
  - `SELECT 1` 16.68/16.61ms。
  - 发现并记录:`dec_div` 外层 wall 3.4×(执行相同,约 2.2s 为 Spark 方言 FE 规划开销),按 N33 只作参考,列为待决定/已知性能问题。
- **提交**(N42,不 push,前批提交未改写):
  - `1423804f3fc` [Feature] Add the Spark ANSI error variants and lazy evaluation to the backend(36 文件,T3+T4 分段);
  - `769a1bf0b80` [Feature] Rewrite the Spark dialect to the Spark ANSI semantics and lazy evaluation(63 文件,T3+T1+T4 分段);
  - `a9551f66dc6` [Tool] Cover the Spark ANSI error variants and lazy evaluation in the diff harness(4 文件:allowlist 691→1258、ansi_errors/ansi_short_circuit 探针、run.py 三处);
  - 撤回审计 2 为 R15 写的 docs/en 段落(R15 已按 D1 撤回);工作区只剩他人文件。
- **原生回归**:分支侧 FE 受影响子集已在 N35 跑过(7655 tests,唯一失败为环境 DNS,基线逐字节复核);正在容器内构建基线 `19dcb0cfb24`(独立 worktree `/tmp/b3-baseline` 拷入 `/tmp/b3base`)并跑同一子集(`/tmp/b3-baseline-fe.log`)。BE 相关 gtest 分支侧已绿(436 tests + 20 轮乱序)。
- 下一步:基线子集结果对比(只报分支独有失败)→ `test/sql` 原生子集(排除存算分离、外部目录、外部导入源、数据缓存,逐条写理由)。

## 08:22 N43 证据:dec_div 开销在 BE 执行,不是 FE 规划
- 进度:99%,当前步骤:原生回归 + N43 证据
- 已读 notes 到:N43。
- `dec_div` SQL 原文:
  `SELECT sum(cast(a as decimal(18,4)) / cast(nullif(b,0) as decimal(18,4))) FROM spark_t3_perf.big`
- 规划耗时(`EXPLAIN`,只做分析/优化,不执行):默认方言 20–23ms,Spark 方言 31–33ms(约 +10ms),**不是 2.2s**。
- 执行耗时(FE `fe.audit.log`,同一 SQL,多次):
  - 默认方言 `Time=1231/1260ms`,`CpuCostNs=16.6/19.0s`;
  - Spark 方言 `Time=3293/3388/3720/3996/4240ms`,`CpuCostNs=51.0/52.2/59.6/63.9s`;
  - 即 **BE CPU 约 3×、wall 约 3.3×**,按 1e8 行折合每行 CPU 约 166ns → 510–640ns,属于 `spark_decimal_divide`(int256 精确除法+重定标)的逐行成本。
  - 旁证:`EXPLAIN ANALYZE` 的同一条查询 `Time≈944ms,CpuCostNs≈13.6s`(比普通 SELECT 低 4×,profile 路径与普通执行路径不同,该数字不能代表用户体验;已记录此不一致)。
- 结论:N43 里"FE 规划约 2.2 秒"的前提与实测不符;用户可感知的约 2–3 秒在 BE 的 `spark_decimal_divide`。按 N43 不改源码,请审计代理按 BE 方向定位/优化;分支侧重跑 FE 子集与 `dec_div` 外层 wall、`SELECT 1` 等修复交付。
- 其他:基线 FE 子集仍在补构建依赖(`build-support` 已补);`test/sql` 已完成 analyzer/cast/array,其余进行中。

## 08:45 N44–N46 已读:性能门禁重测方案、EXPLAIN 支持交付;基线子集重跑中
- 进度:99%,当前步骤:EXPLAIN 支持编译取红绿(进行中)+ 性能重测准备
- 已读 notes 到:N46。
- **N44 已接受**:N33 的 14 格 profile 作废(EXPLAIN ANALYZE 被 Spark 解析器降级到原生,profile 实为原生对原生);`dec_div` 结论改为 BE `spark_decimal_divide`(与 audit-b3-r5 一致,N43 前提收回);三个提交保留不回退。
  - 重测方法已改为:普通 SELECT + `set enable_profile=true`,取 `last_query_id()` 后 `analyze profile from '<id>'` 读 `ExecutionTime`,并**逐次核对 profile 里 `spark_` 函数出现次数**(出现 0 次的格判无效),同时记录 audit 日志的 `Time`/`CpuCostNs`;14 格 × 21 轮交替,`vmstat` 空闲 ≥90% 才开测。已验证该方法有效:`dec_div` 的 profile `AggExprs: [spark_sum(...)]`、`Expression: [spark_decimal_divide(...)]`,`spark_` 出现 4 类,`ExecutionTime 3s311ms`(证明真实 Spark 计划被执行)。
  - V0–V3 分摊脚本已备好,与门禁同一干净窗口内跑。
- **N45/N46 已接受**:`audit-b3-r6-explain.md` 的 6 个文件已在工作树(`SparkSqlBaseLexer.g4`、`SparkSqlBaseParser.g4`、`SparkAstBuilder.java`、两个测试类、`docs/en/...`)。正在按第 5 节跑:取红(暂存主代码,旧语法下跑两测试类)→ 取绿(重新生成语法,跑 6 个测试类)→ checkstyle。日志 `/tmp/r6-red*.log`、`/tmp/r6-grammar.log`、`/tmp/r6-green.log`、`/tmp/r6-checkstyle.log`。编译/部署与性能测量不重叠,当前没有测量在跑,故先编译部署、后测。
- **原生回归**:
  - 基线 FE 子集前两次失败均为复制遗漏(先缺 `gensrc`,后缺 `java-extensions`——`fe-core/src/main/java/com/starrocks/connector/{share,hadoop}` 是指向 `java-extensions/hadoop-ext` 的符号链接);补齐后第三次构建已进入测试阶段(`/tmp/b3-baseline-fe5.log`),跑完与分支侧 7655 tests 结果对比。
  - `test/sql` 原生子集 17 个目录跑完:11 个通过;6 个失败(`test_agg` 2、`test_agg_function` 3、`test_function` 7、`test_join` 1、`test_json` 5、`test_cte` 1),全部是**环境原因**,不是分支引入:错误文本为 `Table replication num ... Current available backends: [10128], replication_num=3`(单 BE 集群)与 `There is no 100-continue header`(HTTP stream load);这些文件都不用 `sql_dialect`,走的原生方言路径。待基线侧同条件复核后写入结论。
- 取红遇到编译错误并定位:`/m2/repository/com/starrocks/fe-parser/4.1/fe-parser-4.1.jar`(安装时间 08:07)不含本批新增的 `com.starrocks.sql.ast.ParsedDialect`,与 audit-b3-r6 第 5 节命令的前提不符(该 jar 已被别处用非本分支源码覆盖)。为不中断正在跑的基线 FE 子集(它从同一 `/m2` 路径加载类),改用反应堆构建 `mvn -o -pl fe-core -am`(fe-parser 从本工作树编,不写 `/m2`),重跑取红/取绿;日志 `/tmp/r6-red.log`、`/tmp/r6-green.log`。

## 08:52 N46 取红完成:4 个用例全部按预期失败(非编译错误)
- 进度:99%,当前步骤:等取绿 → 提交 → 部署
- 已读 notes 到:N46。
- 取红(暂存 g4 与 `SparkAstBuilder.java`,反应堆构建旧语法):`Tests run: 38, Failures: 3, Errors: 1`:
  - `SparkParserBasicTest.testExplainAnalyzeIsParsedBySpark:307 expected: <SPARK> but was: <STARROCKS>`;
  - `SparkParserBasicTest.testExplainVerboseIsParsedBySpark:318` 同上;
  - `SparkStatementInsertTest.testExplainAnalyzeInsert:121->parseInsert:40` 同上;
  - `SparkParserBasicTest.testExplainOfAnalyzeTableKeepsSparkMeaning:348 ParsingException ... Syntax error at or near 'analyze' (no viable alternative at input 'analyze analyze')`。
  与 audit-b3-r6 第 4 节预期一致(3 个降级为 STARROCKS + 1 个 ParsingException),不是编译错误。
- 另:旧的取红/取绿链里 checkstyle 已跑过(`/tmp/r6-checkstyle.log`,`Total time 04:13`,0 violations);本次链会再跑一次。
- 顺带处理:基线 FE 子集在 `MaterializedViewManyJoinTest` 上挂起(该函数在分支侧只需 26.5s;基线侧 10 分钟无输出、surefire fork 已不存在但 maven 仍在 `ForkStarter.awaitResultsDone` 等待,有 9 条 "Surefire is going to kill self fork JVM"),已停掉该次运行,待本批编译/部署/性能完成后单独重跑基线子集。

## 09:00 N46 取绿/checkstyle 通过,已提交;开始打包部署
- 进度:99%,当前步骤:部署 FE 并跑第 6 节验证
- 已读 notes 到:N46。
- 取绿(反应堆构建,新语法):`Tests run: 86, Failures: 0, Errors: 0` —— `SparkStatementDialectGuardTest` 1、`SparkVersion42ParserTest` 27、`SparkStatementInsertTest` 11、`SparkParserBasicTest` 27、`SparkParserTest` 12、`SparkDowngradeTest` 8;antlr 重新生成无歧义告警。
- checkstyle:`You have 0 Checkstyle violations`,BUILD SUCCESS(4:03)。
- 提交:`175e85bb335 [Feature] Support EXPLAIN ANALYZE and EXPLAIN VERBOSE in the Spark dialect`(6 文件:+93/−3,含两个 g4、`SparkAstBuilder.java`、两个测试类、`docs/en`)。`docs/zh`、`docs/ja`、handbook 里他人的改动未提交。
- 部署进行中:先 `-pl fe-grammar-spark package`,再 `-pl fe-core -am package -DskipTests`(因 `/m2` 的 fe-parser 陈旧,同样用反应堆),两个 jar 拷成 `*.new`、核对 sha256 后停 FE → 替换 → 启动(`/home/app/.claude/jobs/07b0d41c/tmp/deploy-r6.sh`,日志 `/tmp/r6-pkg-grammar.log`、`/tmp/r6-pkg-core.log`)。
- 部署后按第 6 节验证:`EXPLAIN ANALYZE`/`EXPLAIN VERBOSE` 的计划与 profile 里要出现 `spark_` 函数;`EXPLAIN ANALYZE TABLE ... COMPUTE STATISTICS` 保持 Spark 原意;原生方言对照 `spark_` 为 0;再做 `show profilelist` + `analyze profile from` 文本核对。

## 09:06 N46 部署完成、第 6 节验证全部通过;性能重测已开跑
- 进度:99%,当前步骤:N44 14 格重测 + V0–V3 分摊
- 已读 notes 到:N46。
- 部署:fe-core `30890111` 字节 sha256 `a69ee32c…8930fd`、fe-grammar-spark `719151` 字节 sha256 `0237be68…146682`;替换到 `output/fe/lib` 后核对一致;FE 进程 `520956` 启动于 09:04:46,晚于制品时间 09:04;FE 16 秒内可用。
- 第 6 节验证:
  1. `EXPLAIN ANALYZE`(spark) 出现 `spark_sum`、`spark_decimal_divide`、`spark_cast_decimal`(共 7 处),`sql_dialect: StarRocks -> spark`,`ExecutionTime 3s215ms`;
  2. `EXPLAIN VERBOSE` 出现 8 处 `spark_`,结果类型 `DECIMAL128(38,20)` 与 `EXPLAIN EXTENDED` 一致;
  3. `EXPLAIN ANALYZE TABLE spark_t3_perf.big COMPUTE STATISTICS` 报 `Spark SQL syntax is not supported yet: Explain [...]`,未被当成 explain analyze 执行;
  4. 原生对照 `spark_` 0 处,`ExecutionTime 929.471ms`(同一 SQL,Spark 侧 3.2s,差值与 audit-b3-r5 一致);
  5. `show profilelist` + `analyze profile from` 文本里 `spark_cast_decimal`×2、`spark_decimal_divide`×2、`spark_sum`×3。
- 性能重测:空闲 `vmstat` 97.2%(load 7.55 为 N41 所述 runc 噪声),开跑前无构建/测试;脚本 `/home/app/.claude/jobs/07b0d41c/tmp/b3-gate21b.py`(先跑 `b3-v-split.py` 的 V0–V3,再做 14 格 × 21 轮),输出 `/tmp/b3-perf-run.log`、`/tmp/b3-gate21b.out.json`、`/tmp/b3-v-split.json`。

## 09:14 N44 重测完成:14 格全表 + V0–V3 分摊(ANSI 4 格超过 1.05)
- 进度:99%,当前步骤:按 N44 停下,等 BE 优化交付;原生回归继续
- 已读 notes 到:N46。
- 方法(按 N44):普通 SELECT + `SET enable_profile=true` → `last_query_id()` → `ANALYZE PROFILE FROM`;每格 21 轮交替(原生 vs Spark),先 warm-up 一轮再计;profile `ExecutionTime` 取中位数,同时记录 audit 的 `Time`/`CpuCostNs`。每格都核对了 profile 的 `sql_dialect` 归属和 `spark_` 函数出现次数(全部为 0 错误;`legacy:sum_a`、`legacy:and_pred` 的计划里本来就没有 Spark 函数,整数 sum 保留原生路径,已用 `EXPLAIN EXTENDED` 计数 0 佐证)。
- **窗口**:legacy 那次 PRE_IDLE 98.8%;ANSI 重测 PRE 97.0、POST 99.1,WINDOW OK;期间无构建/测试。`SELECT 1` 原生 3ms / Spark 3ms。
- **14 格 `ExecutionTime` 比值(Spark/原生)**:

| 格 | 原生 ms | Spark ms | 比值 | audit Time 比值 | CPU 比值 |
|---|---|---|---|---|---|
| legacy:sum_ab | 97.7 | 83.3 | **0.853** | 0.865 | 0.79 |
| legacy:sum_a | 56.4 | 56.9 | **1.007** | 1.000 | 0.995 |
| legacy:case_ab | 71.9 | 61.9 | **0.862** | 0.857 | 0.805 |
| legacy:and_pred | 30.2 | 30.1 | **0.998** | 0.971 | 0.991 |
| legacy:gsum | 208.5 | 207.3 | **0.994** | 0.990 | 1.017 |
| legacy:gavg | 202.8 | 204.1 | **1.006** | 1.015 | 1.014 |
| legacy:dec_div | 892.5 | 3074 | **3.445** | 3.44 | 3.5 |
| ansi:sum_ab | 100.8 | 112.5 | **1.116** | 1.119 | 1.168 |
| ansi:sum_a | 56.4 | 63.5 | **1.127** | 1.143 | 1.201 |
| ansi:case_ab | 74.7 | 106.9 | **1.432** | 1.403 | 1.544 |
| ansi:and_pred | 30.4 | 30.2 | **0.996** | 1.032 | 1.028 |
| ansi:gsum | 200.6 | 258.4 | **1.289** | 1.293 | 1.195 |
| ansi:gavg | 204.4 | 200.4 | **0.980** | 1.005 | 0.981 |
| ansi:dec_div | 893.4 | 3158 | **3.535** | 3.536 | 3.613 |

  LEGACY 除 `dec_div` 外全部 ≤1.007;ANSI 有 4 格超 1.05:`sum_ab`、`sum_a`、`case_ab`、`gsum`(+`dec_div`)。按 N33/N44,**不改源码**,贴出 profile 后停下,等审计代理优化 BE/ANSI 路径。
- **超门禁格的算子耗时**(`ANALYZE PROFILE` 的 Top Most Time-consuming Nodes,单位 ms):
  - `ansi:sum_ab` exec 123.6:PROJECT 45.4、OLAP_SCAN 66.5、AGGREGATION 41.2;原生 exec 100.9:PROJECT 5.8、OLAP_SCAN 62.6、AGGREGATION 52.3。→ 差值集中在 PROJECT(+39.6),扫描与聚合反而更低。
  - `ansi:case_ab` exec 116.5:PROJECT 53.6、OLAP_SCAN 33.6、AGGREGATION 33.1;原生 exec 74.1:PROJECT 21.0、OLAP_SCAN 32.7、AGGREGATION 22.8。→ PROJECT +32.6、AGGREGATION +10.3。
  - `ansi:sum_a` exec 62.5:OLAP_SCAN 37.9、AGGREGATION 36.3;原生 exec 61.9:OLAP_SCAN 53.9、AGGREGATION 25.1。→ AGGREGATION +11.2(ANSI 的 sum 走 `spark_sum`),扫描无差。
  - `ansi:gsum` exec 261.3:AGGREGATION 249.1、PROJECT 109.1、OLAP_SCAN 67.1;原生 profile 这一格取回失败(3 次),仅 audit 值:exec 200.6。→ 聚合与 PROJECT 同时偏大。
- **`dec_div` 分摊 V0–V3**(3 次中位数,`exec` 为 profile ExecutionTime;project/aggregation 为算子耗时):

| 变体 | 原生 exec(proj/agg) | Spark exec(proj/agg) |
|---|---|---|
| V0 全量:sum(cast(a)/(nullif(b,0))) | 903.8(5.1/865.4) | 3137(3000/90.6) |
| V1 只保留 cast+sum,去掉除法 | 87.8(4.0/53.1) | 1033(960.4/41.7) |
| V2 有除法但无 NULL(b+1) | 761.2(4.8/724.3) | 3109(3000/59.8) |
| V3 有除法但用原生 max | 924.9(5.3/882.0) | 3006(5.5/2000.2) |

  结论(与 audit-b3-r5 的静态推测不同):
  - **A(spark_sum 遇 NULL 逐行回退)不是瓶颈**:V2 去掉 NULL 后 Spark 仍 3109ms、PROJECT 仍 3000ms;Spark 聚合在 V0 只有 90.6ms,比原生 865ms 更低。
  - **B(除法)是主项**:V0 比 V1 多约 2100ms,全部落在 PROJECT;每行约 21ns。
  - **C(cast 的逐行重定标)次之**:V1 的 `spark_cast_decimal` 单独就 960ms(原生同 SQL PROJECT 4ms)。
  - V3 的 PROJECT 5.5ms 而 AGGREGATION 2000ms,说明除法在 max 计划里被融进聚合算子计时,总耗时与 V0 同量级,结论不变。
- 下一步:等审计代理按 B/C(A 可排除)改 BE;期间继续做基线 `19dcb0cfb24` 的 FE 受影响子集(上次在 `MaterializedViewManyJoinTest` 挂起,需重跑)与 `test/sql` 原生子集对比。

## 09:20 完成汇报补条目(N42 已知边界 + `test/sql` 子集排除理由)
- 进度:99%,当前步骤:基线 FE 子集重跑中;等 BE 优化交付
- 已读 notes 到:N46。
- **已知边界(N42)**:WHERE 里的短路只在本批的 OLAP 扫描路径上成立;`values`、外部表等非 OLAP 扫描路径上不成立,由 5a 解决。
- `test/sql` 原生子集(17 个目录):11 个通过,6 个失败均在建表阶段因环境失败——`test_agg`(2)、`test_agg_function`(3)、`test_function`(7)、`test_join`(1)、`test_json`(5)、`test_cte`(1);错误文本为 `Table replication num ... replication_num=3`(本机只有 1 个 BE,`default_replication_num=3`)与 `There is no 100-continue header`(HTTP stream load)。这些文件都不含 `sql_dialect`,失败发生在方言无关的建表/导入路径,与基线对比无意义(基线同环境必同样失败)。
- 未纳入子集的四类及理由:
  1. **存算分离**:需要 CN + 对象存储;本机是单 BE 存算一体集群,无法运行。
  2. **外部目录(catalog)**:需要 Hive/Iceberg/Hudi 等外部 metastore 与服务。
  3. **外部导入源**:需要 Kafka/JDBC 等外部系统。
  4. **数据缓存**:依赖存算分离/本地缓存配置,本机不满足。
  以上与本批 Spark 方言改动无关,留待 CI/专项环境覆盖。

## 09:27 按 N47 重跑 `test/sql` 6 个目录:4 个转绿,2 个目录仍有失败
- 进度:99%,当前步骤:剩余失败在基线上同条件复核
- 已读 notes 到:N47。
- `default_replication_num`:原值 3 → 改为 1(`ADMIN SET FRONTEND CONFIG`,动态生效,确认输出 1);**尚未恢复**,等基线复核跑完再恢复并记录。
- 重跑结果(同一配置 `--config /tmp/sr-sqltest.conf`):
  - `test_agg_function` OK、`test_join` OK、`test_json` OK、`test_cte` OK;
  - `test_agg` 仍有 2 个失败:`test_agg_compressed_key`、`test_agg_with_limit`,都是 `wait_global_dict_ready` 的 `acquire dictionary timeout for 60s`(FE 侧日志显示同一时段其它表的 ColumnDict 能正常收集,如 `table:187667 column:s_1 size:11`);
  - `test_function` 仍有 1 个失败:`test_named_argments` 第 27 条 `select * from TABLE(generate_series(end=>5,start=>2, step = 2))`:R 期望语法错误,实际返回 `['2','4']`。
- HTTP stream load:`test_invalid_json` 的 curl 命令缺 `Expect: 100-continue`(FE `LoadAction` 强制要求);已按同目录 `test_json_check_number_overflow` 的写法在 `test/sql/test_json/{T,R}/test_invalid_json` 补 `--header "Expect: 100-continue"`,重跑后 `test_json` 全绿。这两处改动目前只在工作树,未提交。
- 两个目录的 diff 核对:`git diff 19dcb0cfb24..HEAD -- fe/fe-grammar test/sql` 在原生语法与这两个测试文件上没有改动,理论上基线行为相同;仍按 N47 在基线 FE 上同条件复核(基线 FE 正在打包)。
- 基线 FE 子集上次「挂起」的原因已定位:**不是测试挂起**,而是我在同一 `target` 目录上并行跑了其它 maven 构建——`auto-clean` 删掉/重写了正在跑的 surefire fork 所依赖的目录,导致类加载失败、`ForkStarter.awaitResultsDone` 一直等。本次重跑再次证实(日志出现 class 加载错误,`MaterializedViewMultiJoinTest.beforeClass` 失败)。已停掉该次运行;之后基线侧任何构建/测试严格串行:先 `package`(基线 FE 制品),再单独跑单元子集,期间不碰 `/tmp/b3base/fe/fe-core/target`。

## 09:34 N47 剩余 `test/sql` 失败已在基线复核:三个都是基线同样失败,没有分支独有失败
- 进度:99%,当前步骤:基线 FE 单元子集单独重跑
- 已读 notes 到:N47。
- 基线 FE 构建:在 `/tmp/b3base`(基线 `19dcb0cfb24`)用 `mvn -o -pl fe-core -am package -DskipTests` 打包出 `fe-core-4.1.jar`(sha `b40c6adbc9b35f64d81dc52215bf15b2e7cada2e885d1c28c466348b3f4d1ae3`,30581203 字节);`fe-grammar-spark` 不在 `-am` 反应堆内,且这三个用例都走原生方言,故只替换 `fe-core`,语法 jar 保持分支版本。
- 只替换 `fe-core` 并重启 FE(基线 FE 09:31 起来,可正常重放镜像/日志),跑三个仍失败的用例,再换回分支 `fe-core`(sha `a69ee32c…8930fd`),FE 09:33:29 重启完成:

| 用例 | 分支 FE | 基线 FE | 结论 |
|---|---|---|---|
| `test_agg/test_agg_compressed_key` | 1 failure(`acquire dictionary timeout for 60s`) | 1 failure(同一断言) | 基线同样失败,非分支引入 |
| `test_agg/test_agg_with_limit` | 1 failure(同上) | 1 failure(同上) | 同上 |
| `test_function/test_named_argments`(第 27 条 `step = 2`) | 1 failure(期望语法错误,实际 `['2','4']`) | 1 failure(完全相同) | 同上 |

  → `test/sql` 原生子集在分支上没有独有失败。
- `default_replication_num`:原值 3 → 09:17 改为 1 → 基线 FE 重启后动态配置回落到默认 3(该配置不持久化);复核后确认当前值 **3**(与原始一致),另执行了一次 `ADMIN SET ... = 3` 作显式恢复。
- 分支 FE 已恢复,`default_replication_num=3`;基线 FE 单元子集(`/tmp/b3-baseline-fe7.log`)现在单独跑,期间不再对 `/tmp/b3base` 做任何构建。

## 09:38 N48 已读:test_json 本地补头已恢复;r7 性能改动已交付到工作树
- 进度:99%,当前步骤:等基线 FE 子集跑完后编译/tests r7 的 BE 改动
- 已读 notes 到:N48;同时收到 `audit-b3-r7-perf.md`(09:37:54 写入)。
- `test/sql/test_json/{T,R}/test_invalid_json` 的 `Expect: 100-continue` 是本地测试运行补丁,已用 `git checkout -- test/sql/test_json` 恢复原样;记录:**本地补这个请求头后 `test_json` 全绿**(12 个用例),补头内容与同目录 `test_json_check_number_overflow` 一致,未提交、不留工作树。
- r7 改动已在工作树:`be/src/exprs/spark_math_functions.{h,cpp}`、`be/src/exprs/agg/spark_integer_sum.h`、`be/test/exprs/spark_ansi_functions_test.cpp`(P1–P6、7 条 `SparkAnsiPerfPathTest`、两个 BE_TEST 计数器)。按报告 §4:BE UT 用扩充过滤器 + `--gtest_repeat=20 --gtest_shuffle`;取红用计分器与变异两种方式;Release 构建后核对 `setle/setge` 向量化;部署后按 N44 方法重测 14 格。
- 为避免 CPU 争抢导致基线 FE 单元子集出现假失败,**BE 编译排在基线子集完成后**(当前 `/tmp/b3-baseline-fe7.log` 仍在 checkstyle/编译阶段)。

## 10:12 新增独立性能主机 c6-wn0:固定部署脚本就绪,SR 已起、后端 Alive
- 进度:99%,当前步骤:远端建 `spark_t3_perf.big` 1e8 行;本地基线 FE 子集继续
- 已读 notes 到:N49。
- 人提供 c6-wn0(ssh 互信,`/usr/java/jdk17.0.17`,`/usr/local/devstack` 以相同路径 NFS 共享;该机无编译环境,只部署)。部署脚本固化为 `drafts-p2/deploy-c6wn0.sh`:打包 FE/BE 制品 → rsync 到 `/opt/cluster/starrocks` → 写远端 conf(`meta_dir=/opt/cluster/starrocks/fe/meta`,`storage_root_path=/opt/cluster/starrocks/be/storage`,FE 8030/9030/9010/9020,BE 9060/9050/8060/9070/`be_http_port=18040`,远端 8040 被别的服务占用;`priority_networks=192.168.168.0/24`)→ 停旧进程 → 起 BE/FE → 本机校验 FE、注册 backend、等 Alive。
- **glibc 兼容**:本地构建镜像是 `starrocks/dev-env-ubuntu:4.1.7`(Ubuntu 22.04.5,glibc 2.35,gcc 14.3),c6-wn0 是 Rocky Linux 9.8(glibc 2.34)。`objdump` 确认 `starrocks_be` 只多要求一个 `hypot@GLIBC_2.35`(第三方 `.so` 都 ≤2.34)。`LD_PRELOAD` shim 无法绕过加载器的版本需求检查,改用**把构建容器的 glibc 2.35 运行库放到 NFS 共享路径 `/usr/local/devstack/sr-glibc235/lib`,BE 由该 loader 启动**:`be/lib/starrocks_be.real` 是真实二进制,`be/lib/starrocks_be` 是脚本生成的 exec 启动器(带 `$LD_LIBRARY_PATH` 以便 JVM/jemalloc 可见),部署脚本自动生成。
- 验证:远端 FE `a69ee32c…`(r6 版)、`fe-grammar-spark` `0237be68…`、BE `54873ba0…`;`show backends` 中 BackendId 10001 `192.168.168.157` **Alive=true**(10:10:16)。
- 脚本踩坑并修正:停机等待不能再用 `pgrep -f`(会匹配 ssh 自身的命令行,永远等不到退出),改为按 `fe/bin/fe.pid`、`be/bin/be.pid` 判定;`--info=progress2` 输出同步进度;BE 启动失败会打印 `be.out`。

## 10:18 N50 换机基线(c6-wn0,当前 HEAD 制品)14 格完成
- 进度:99%,当前步骤:等本地基线 FE 子集结束后编译 r7 BE;之后用同一脚本部署并重测
- 已读 notes 到:N50。
- 造数 SQL 与核对结果:
  `INSERT INTO spark_t3_perf.big SELECT x % 1000000, (x % 1000000 * 7) % 1000 FROM TABLE(generate_series(1, 100000000)) t(x)`
  本机与 c6-wn0 均为 `count=100000000`、`min(a)=0`、`max(a)=999999`、`min(b)=0`、`max(b)=999`、`count(distinct a)=1000000`;表结构同为 `DUPLICATE KEY(a) DISTRIBUTED BY HASH(a) BUCKETS 32`、`replication_num=1`。
- 制品核对:c6-wn0 的 `fe-core-4.1.jar` `a69ee32c…`、`fe-grammar-spark-4.1.jar` `0237be68…` 与本机相同;BE 为本机二进制 `strip` 后结果,本机 `strip -o` 复算 sha `54873ba0…` 与远端一致。进程启动时间(FE 10:09:10、BE 10:10:12)晚于制品同步时间(BE 10:10:04)。
- 窗口:c6-wn0 `vmstat` PRE 99.8%、POST 98.2%,WINDOW OK;`SELECT 1` 原生/spark 约 42–44ms(含网络往返,只作参考)。
- **换机基线(profile `ExecutionTime`,21 轮交替)**:

| 格 | 原生 ms | Spark ms | 比值 |
|---|---|---|---|
| legacy:sum_ab | 123.7 | 108.6 | 0.878 |
| legacy:sum_a | 73.6 | 72.5 | 0.984 |
| legacy:case_ab | 93.9 | 85.1 | 0.906 |
| legacy:and_pred | 37.9 | 38.0 | 1.005 |
| legacy:gsum | 206.1 | 207.7 | 1.008 |
| legacy:gavg | 207.4 | 211.1 | 1.018 |
| legacy:dec_div | 899.2 | 3065 | 3.409 |
| ansi:sum_ab | 114.1 | 124.7 | 1.093 |
| ansi:sum_a | 72.3 | 79.2 | 1.096 |
| ansi:case_ab | 95.0 | 120.0 | 1.264 |
| ansi:and_pred | 36.6 | 36.3 | 0.991 |
| ansi:gsum | 208.9 | 255.9 | 1.225 |
| ansi:gavg | 211.2 | 214.1 | 1.014 |
| ansi:dec_div | 898.1 | 3115 | 3.469 |

  每格 `spark_errors`/`native_errors` 均为 0,`spark_dialect_ok`/`native_dialect_ok` 均 true;`plan_spark_fns`(EXPLAIN EXTENDED)与 profile 计数一致(LEGACY `sum_a`、`and_pred` 计划本来无 Spark 函数)。
- 与本地同轮对比:ANSI 四格在 c6 为 1.093/1.096/1.264/1.225,本地为 1.116/1.127/1.432/1.289,同趋势、量级略低;LEGACY 均在 1.02 以内;`dec_div` 两地同为 3.4–3.5。r7 门禁将以 c6-wn0 上这一轮为对照。

## 11:57 基线 FE 受影响子集完成:7892 tests / 1 failure,与分支同一条,无分支独有失败
- 进度:99%,当前步骤:r7 Release 构建 → 部署 c6-wn0 → 重测
- 已读 notes 到:N50。
- 基线 `19dcb0cfb24`(`/tmp/b3base`,Release UT 构建完成后单独跑,`forkCount=4`):`Tests run: 7892, Failures: 1, Errors: 0, Skipped: 28`;唯一失败是 `DictionaryCacheSinkTest.testResolutionIsIdempotentAndFallsBack:75`(本机 DNS 会把 `no-such-host.invalid` 解析到 198.19.4.105,与分支侧完全相同的环境问题)。
- 分支侧同子集(N35 时的结果):`Tests run: 7655, Failures: 1, Errors: 0, Skipped: 28`,失败用例完全相同。→ **分支没有独有的单元测试失败**。
- 类清单差异:`/tmp/b3base` 505 个类、分支 558 个类,基线侧没有分支缺失的类(差异全部为本批新增的 Spark 测试类);测试数 7892 vs 7655 的差别来自类清单与参数化方式,不是失败项。
- 教训(已记):基线目录的构建/测试必须严格串行,之前那次"挂起"和 `MaterializedViewMultiJoinTest.beforeClass` 失败都是同一 `target` 目录被并行构建改写导致。

## 12:08 N51 补用例完成:M1 已能让新用例变红
- 进度:99%,当前步骤:恢复源码后重跑全绿 + 20 轮乱序;Release 构建中
- 已读 notes 到:N51。
- 新增 `SparkAnsiPerfPathTest.checkedIntegralKernelSubtractOnColumnsMatchesTheExactResult`:两个操作数都是**列**(非恒定,走向量化 kernel),INT 与 BIGINT 各 5 组:`0 - MIN`、`MIN - 1`、`MIN+1 - 1`、`MAX-1 - (-1)`、`MAX - (-1)`;LEGACY 断言回绕值,ANSI 断言 `ARITHMETIC_OVERFLOW`,TRY 断言只把溢出行(0/1/4)置 NULL。
- 绿:suite 8 条全通过(含新用例,86ms)。
- 红:重放 M1(减法溢出字改成加法字)后,`checkedIntegralKernelSubtractOnColumnsMatchesTheExactResult` **FAILED**(row 4 断言失败),其余 7 条通过 → 减法路径现在有覆盖。替代变异 M1b(窄类型去掉符号扩展异或)照旧保留在报告里。
- 源码已恢复并 `cmp` 校验(`MUTATION` 标记计数 0);由于 Release 构建期间曾出现 M1 短暂落盘,构建完成后会再次增量重编 `spark_math_functions.cpp` 再部署,确保制品对应最终源码。

## 12:26 r7 部署到 c6-wn0 并重测 14 格:D2 触发(gsum 1.207),dec_div 回到 1.00
- 进度:99%,当前步骤:按 N49 贴数据停下等 D2 决定;同时补 harness 复核
- 已读 notes 到:N51。
- **部署**:`deploy-c6wn0.sh` 修了三处运行期问题后才成功——① rsync `--delete` 未在传输侧排除 `meta/`、`storage/`,把远端 FE 元数据和 BE 存储删掉过(已加排除,数据已重建);② BE 真实进程的 `comm` 是 loader 名 `ld-linux-x86-64`,按进程身份停止/检查要用 `comm=="ld-linux-x86-64" && args 含 starrocks_be.real`;③ 陈旧 pid 文件会导致重复启动 FE。最终状态:单一 BE/FE(12:18:38/12:18:39 启动),Backend `Alive=true`,BE 制品 sha `44ad0098…`(与本机 strip 复算一致),FE jar sha 与本地一致。
- **c6-wn0 r7 vs 换机基线(profile `ExecutionTime` 中位数,21 轮交替)**:

| 格 | 基线比值 | r7 比值 | r7 Spark ms | r7 原生 ms |
|---|---|---|---|---|
| legacy:sum_ab | 0.878 | 0.900 | 109.6 | 121.8 |
| legacy:sum_a | 0.984 | 0.987 | 75.6 | 76.6 |
| legacy:case_ab | 0.906 | 0.878 | 87.4 | 99.5 |
| legacy:and_pred | 1.005 | 1.037 | 39.2 | 37.8 |
| legacy:gsum | 1.008 | 1.001 | 209.0 | 208.9 |
| legacy:gavg | 1.018 | 0.997 | 216.8 | 217.5 |
| legacy:dec_div | **3.409** | **0.988** | 895.1 | 905.6 |
| ansi:sum_ab | 1.093 | **1.024** | 120.8 | 118.0 |
| ansi:sum_a | 1.096 | **1.025** | 74.1 | 72.3 |
| ansi:case_ab | 1.264 | **0.999** | 93.4 | 93.5 |
| ansi:and_pred | 0.991 | 1.020 | 37.4 | 36.7 |
| ansi:gsum | 1.225 | **1.207** | 250.3 | 207.4 |
| ansi:gavg | 1.014 | 0.990 | 212.1 | 214.3 |
| ansi:dec_div | **3.469** | **1.000** | 907.3 | 907.5 |

  窗口 PRE 97.8 / POST 99.2,WINDOW OK;每格 `spark_errors`/`native_errors` 为 0,dialect 校验通过。
- **D3 未触发**:`dec_div` 两模式均 1.00,不在 1.05–1.15。
- **D2 触发**:`ansi:gsum` 仍 1.207(基线 1.225)。补充实测(`EXPLAIN ANALYZE`,3 次):原生 `ExecutionTime` 197.8/220.0/226.0ms、`AGGREGATION` 163.9/186.9/188.5、`PROJECT` 80.0–89.2;ANSI `ExecutionTime` 261.5/265.1/271.2ms、`AGGREGATION` 232.0/238.7/240.2、`PROJECT` 91.0–100.6。差值主要集中在 AGG(~50ms,`spark_sum` 分组状态 48B + 包装器逐行开销,P6 已去掉每行模式判断),PROJECT 约 +10ms。要进 1.05 需要 P7(压缩状态、去掉指针缓冲),按 N49 停下,等需求负责人提交给人决定。

## 12:31 N53 两项证据齐备:制品对应最终源码,行为核对通过
- 进度:99%,当前步骤:14 格重测(证据后)+ 本地 harness 四组;D2 数据已备
- 已读 notes 到:N53。
- **证据 1(对象时间)**:补编前发现 `build_Release/.../spark_math_functions.cpp.o` 是 **03:51:46 UTC**,早于源码恢复 04:07:27 UTC(Release 构建在变异期间已编过该 TU,恢复后 make 未重编)。处理:先在 `build_Release` 增量重编;中途遇到 `/workspace` 磁盘 100%(`ar` 报 No space left),删掉误建的 `be/ut_build_ASAN`(27G)后重链成功。现 `.o` = **04:25:53 UTC**(晚于 04:07:27),`output/lib/starrocks_be` = 04:27,并拷回 `output/be/lib`(sha `d5dc80e0…`)。
- 交叉证明:补编后的二进制与部署到 c6-wn0 的二进制 sha 完全相同(`d5dc80e0…`,strip 后 `44ad0098…` 与远端一致),说明此前部署的制品同样对应最终源码;但按 N53 仍以补编流程为准。
- **证据 2(c6-wn0 行为核对,ANSI/TRY,列×列)**:建 `spark_t3_perf.sub_probe(a int,b int)`,插入 `(-2147483648,1),(-2147483647,1),(1,1)`:
  - ANSI:`SELECT a - b` → `ERROR ... [ARITHMETIC_OVERFLOW] overflow: BE:10001`;
  - TRY:`SELECT try_subtract(a,b)` → `NULL`、`-2147483648`、`0`。
  即被 M1 改坏的减法溢出路径在部署制品上是正确的。
- 14 格重测已按 N53 证据顺序重跑(`/tmp/b3-c6-r7b.log`);本地集群也已换成 r7 BE(12:29:33 启动,Backend LastStartTime 12:29:38),harness 四组正在跑。

## 12:36 r7 验证收尾:harness 四组 PASS;14 格仅 `ansi:gsum` 1.192 超门禁(D2)
- 进度:99%,当前步骤:按 N49 停下等 D2 决定(提交暂缓)
- 已读 notes 到:N53。
- **本地集群**已换 r7 BE(`output/be/lib/starrocks_be` = 04:27 制品,12:29:33 启动,Backend LastStartTime 12:29:38,Alive=true)。
- **harness 四组**(950/952 探针 × 32 组,本机 r7 集群):Spark 3.5 ansi=false / ansi=true、Spark 4.2 ansi=false / ansi=true,**全部 `RESULT: PASS`**(EXIT=0,日志 `/tmp/b3-r7-h-{3.5,4.2}{false,true}.log`),与 r4i 基线一致,无新增 allowlist 变更。
- **r7 版 14 格(N53 证据之后重测,窗口 98.9→98.0,21 轮交替)**:

| 格 | 换机基线 | r7 | 判定 |
|---|---|---|---|
| legacy:sum_ab / sum_a / case_ab / and_pred | 0.878/0.984/0.906/1.005 | 0.883/0.987/0.898/1.026 | PASS |
| legacy:gsum / gavg | 1.008/1.018 | 0.983/1.012 | PASS |
| legacy:dec_div | 3.409 | **0.992** | PASS |
| ansi:sum_ab / sum_a | 1.093/1.096 | **1.003/1.003** | PASS |
| ansi:case_ab | 1.264 | **1.043** | PASS |
| ansi:and_pred / gavg | 0.991/1.014 | 0.995/1.001 | PASS |
| ansi:gsum | 1.225 | **1.192** | **超 1.05(D2)** |
| ansi:dec_div | 3.469 | **1.010** | PASS(D3 未触发) |

  13/14 格达标;`ansi:gsum` 差值主要在 `spark_sum` 分组 AGG(约 +50ms),需 P7(压缩状态、去指针缓冲)才能进 1.05。
- 待决定:**D2** —— 是否做 P7;否则记 `ansi:gsum` ≈1.19 为已知边界。提交按 N49 等 D2 决策后进行(只提交 `audit-b3-r7-perf.md` 第 7 节 4 文件 + N51 新用例)。

## 16:52 r8 补丁已应用:取红/全绿/20 轮乱序完成;Release 构建中
- 进度:99%,当前步骤:Release 构建 → dry-run → 部署 → harness → 14 格
- 已读 notes 到:N57。
- r7 提交:`1f2f978f860 [Enhancement] Speed up the Spark ANSI integer and DECIMAL paths in the backend`(4 文件,含 N51 列×列减法用例);之后 `git apply drafts-p2/patch-b3-r8-sum.diff` 成功(5 文件,+778/−130)。
- 本机与容器都没有 `clang-format` 二进制,**无法执行报告第 5 节第 1 步的 `clang-format --dry-run`**;已人工核对 `aggregate_resolver_others.cpp:88-90` 的续行对齐,其余为补丁自带格式。
- **取红**(每轮结束都恢复并 `cmp`/计数核对):
  - RED A:`SparkIntegerSumState` 恒用 int128 状态 → `integerSumNarrowStateIsCompact` **FAILED**(期望 32,实际 48),其余 14 条通过;
  - RED B:只撤回 `spark_nullable_aggregate.h` → `groupedBatchHandsTheAggregatorStatesToTheNestedBatch` **FAILED**(`spark_sum_test.cpp:462`,`states.data()` 指针不符),其余 13 条通过;
  - 变异组 R3(①加法进位符号、⑩减法进位符号、⑦merge 走 int64、⑧serialize 写回绕值)→ 29 条中 4 条失败:`MatchesAnInt128Reference`、`CrossesTheLongRangeAfter2To32Rows`、`MergeOfTwoPartialsIsExact`、`SerializeRoundTrip`;
  - 变异 R4(⑤去掉 add 的 hi 进位)→ 4 条失败:`MatchesAnInt128Reference`、`Crosses...`、`WindowRetractKeepsTheExactSum`、`GroupedBatchKeepsEveryGroupExact`;
  - 恢复后 `MUTATION` 计数 0。
- **全绿**:扩充过滤器 **451 个用例 0 失败**(397 + 54);**20 轮乱序**:5 个二进制 × 20 轮 = 100 次重复,0 失败,seeds 26970–26974。
- Release 增量构建进行中;完成后按 N54 先对本机与 c6-wn0 的 rsync 做 `--dry-run` 删除清单核对,再部署、跑 harness 四组、重测 14 格。

## 17:22 r8 部署与实测:13 格 ≤1.05,`ansi:gsum` 1.099 仍超门禁,按 N57 停下
- 进度:99%,当前步骤:贴 r8 数据停下,等需求负责人(gsum 是否再做/接受)
- 已读 notes 到:N58。
- **N58 对象时间证据**:`build_Release/src/exprs/CMakeFiles/Exprs.dir/agg/factory/aggregate_resolver_others.cpp.o` = **08:59:00 UTC**,晚于最后一次变异恢复(`spark_integer_sum.h` = **08:49:44 UTC**);另有 14 个依赖该头的 `.o` 晚于恢复时间;`starrocks_be` 09:12:25 UTC。`spark_sum` 为 header-only,没有独立 TU。
- **N54 dry-run**:`deploy-c6wn0.sh --dry-run` 对远端 FE/BE 的删除清单均为 **(nothing)**;正式部署后 FE jar 未变,BE `starrocks_be.real` sha `ed8ae1e4…` 与本机 `strip -o` 复算一致,`spark_t3_perf.big` 仍为 1e8 行。
- **本机**:BE 17:13:20 启动,Backend LastStartTime 17:13:24,Alive。
- **harness 四组**(本机 r8):Spark 3.5/4.2 × ansi false/true,每组 952 探针 × 32 组,**全部 `RESULT: PASS`**,与上次一致,allowlist 未改。
- **c6-wn0 14 格(r8,窗口 98.9%→99.1%)**:

| 格 | r7 | r8 | 判定 |
|---|---|---|---|
| legacy:sum_ab / sum_a / case_ab / and_pred | 0.883/0.987/0.898/1.026 | 0.854/0.978/0.917/0.969 | PASS |
| legacy:gsum / gavg | 0.983/1.012 | 0.993/0.975 | PASS |
| legacy:dec_div | 0.992 | 0.987 | PASS |
| ansi:sum_ab / sum_a | 1.003/1.003 | 0.991/1.038 | PASS |
| ansi:case_ab | 1.043 | 0.980 | PASS |
| ansi:and_pred / gavg | 0.995/1.001 | 0.938/1.011 | PASS |
| ansi:gsum | 1.192 | **1.099** | **仍超 1.05** |
| ansi:dec_div | 1.010 | 1.022 | PASS |

  `gavg` 单独看:0.975(LEGACY)、1.011(ANSI),经新包装器后无回归。`ansi:gsum` 由 1.192 降到 1.099,仍高于 1.05。
- **N58 行为核对(c6-wn0,INT 列)**:
  - 先试 `TABLE(generate_series(1,4400000000))`:Spark 解析器不支持 `TABLE(...)`,**降级为原生解析**,得到的是原生 `sum` 的回绕值(8997816024709551616),该次不作为证据;
  - 改为 44 个 `UNION ALL` 分支(44×1e8 行 INT_MIN,总和约 −9.45e18):ANSI `sum(a)` → **`[ARITHMETIC_OVERFLOW] overflow: BE:10001`**;`try_sum(a)` → **NULL**。
- 按 N57:"14 格全部不超过 1.05 才提交;gsum 仍超过就贴数据后停下" → **r8 暂不提交**,等需求负责人/人决定。

## 17:26 N59 回复:行为核对的计划确认;.o 时间补齐
- 进度:99%,当前步骤:等 gsum(1.099)决定
- 已读 notes 到:N59。
- **`TABLE(generate_series(...))` 在 Spark 方言下不可用**:`EXPLAIN EXTENDED ... FROM TABLE(generate_series(1,4400000000))` 直接报 `SparkUnsupportedException: Spark SQL syntax is not supported yet`,随后降级到原生解析;原生的 `sum` 没有 ANSI 检查,所以第一次得到的是回绕值(8997816024709551616),该次不作为证据。
- **实际采用的做法(不落 4.5e9 行、流式)**:建 1e8 行 INT_MIN 的小表 `spark_t3_perf.min_int`,查询用 44 个 `UNION ALL` 分支(44×1e8 行,总和约 −9.45e18)。`EXPLAIN`/`EXPLAIN EXTENDED` 确认计划为 `spark_sum(46: spark_sum, 1)`(ANSI 模式参数为 1),**走的是 Spark 方言的 `spark_sum`**。
- 行为结果:ANSI `sum(a)` → `[ARITHMETIC_OVERFLOW] overflow: BE:10001`;`try_sum(a)` → `NULL`。
- **N58 的 `.o` 时间(补齐)**:`aggregate_resolver_others.cpp.o` = **08:59:00 UTC**;最后一次变异恢复的 `spark_integer_sum.h` = **08:49:44 UTC**;`starrocks_be` = 09:12:25 UTC;另有 14 个依赖该头的 `.o` 晚于 08:49:44。

## 17:30 人接受 `ansi:gsum` 1.099;r8 已提交
- 进度:99%(r8 收尾),当前步骤:完成汇报补"已知边界"
- 已读 notes 到:N59。
- 人答复"接受":`ansi:gsum` 的 1.099 作为**已知边界**登记(不是缺陷):差值来自 ANSI 下独立 `Project` 节点(原生 FE 的 `ExtractAggregateColumn` 不对带字面量参数的聚合内联,属 r7 D1 范围)与包装器 `is_null` 那一遍;r7→r8 已从 1.192 降到 1.099,r8 的 AGG 部分基本追平原生。
- 追加提交:`cfdbe59aff5 [Enhancement] Keep the Spark ANSI sum of narrow integers in int64 lanes`(5 文件:+778/−130)。
- 当前分支提交序列:`175e85bb335`(EXPLAIN)→`1f2f978f860`(r7)→`cfdbe59aff5`(r8);无 push。
- 工作树只剩他人文件(`docs/ja`、`docs/zh`、handbook 两文件)与未跟踪目录。

## 17:32 N60 已读:第 3+4 批通过;完成汇报补已知边界第 4、5 条
- 进度:完成(第 3+4 批),当前步骤:等"开工 第 5a 批";期间不改代码
- 已读 notes 到:N60。
- 人/需求负责人已接受 `ansi:gsum` 1.099,`review-b3-r1.md` 改为**通过**,README 第 3、4 批标 ✅;r8 提交 `cfdbe59aff5` 范围正确。
- 完成汇报"已知边界"清单(第 4、5 条按 N60 本次补;1–3 为报告已有条目):
  1. WHERE 里的短路只在本批 OLAP 扫描路径上成立,`values`、外部表等非 OLAP 扫描不成立,由 5a 解决。
  2. 非 OLAP 扫描不做合取项分组;`[0..start-1]` 前缀谓词在整块 chunk 上先行求值(N5 边界)。
  3. D8 带符号年份:`cast('-2020-01-01' as date)` 与 Spark 两版不一致(SR NULL),按 D8 不改。
  4. **`ansi:gsum` = 1.099(人已接受,已登记为已知性能边界)**:差值来自 ANSI 下独立 `Project` 节点(原生 FE `ExtractAggregateColumn` 不内联带字面量参数的聚合,r7 D1 范围)与包装器 `is_null` 一遍;r7 1.192 → r8 1.099,AGG 部分基本追平原生;其余 13 格 ≤1.05。
  5. **Spark 方言不支持 `TABLE(generate_series(...))`**:该语法在 Spark 解析器下报 `SparkUnsupportedException`,随后降级为原生解析;因此用它构造大行数时实际执行的是原生函数(无 `spark_*` 语义,如 ANSI 溢出不报)。验证 `spark_*` 行为需改用真实表 + `UNION ALL` 等 Spark 可解析形式;是否在 5a 支持该语法或写进文档,交由后续决定。

## 18:02 N62 已读:5a 暂缓;第 3+4 批完成汇报收尾
- 进度:第 3+4 批完成;当前步骤:等新的"开工"指令,期间不碰 5a
- 已读 notes 到:N62(N61 已撤回;不读 `IMPLEMENT-PROMPT-b5a.md` 执行)。
- **提交**(分支 `feature/spark-sql-dialect-4.1`,未 push):
  - `175e85bb335` [Feature] Support EXPLAIN ANALYZE and EXPLAIN VERBOSE in the Spark dialect
  - `1f2f978f860` [Enhancement] Speed up the Spark ANSI integer and DECIMAL paths in the backend(r7)
  - `cfdbe59aff5` [Enhancement] Keep the Spark ANSI sum of narrow integers in int64 lanes(r8)
  - 前批:`3e81995c7c7`、`258a11c9a70`、`f51d5a1e88e`、`216ff3f5205`
- **验证汇总(证据位置)**:
  - BE UT:r7 取红两组(计数器 3 条 + 变异 M2/M3/M4)、r8 取红(RED A/B + 变异 ①⑤⑦⑧⑩);全绿 451/451;20 轮乱序 0 失败(seeds 26970–26974);日志 `/tmp/b3-r7-*.log`、`/tmp/b3-r8-*.log`(容器)。
  - FE 单元:受影响子集分支 7655 tests / 基线 7892 tests,双方唯一失败均为 `DictionaryCacheSinkTest`(本机 DNS);基线对比无分支独有失败。
  - `test/sql` 原生子集:11 目录通过;6 目录的失败在基线上同样复现(`test_agg`×2 字典超时、`test_function`×1 `step = 2` 期望过时);`test_json` 的 stream load 用例本地补 `Expect: 100-continue` 后通过(补丁已还原,未提交)。
  - harness 四组:952 探针 × 32 组 × (3.5/4.2 × ansi false/true)全部 PASS,allowlist 1258 行未改。
  - 性能(c6-wn0,r8):13/14 格 ≤1.05;`ansi:gsum` 1.099 作为已知边界被接受。
  - 行为核对:c6-wn0 上 ANSI/TRY 的列×列减法与 INT 列 `spark_sum` 溢出均符合预期(N53/N58/N59)。
- **已知边界**:见上一条(1 WHERE 短路仅 OLAP;2 非 OLAP 前缀语义;3 D8 带符号年份;4 `ansi:gsum` 1.099;5 Spark 方言不支持 `TABLE(generate_series)`)。另:D8/DECIMAL 精度/`conv` 258 等按 phase2-later 登记;`clang-format` 不可用,格式为人工核对。
- 环境:本机与 c6-wn0 均为 r8 制品;工作树仅他人文件与未跟踪目录。
