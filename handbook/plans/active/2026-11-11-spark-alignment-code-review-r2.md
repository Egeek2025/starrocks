# Spark 方言函数对齐:整改复审(第二轮,2026-11-11)

- 交给:实现会话 07b0d41c(分支 `feature/spark-sql-dialect-4.1`,worktree `sr-worktrees/port41`)
- 被复审:6d9ba2184e2、2999888030f、37dc17ce0cf,对照上一轮 `2026-11-11-spark-alignment-code-review.md`
- 复审方式:Opus 5.5 只读复审(未构建、未改文件),对照 9030 实机(本分支部署构建,单 BE)与本地 Spark 3.5.2(ansi=false、`timeParserPolicy=LEGACY`、`Asia/Shanghai`)
- 需求负责人复核:N-B1、N-I1、N-I2、N-I6、N-I7 已在两端亲自重跑,结果与下文一致(见文末"复核记录")
- 探针与原始输出:`/tmp/claude-1026/-home-app-workspaces-onedata-platform/6cae51dc-9fd1-4a7d-b713-b04c174d76e5/scratchpad/review2/`(`sp/go.sh`、`sp/probe.py` 为 Spark 探针,已带 LEGACY 配置;`sr.sh` 为 SR 探针;`dq2_*`、`pa_*`、`ut_*` 为输出)

## 0. 怎么用这份单

1. 每条按"步骤"做:**先写测试并跑出失败**,再改实现,再跑验证命令,最后同步 csv/文档/allowlist/探针。
2. 回报时每条贴:红(失败输出)→ 绿(通过输出)→ 实机 SQL 两端结果。
3. §4 各项均已有结论(人 2026-11-11 确认),按 §4 执行;D1 另立条目,本单不做。
4. 约束不变:不 push;不改 `docs/zh`、`docs/ja`;不碰未跟踪的 `BE/`;不删 docker 容器、镜像、卷。
5. 建议顺序:BE 函数先行(见 §6),然后 N-B1 → N-I1 → N-I7/N-I8 → N-I2 → N-I3 → N-I5 → N-I4 → N-I6 → 建议项(N-S1–N-S5;N-S6 随 N-I8 做)。N-B1 和 N-I1 到 N-I7 处理完(修复或经人确认接受)之前,不进入提交拆分。

## 1. 总体结论

- 上一轮阻断已解决:B1、B2 修好,B3 作为接受项理由成立。B1 在多分组键、表达式分组键、HAVING、ROLLUP、与 `count(distinct)` 混用、相关子查询下都与 Spark 逐值一致;默认方言计划没有变化。
- 本轮新阻断 1 个:`pmod` 的 FE 改写把参数复制多份,参数里有非确定函数时结果越出 `[0,b)`。
- 重要 7 个:大多是"能修却登记为接受项,或标成 aligned"的静默差异,以及上一轮建议的 DISTINCT 通用护栏没做。

## 2. 上一轮意见核对

| 编号 | 结论 | 证据 / 备注 |
|---|---|---|
| B1 | 通过 | `RewriteMultiDistinctRule.java:71-77,159-167`;`MultiDistinctByCTERewriter.java:243-246,329-396`。数据每行重复两次,18 条查询值与类型都和 Spark 一致。默认方言 explain 仍是原来的两层 group-by。`cbo_cte_reuse=false` 时显式报错。 |
| B2 | 修法通过;文档示例写错 → N-S1 | Spark 3.5.2:裸调用 `split_part(…,0)` 报 `INVALID_INDEX_OF_ZERO`,套 CASE 得 zero/a。SR:裸调用 NULL/a,套 CASE zero/a,常量 0 分析期报错。逐行报错与 CASE 保护不能兼得,接受理由成立。 |
| B3 | 接受理由成立 | 文档 `Spark_sql_dialect.md:55`。请在 backlog 或施工方案 §9 补一句"4.2 阶段之前必须解决"。 |
| I1 | 通过 | `SparkFunctionRewriter.java:782-799`。LARGEINT 另见 N-S5。 |
| I2 | 通过 | `toMysqlParseFormatIfExact` 已删除,5 条用例两端都是 NULL。 |
| **I3** | **部分修复 → N-I1** | 只修了两参数形式;单参数、DATETIME/DATE 形式仍夹成 0,`from_unixtime(负数)` 得 NULL。 |
| I4 | 通过 | 新问题见 N-I4。 |
| I5 | 通过 | update/merge/reset/finalize 增量上报,与原生对称。性能见 N-S2。 |
| **I6** | **代码与 csv 已一致,但接受不成立 → N-I3** | `lower_upper_support_utf8=true` 时 BE 结果与 Spark 逐字一致,说明能修。 |
| I7 | 通过 | `run.py:919-1150`,test_allowlist 9/9。 |
| S1–S4 | 通过 | — |
| **范围外通用护栏** | **未处理 → N-I6** | — |

## 3. 新问题

---

### N-B1【阻断】pmod 改写多次求值参数,非确定参数结果越界

**问题**

- 复现(Spark 方言):
  ```sql
  select min(p), max(p) from (select pmod(cast(rand()*100 as int) - 50, 7) p from (select explode(sequence(1,200000)) g) t) t2;
  select min(p), max(p) from (select pmod(rand()*100 - 50, 7) p from (select explode(sequence(1,200000)) g) t) t2;
  ```
- 实测:

  | 查询 | Spark 3.5.2 | SR |
  |---|---|---|
  | 整数参数 | 0 / 6 | **-6 / 6** |
  | 浮点参数 | 4.58e-05 / 6.99997 | **-6.99998 / 6.99998** |

- SR 的 EXPLAIN 里 `rand()` 出现 4 次。
- 影响:加盐、随机分桶写法 `pmod(hash(uuid()), n)` 会出错;参数是昂贵表达式时要多算 4–6 倍。
- 违反判定规则 1(结果不同),而 csv 把 pmod 标为 aligned。

**根因**

`SparkFunctionRewriter.java:326-399` 的 `rewritePmod` 多次调用 `pmodOperand(...)` 和 `ctx.copyOf(remainder)`。判断 `r<0` 用的值和最终返回的值来自两次独立求值。第 337 行注释承认了重复求值,但没有排除非确定参数。R2 没有 let 绑定,FE 层无法让一个子表达式只求值一次。

**实现方法(推荐方案 A:BE 原语,符合判定规则 2)**

1. FE `rewritePmod` 只保留类型规划:
   - 沿用 `sparkPmodPlan`、`sparkDecimalOperand`、`pmodDecimalResultType` 算出操作数类型和结果类型;
   - 两个参数各 cast 一次到 Spark 操作数类型;
   - `replace(node, "spark_pmod", [castA, castB])`,返回类型设为 `plan.resultType`;
   - 删除 `pmodDecimalSum` 与多份拷贝的逻辑。
2. BE 新增 `spark_pmod`,放在 `be/src/exprs/math_functions.cpp` 或新文件 `spark_math_functions.cpp`,按类型模板逐行计算:
   - 任一参数为 NULL,或 b=0 → NULL;
   - `r = a % b`:整数的 `MIN % -1` 特判为 0;浮点用 `fmod`;
   - 整数和浮点:r<0 时返回 `(r+b)%b`,否则返回 r;
   - DECIMAL:r<0 时,b>0 返回 r+b,b<0 返回 r;中间值用 int256,溢出 → NULL。
3. `gensrc/script/functions.py` 注册 9 个重载:TINYINT、SMALLINT、INT、BIGINT、FLOAT、DOUBLE、DECIMAL32、DECIMAL64、DECIMAL128。fn_id 取当前最大值之后的空号(复审看到 400054 起可用,注册前再 grep 确认)。
4. 不影响默认方言,`pmod` 原名函数不动。

方案 B(只作止血,不推荐):参数不确定(`isNondeterministic`)时直接报 SemanticException。

**步骤**

1. 红:
   - FE `SparkFunctionAlignmentTest.testPmodEvaluatesEachArgumentOnce`:对 `pmod(cast(rand()*100 as int)-50, 7)` 取计划字符串,断言 `rand(` 恰好出现 1 次,且包含 `spark_pmod(`。现状 `rand(` 出现 4 次,测试失败。
   - BE `be/test/exprs/spark_math_functions_test.cpp` 新增 `TEST(SparkPmodTest, matchesSpark)`,断言:(-7,3)=2;(7,-3)=1;(-7.5,2)=0.5;(INT_MIN,-1)=0;(1,0)=NULL;(NULL,3)=NULL;DECIMAL (-7.25,2.0)=0.75;DECIMAL(38,0) (-1, 10^38-1)=10^38-2。函数未注册,测试失败;同时在 `be/test/CMakeLists.txt` 登记。
2. 绿:实现 BE 函数并注册;改 `rewritePmod`。
3. 验证:
   - FE:`SparkFunctionAlignmentTest`、`SparkFunctionTest`、`SparkDecimalFunctionAlignmentTest`;
   - BE:`--gtest_filter='SparkPmod*'`;
   - harness:`python3 run.py --only math,accept_documented --skip-load`;
   - 实机:上面两条 rand 探针 min≥0、max<7;`ut.sql` 中已有的 pmod 行结果不变。
4. 同步:`function_status.csv` 的 pmod 行 layer 改为 `fe+be`;`docs/en` 的 pmod 段;`probes/math.sql` 加 rand 区间探针(断言 min≥0)。

**验收标准**:计划中每个参数只出现一次;rand 探针 min≥0 且 max<7;math 组全 PASS;默认方言 `pmod(-7,3)` 结果不变。

---

### N-I1【重要】unix_timestamp 单参数/DATETIME/DATE 形式 1970 年前夹成 0,from_unixtime(负数) 返回 NULL(上一轮 I3 未修完)

**问题**

- 复现(会话时区 Asia/Shanghai):
  ```sql
  select unix_timestamp(cast('1960-06-01 12:00:00' as timestamp)),
         unix_timestamp(cast('1960-01-01' as date)),
         unix_timestamp('1969-12-31 23:59:00'),
         to_unix_timestamp(cast('1969-12-31 23:59:00' as timestamp)),
         from_unixtime(-28860);
  ```
- Spark:`-302472000, -315648000, -28860, -28860, '1969-12-31 23:59:00'`;SR:`0, 0, 0, 0, NULL`。
- 这是用量第一的函数(csv 记 1,188,707 次),却登记为 accept_documented,allowlist `dt_unix_timestamp_1` 也只是登记。BE 已有负数实现,也没有人确认接受的记录,属于能修而未修。

**根因**

- `SparkDateTimeFunctions.java:189-196` 只把两参数形式映射到 `spark_unix_timestamp`;其余形式走原生 `TimeFunctions::to_unix_from_datetime_64`,按 MySQL 语义夹到 0。
- `from_unixtime` 在 `SparkDateTimeFunctions.java:172-187` 走原生实现,负数返回 NULL。

**实现方法**

1. BE `be/src/exprs/spark_date_functions.cpp` 新增 `spark_unix_timestamp` 重载:
   - `(DATETIME)`:用 `state->timezone_obj()` 的 cctz 把墙上时间换成 epoch 秒,不夹取。夏令时重叠取较早偏移、缺口顺延,与 Java `ZonedDateTime.ofLocal` 默认一致。
   - `(DATE)`:当天 00:00:00 再按上面换算。
   - `(VARCHAR)`:等价于两参数形式加默认格式 `'yyyy-MM-dd HH:mm:ss'`,直接复用已有两参数实现。
2. BE 新增 `spark_from_unixtime(BIGINT)` 与 `spark_from_unixtime(BIGINT, VARCHAR)`:允许负数;格式化复用 `spark_date_format`,单参数用默认格式。
3. FE `SparkDateTimeFunctions`:
   - `unix_timestamp`/`to_unix_timestamp` 的 1 参数形式改名为 `spark_unix_timestamp`(0 参数仍按 now 处理);
   - `from_unixtime` 的 1、2 参数形式一律改名为 `spark_from_unixtime`。原来的 `%` 翻译路径对负数同样错误,不要保留。
4. `functions.py` 注册上述重载。
5. 不影响默认方言。

**步骤**

1. 红:
   - BE `spark_date_functions_test.cpp` 新增 `unixTimestampOfDatetimeBefore1970`(断言上面 4 个数值)和 `fromUnixtimeNegative`(-28860 → `1969-12-31 23:59:00`);
   - FE `SparkDateTimeFormatAlignmentTest.testOneArgUnixTimestampUsesSparkFunction`:断言 1 参数 DATETIME/DATE/VARCHAR 形式的计划都含 `spark_unix_timestamp(`,`from_unixtime(x)` 含 `spark_from_unixtime(`。
2. 绿:实现 BE、注册,再改 FE。
3. 验证:BE `SparkDateFunctionsTest.*`;FE 对应测试类;harness `--only datetime`,预期 `dt_unix_timestamp_1` 的 allowlist 条目报过期,确认后删除;实机重跑上面的 SQL。
4. 同步:csv 第 6 行改为 aligned;删除 `docs/en` 第 57 行的夹取说明;probes 加 from_unixtime 负数和 DATE 输入用例。

**验收标准**:上面 5 个值与 Spark 相同;datetime 组在 LEGACY 下全 PASS,且不再需要 allowlist 条目。

---

### N-I2【重要】user()/current_user() 返回 `'user'@'host'`,csv 却标 aligned

**问题**

- 复现:`select user(), current_user(), current_user() = 'root';`
- Spark:`app, app`,比较为 true(裸用户名);SR:`'root'@'127.0.0.1'`、`'root'@'%'`,比较为 0。
- 影响:按 `current_user()` 做行级过滤的视图静默返回 0 行。
- 三处说法矛盾:csv 第 132 行写 aligned;allowlist `env_user_value` 和文档第 43 行写"返回登录身份"。

**根因**:`SparkMathAggFunctions.java:336-339` 直接映射到 SR 的 InformationFunction USER/CURRENT_USER,后者按 MySQL 习惯返回 `'user'@'host'`。

**实现方法**

- 推荐:新增一个只返回用户名的 InformationFunction 变体(例如 `spark_current_user`),分析期取 `ConnectContext.get().getCurrentUserIdentity().getUser()` 折叠为字符串常量。关键字形式(`SparkExprBuilder.visitCurrentLike`)和括号形式 `user()`/`current_user()`/`session_user()` 都改用它。
- 不推荐:FE 用 `regexp_extract(current_user(),'^''([^'']*)''@',1)`,脆弱且多一次运行期正则。
- 若人决定接受差异:至少把 csv 改为 accept_documented,并在文档写明对行级过滤的影响。

**步骤**

1. 红:`SparkInformationFunctionAlignmentTest.testUserReturnsBareName`,断言 `user()`、`current_user()`、`current_user` 关键字三种写法折叠结果都是 `root`(不含 `'` 和 `@`)。
2. 绿:实现变体并改映射。
3. 验证:FE 测试;harness `--only environment`。`env_user_value` 两端用户名本来就不同,改成断言格式的探针:`instr(current_user(),'@') = 0`。
4. 同步 csv、文档、allowlist。

**验收标准**:结果不含引号与 `@host`;csv、allowlist、文档三处一致。

---

### N-I3【重要】upper/lower/ucase/lcase 列值只映射 ASCII,BE 已有对齐实现却登记为接受项(上一轮 I6 的接受不成立)

**问题**

- 列值 `upper(concat(k2,'ß'))`、`lower(concat(k2,'Ä'))`:Spark 得 `BSS`、`bä`,SR 得 `Bß`、`bÄ`。
- 会话打开 `lower_upper_support_utf8=true` 后,SR 得 `BSS`、`bä`、`BÉ`、`bi̇`,与 Spark 逐字一致。
- 注意:不能靠"Spark 方言自动打开会话变量"修,那是运行期按会话切换语义,判定规则禁止(视图在不同会话下结果会不同)。

**根因**:`be/src/exprs/string_functions.cpp:2095,2129` 在 prepare 阶段按会话变量选 ASCII 还是 ICU 路径;Spark 方言没有映射到固定走 UTF-8 的版本,`SparkFunctionAlignment.java:119-122` 把它登记成接受项。

**实现方法**

1. BE 新增 `spark_upper`/`spark_lower`:复用 upper/lower 的主体,prepare 无条件走 UTF-8/ICU 路径,不读会话变量。
2. FE 解析期把 `upper`/`ucase` 改名为 `spark_upper`,`lower`/`lcase` 改名为 `spark_lower`;从 accepted 集合删除这 4 项。
3. FE 常量折叠为这两个函数注册 `toUpperCase(Locale.ROOT)`/`toLowerCase(Locale.ROOT)`,与 Spark 的 `UTF8String.toUpperCase` 一致。
4. 不影响默认方言。

**步骤**

1. 红:
   - BE `SparkStringFunctionsTest.upperLowerUnicodeRegardlessOfSession`:会话变量为 false 时断言上面 4 组值;
   - FE `SparkFunctionDispositionTest`:断言 upper/lower/ucase/lcase 不在 accepted 中,且计划含 `spark_upper(`。
2. 绿:实现并注册;csv 第 70、74 行改为 aligned。
3. 验证:BE、FE 测试;harness `--only strings`,`trim_upper` 的 allowlist 报过期后删除。
4. 删除 `docs/en` 第 58 行的接受说明。

**验收标准**:默认会话变量下,列值和常量的大小写映射都与 Spark 一致。

---

### N-I4【重要】percentile_approx 把 DECIMAL 转 DOUBLE 时舍入两次

**问题**

- 复现:
  ```sql
  select percentile_approx(cast('1826743936415.3446539329363937500726731' as decimal(38,25)), 0.5);
  select percentile_approx(cast('832158770456299476.15' as decimal(20,2)), 0.5);
  ```
- Spark(Java 17):`1826743936415.3447…`、`832158770456299520.00`;SR:`…3445…`、`832158770456299400.00`。
- 第一条与 `Double.toString` 无关:Python 精确计算,正确舍入得 `…3447`,两步舍入得 `…3445`。
- 触发条件:unscaled 超过 2^53,或 scale≥23。文档第 75 行没有登记。

**根因**:`be/src/exprs/agg/spark_percentile_approx.h:187-194` 写成 `(double)unscaled / (double)pow10(scale)`:unscaled 转 double 一次舍入,除法再舍入一次。Spark 用 `BigDecimal.doubleValue`,只舍入一次。

**实现方法**:在 `spark_percentile_value_as_double` 的 decimal 分支:
- `|unscaled| < 2^53` 且 `scale ≤ 22`:保留现有除法,此时两个操作数都能精确表示,结果正确舍入;
- 否则把 unscaled 格式化成十进制字符串 `"<digits>e-<scale>"`,用 `fast_float::from_chars`(仓库已有依赖则优先用它)或 `strtod` 转换,两者都是正确舍入。

**步骤**

1. 红:`SparkPercentileApproxTest.decimalToDoubleIsCorrectlyRounded`,对上面两组值按位断言(`memcmp` 或 `std::bit_cast<uint64_t>` 比较)。现状失败。
2. 绿:改 decimal 分支。
3. 验证:BE `SparkPercentileApproxTest.*`;实机第一条应得 `…3447`;把两条加入 `probes/aggregates.sql`。
4. 若有剩余差异,在 `docs/en` 补一句。

**验收标准**:单测按位相等;`decimal(38,25)` 与 `decimal(20,2)` 探针与 Spark 一致。

---

### N-I5【重要】percentile_approx(DISTINCT) 被拒绝,文档却写支持

**问题**

- `select percentile_approx(distinct x, 0.5) from t`:Spark 得 2;SR 报 `spark_percentile_approx does not support distinct.`。
- 带 GROUP BY:SR 报 `unsupported distinct agg functions … in two phase agg`。
- 只有 `set new_planner_agg_stage=4` 才能执行。
- 文档第 75 行和整改记录写的是"DISTINCT 正常"。

**根因**:`RewriteMultiDistinctRule.java:110-113` 的 `isSparkDistinctAggregate` 只认 spark_sum/spark_avg;`MultiDistinctByCTERewriter.java:355` 的 Preconditions 要求只有 1 个参数。

**实现方法**

1. `isSparkDistinctAggregate` 加入 `spark_percentile_approx`。
2. `buildSparkDistinctAggCTEConsume` 只按第 0 个参数去重,第 1、2 个常量参数(percentage、accuracy)原样带进 finalCall。
3. Preconditions 改成"第 0 个参数之外都是常量",否则报 SemanticException。
4. 不影响默认方言。

**步骤**

1. 红:`SparkDistinctAggregationTest.testPercentileApproxDistinctIsDeduplicated`,分带 GROUP BY 和不带 GROUP BY 两个用例:数据每行重复两次,断言结果等于对去重后数据的 percentile_approx;当前报错,测试失败。
2. 绿:实现。
3. 验证:FE 测试;`probes/distinct.sql` 加 `dist_pct` 探针(含数组百分比);实机跑。
4. 文档如实修订。

**验收标准**:不改会话变量,两条 SQL 都与 Spark 一致。

---

### N-I6【重要】通用护栏未做,Spark 方言整数 DISTINCT 仍静默不去重(上一轮"范围外")

**问题**

- 复现:`set sql_dialect='spark'; select count(distinct x), sum(distinct x) from (select 1 x union all select 1 union all select 2) t;`
- SR 得 **3 / 4**,Spark 得 2 / 3。默认方言同样是 3/4,原版 4.1.7 也一样(上游既有缺陷)。
- 整数 sum 不改名为 spark_sum,所以 B1 的修复覆盖不到。

**根因**:常量 UNION 输入时,`RewriteMultiDistinctRule`(第 78-90 行)与 SplitTwoPhaseAggRule 都没有改写。计划落成单阶段 `update finalize`,带着 DISTINCT 标记,而 BE 的普通 count/sum 不看这个标记。

**实现方法**

1. 在 `fe/fe-core/.../sql/optimizer/validate/` 新增 `DistinctAggChecker`,注册到 `PlanValidator`。
2. 遍历物理聚合节点:若有 `isDistinct()` 为真的调用,且函数不在"BE 自己处理 distinct"的白名单内,抛出明确错误(例如 `Unsupported plan: DISTINCT aggregate %s was not rewritten`)。
3. 白名单:multi_distinct_*、array_agg/group_concat 的 distinct 形式、spark_collect_set 等。逐个 grep BE 里 `ctx->get_is_distinct()` 与 `is_distinct` 的使用点确认,不要凭名字猜。
4. 更彻底的修法(可选,另起):在 `RewriteMultiDistinctRule.check` 中补上漏掉的情况,让它改写成 multi_distinct_*,结果得 2/3。
5. **生效范围(人已定,2026-11-11):仅 Spark 方言,报错。** 只检查来自 Spark 方言的聚合调用,按节点 `isSparkDialect()` 判断,不读会话 `sql_dialect`(默认方言建的视图在 Spark 会话下查询不得被拦)。默认方言行为不变;第 4 条"补改写"本次不做。

**步骤**

1. 红:新增 `fe/fe-core/src/test/java/com/starrocks/sql/plan/DistinctAggGuardTest`,三个用例:
   - Spark 方言下上面的 SQL 抛出护栏错误(现状不报错,得 3/4,测试失败);
   - 默认方言下同一 SQL 不报错(保持现状);
   - 默认方言建视图 `create view v as <上面的 SELECT>`,Spark 会话查询 `select * from v` 不报错。
   若节点上拿不到方言标记(聚合调用经 CTE/改写后丢失 `sparkDialect`),停下回报,不要退回到按会话判断。
2. 绿:实现。
3. 验证:跑 `com.starrocks.sql.plan.*Distinct*` 与 `*AggregateTest*`,确认没有误杀;harness `--only distinct`。
4. 在上一轮评审单"范围外"一节写明处置。

**验收标准**:Spark 方言下上面的 SQL 显式报错;默认方言与默认方言视图结果不变;已有的 distinct 计划测试全部通过。

---

### N-I7【重要】BOOLEAN 转字符串得 1/0,Spark 得 true/false

**问题**

- 复现:`select cast(true as string), concat('a', true), concat_ws(',', true, false), concat_ws(',', 1, 2.5, true);`
- Spark:`true / atrue / true,false / 1,2.5,true`;SR:`1 / a1 / 1,0 / 1,2.5,1`。
- 没有探针覆盖,也没有登记;csv 把 concat_ws 标为 aligned。

**根因**:SR 的 BOOLEAN→VARCHAR cast 按 MySQL 语义输出 1/0;Spark 方言既没有改写显式 CAST,也没有改写 concat/concat_ws 的隐式 CAST。

**实现方法**

1. BE 新增 `spark_bool_to_string(BOOLEAN) → VARCHAR`,输出 `true`/`false`,NULL 保持 NULL。
2. 显式 CAST:沿用 `spark_cast_*_source` 的 marker 机制,新增 `spark_cast_string_source`;R2 看到源类型为 BOOLEAN、目标为字符串时改名为 `spark_bool_to_string`。
3. `rewriteConcat` 与 `rewriteConcatWs`:对 BOOLEAN 类型参数包一层 `spark_bool_to_string`。这是参数级改写,R2 允许。
4. 其他隐式转字符串的入口(比较 `bool_col = 'true'` 等)先列出来,不在本条一并改;列表放进回报。
5. 不影响默认方言。

**步骤**

1. 红:FE `SparkFunctionAlignmentTest.testBooleanToStringIsTrueFalse`(断言 4 个表达式的计划含 `spark_bool_to_string(`);BE `SparkStringFunctionsTest.boolToString`。
2. 绿:实现。
3. 验证:FE/BE 测试;harness 新增 `cast_bool_str` 探针组;实机重跑复现 SQL。
4. 同步 csv、文档。

**验收标准**:上面 4 个表达式与 Spark 相同。

---

### N-I8【重要】DOUBLE/FLOAT 转字符串格式与 Spark 不同(需求负责人补充,2026-11-11 实测)

**问题**

- 复现(Spark 方言):
  ```sql
  select cast(cast(1.0 as double) as string), cast(cast(123456789.0 as double) as string),
         cast(2707772172257312768D as string), cast(1.0E23D as string),
         cast(cast(4.35E-5 as double) as string), concat('', 1.5D);
  ```
- Spark 3.5.2(Java 17.0.17):`1.0 / 1.23456789E8 / 2.7077721722573128E18 / 9.999999999999999E22 / 4.35E-5 / 1.5`
- SR(Spark 方言,`select @@sql_dialect` 确认为 spark):`1 / 123456789 / 2707772172257312800 / 99999999999999990000000 / 0.0000435 / 1.5`;默认方言结果完全相同,说明 Spark 方言没有改写这条路径。
- 差异有三类:整数值不带 `.0`;绝对值 ≥1e7 或 <1e-3 时 Java 用科学计数法;个别值的末位数字不同(JDK-4511638,见 N-S6)。
- 影响:`concat('id_', double_col)`、`cast(double as string)` 拼键、按字符串比较/关联,结果静默不同。harness 只比数值,没有字符串化探针,所以没被发现;没有登记。

**根因**

- SR 的 BE 不调用 JDK:`cast_expr.cpp:1387` 的 `DoubleCastToString` 调 Ryu `d2s_buffered_n`(最短往返),并被 `thirdparty/patches/ryu.patch` 改为指数在 -4..15 时不用科学计数法、整数不带 `.0`、特殊值输出 `nan`/`inf`/`0`。FE 常量折叠也按 SR 格式输出(常量 `cast(1.0D as string)` 实测得 `1`)。
- `spark_percentile_approx.h:98` 的 DOUBLE→DECIMAL 回转用 `fmt::format("{}")`(Dragonbox,最短往返)。第 82 行注释"最短往返即 `java.lang.Double.toString`"只对 Java 19+ 成立,对 Java 17 不成立,要改正。
- Spark 用 `java.lang.Double.toString`/`Float.toString`,结果取决于运行 Spark 的 JVM,见下面的版本矩阵。

**版本矩阵(2026-11-11 实测,同一组 7 个值)**

| 运行环境 | 格式规则 | 位数 | `1.0E23D` | `2707772172257312768D` |
|---|---|---|---|---|
| Spark 3.5.2 + Java 17 | Java 规则 | JDK 17 旧算法 | `9.999999999999999E22` | `2.7077721722573128E18` |
| Spark 4.2.0 + Java 17 | Java 规则 | JDK 17 旧算法 | `9.999999999999999E22` | `2.7077721722573128E18` |
| Spark 4.2.0 + Java 21 | Java 规则 | 最短往返 | `1.0E23` | `2.707772172257313E18` |
| SR(两种方言) | SR 规则 | 最短往返 | `99999999999999990000000` | `2707772172257312800` |

结论:格式规则(`.0`、1e-3/1e7 切换科学计数法、`NaN`/`Infinity`)与 Spark 版本、JVM 都无关;位数只取决于 JVM(≤17 旧算法,≥19 最短往返),与 Spark 3.5/4.2 无关。Spark 3.5.2 只能跑在 Java 8/11/17 上,所以 3.5.2 阶段必须用旧算法。

**实现方法**

1. BE 新增工具 `be/src/util/java_double_to_string.h/.cpp`:`std::string java_double_to_string(double)`、`java_float_to_string(float)`,逐行为对齐 JDK 17 `Double.toString`:
   - NaN → `NaN`,±Inf → `Infinity`/`-Infinity`,±0 → `0.0`/`-0.0`;
   - 1e-3 ≤ |x| < 1e7:定点表示,至少一位小数(`1.0`、`1.5`、`0.002`);
   - 其余:`d.dddE±n` 形式,尾数至少一位小数,指数不补零、正指数不带 `+`(`1.0E10`、`4.35E-5`);
   - 数字串:移植 JDK 17 `jdk.internal.math.FloatingDecimal.BinaryToASCIIBuffer.dtoa` 的位数生成(这就是 N-S6;它在少数值上不是最短位数,例如 `2.0E-3` 之外的 `1.0E23` 输出 `9.999999999999999E22`)。约 300 行,有 OpenJDK 源码可对照逐行移植。
2. BE 新增 `spark_double_to_string(DOUBLE)`、`spark_float_to_string(FLOAT)` 两个标量函数,调用上面的工具。
3. FE:沿用 N-I7 的 `spark_cast_string_source` marker 机制,源类型为 DOUBLE/FLOAT、目标为字符串时改名为对应函数;`rewriteConcat`/`rewriteConcatWs` 对 DOUBLE/FLOAT 参数同样包一层。与 N-I7 一起做,共用同一套改写入口。
4. 不影响默认方言。
5. **为 4.2 预留(本次就按此结构写,避免返工)**:工具拆成两层——
   - 位数层:`DigitMode::JDK17`(本次移植的 FloatingDecimal)与 `DigitMode::SHORTEST`(直接复用已有 Ryu 的位数输出,不新写);
   - 格式层:把(位数串, 十进制指数, 符号)按 Java 规则拼成字符串,两种模式共用。
   BE 函数签名带一个常量参数 `spark_double_to_string(DOUBLE, TINYINT digit_mode)`,FE 改写时在解析期写入常量(3.5.2 阶段固定为 JDK17),视图持久化后不随会话变化,符合施工方案 §3/§9"解析期固化"规则。4.2 阶段生产 JVM 为 Java 21(人已定),届时 FE 写入 `SHORTEST`,BE 不再改。
6. FE 常量折叠:为 `spark_double_to_string`/`spark_float_to_string` 注册折叠实现,JDK17 模式直接调 FE 自己 JVM 的 `Double.toString` **不可靠**(FE 跑在哪个 JDK 不一定是 17),所以要么禁止折叠(推荐,简单),要么在 FE 也移植同一算法。
7. percentile 回转:`spark_percentile_decimal_from_double` 改为用同一工具按 `digit_mode` 产出十进制串再解析,并改正第 82 行注释。

**步骤**

1. 红:
   - BE `be/test/util/java_double_to_string_test.cpp`:断言上面 6 个值,外加 `0.0`、`-0.0`、`NaN`、`Infinity`、`1.0E7`(=10000000.0 → `1.0E7`)、`9999999.0`(→ `9999999.0`)、`0.001`(→ `0.001`)、`9.99E-4`(→ `9.99E-4`)、`Double.MIN_VALUE`(→ `4.9E-324`)、`Double.MAX_VALUE`(→ `1.7976931348623157E308`)、float `0.1f`(→ `0.1`)、`1.0E10f`(→ `1.0E10`)。期望值全部用本机 Java 17 `jshell` 打印出的原文,不要手写。
   - FE `SparkFunctionAlignmentTest.testDoubleToStringUsesJavaFormat`:断言复现 SQL 的计划含 `spark_double_to_string(`。
2. 绿:先实现工具和 BE 函数,再改 FE。
3. 验证:BE UT 过滤 `JavaDoubleToString*`;FE 测试;harness 新增 `cast_num_str` 组,输入用 `gen_data.py` 里的 DOUBLE 列再加 1 万个随机 double(含次正规数、2^53 附近),与 Spark 逐字比较。
4. 同步 csv、`docs/en`(删去 percentile 段里"shortest round-trip"那句,改为与 Java 17 一致)、allowlist。

**验收标准**:`cast_num_str` 组逐字一致,零 allowlist 条目;N-S6 中 percentile 的 `2707772172257312768` 例子同时变为 `2707772172257312800`。

### N-I9【重要】`split(str, '', 正数 limit)` 在 BE 报内存超限(需求负责人补充,2026-11-12 实测)

**问题**

- 复现(Spark 方言):`select split('abcd', '', 2);`
- Spark 3.5.2(ansi=false):`["a","b"]`;SR:`ERROR 1064 … Memory of process exceed limit. try consume:140737488355328`(约 128 TB)。
- 同一函数 `split('abcd','',-1)`、`split('abcd','',10)`、`split('abcd','')`、`split('a,b,c',',',2)` 都正常,只有"空正则 + 小于字符数的正 limit"出错。
- `split` 用量 21 万次(csv),尺寸计算下溢会让整条查询失败;BE 健康检查仍为 OK,未见崩溃。

**根因**:未定位。现象像是空分隔符分支里 `limit` 截断后的元素数或偏移量做了无符号减法而下溢(140737488355328 = 2^47)。实现会话先用 BE UT 复现,再读空分隔符分支。

**实现方法**:按 Spark 3.5 `UTF8String.splitLegacyTruncate`(空正则时每个字符一个元素,`limit > 0` 时只取前 `limit` 个,**丢弃**剩余部分)修正该分支;不要按 4.2 语义(4.2 把剩余部分留作最后一个元素,`["a","bcd"]`)——4.2 语义由后续版本开关处理(见 onedata `.scratch/unified-udf/research/spark42-version-design.md` V9a)。为方便 4.2,修时把"截断"写成函数内一个布尔分支,入参暂时固定为 true。

**步骤**:①BE UT `SparkStringFunctionsTest.splitEmptyRegexPositiveLimit`:断言 `('abcd','',2)`→`["a","b"]`、`('abcd','',1)`→`["a"]`、`('abcd','',4)`→`["a","b","c","d"]`、`('','',2)`→`[""]`(期望值先在本机 Spark 3.5.2 跑出原文);②修实现;③harness 在 `probes/strings.sql` 加这 4 条;④实机重跑复现 SQL。

**验收标准**:4 条与 Spark 3.5.2 一致,不再报内存错误。

### N-I10【重要】`collect_set` 不把 0.0 与 -0.0 视为相同(需求负责人补充,2026-11-12 实测)

- 复现:`select sort_array(collect_set(x)) from values (0.0D), (-0.0D) as t(x);`
- Spark 3.5.2:`[0.0]`;SR:`[0,-0]`。Spark 3.5 对 DOUBLE/FLOAT 去重前把 -0.0 归一为 0.0(NaN 在 3.5 不去重,4.2 起去重,后者留给版本开关,设计文档 V9b)。
- **实现方法**:`spark_collect_set` 在插入哈希集合前,对 DOUBLE/FLOAT 把 -0.0 规范为 0.0;NaN 保持 3.5 行为(每个 NaN 各自保留),入口留一个布尔参数位给 4.2。
- **步骤**:①BE UT 断言 `{0.0,-0.0}`→1 个元素、`{1.0,1.0}`→1 个;②实现;③harness `probes/aggregates.sql` 加探针。注意 SR 的 `CAST('NaN' AS DOUBLE)` 得 NULL,NaN 用例在 SR 侧无法用常量构造,先只测 ±0.0。
- **验收标准**:±0.0 去重与 Spark 3.5.2 一致。

### 建议

#### N-S1 split_part 文档示例写错
- 问题:`docs/en/.../Spark_sql_dialect.md:77` 说 CASE 示例在 SR 得 NULL/a,实测是 zero/a。
- 改法:改为裸调用示例(Spark 报错,SR 返回 NULL)。
- 步骤:加两条探针:CASE 版本必须 PASS;裸调用版本登记为接受项,写明两侧期望值。

#### N-S2 流式预聚合下 spark_percentile_approx 每行一次完整合并
- 问题:`force_streaming`、`new_planner_agg_stage=2` 时,40 万行 2 组耗时 20.7 秒(原生 5.1 秒,auto 模式 0.1 秒),与行数线性,约 50 µs/行。
- 根因:`spark_percentile_approx.h:507-528` 为每行生成单值压缩摘要,`merge`(434-452 行)对每个摘要做 O(S) 的 `merge_compressed`。
- 改法:单值状态用轻量序列化格式(digest 段长度写 -2,后跟 1 个 double);merge 遇到这种格式改走 `insert`。这样也更接近 Spark 的计算顺序。
- 步骤:先写 `streamingRowsMergeLikeUpdates`,断言逐行 merge 与直接 update 的序列化字节相同;再实现;目标 force_streaming 下 40 万行在 1 秒以内。

#### N-S3 concat_ws 改写多次求值
- 问题:`SparkFunctionRewriter.java:277-312` 把数组参数求值 3 次、分隔符 2 次以上;结果正确,但违反"不改变求值次数",遇到非确定参数会出 N-B1 同类问题。
- 改法:推荐新增 BE `spark_concat_ws`;次选是只在参数为列引用或常量时用 FE 改写,其余报错。
- 步骤:先写测试,断言计划里 `split(` 只出现 1 次。

#### N-S4 DECIMAL→INT 溢出
- 问题:Spark(ansi=false)截断后取低 32 位回绕:`cast(cast('12345678901.9' as decimal(20,1)) as int)` 得 -539222987(12345678901 mod 2^32 按有符号解释,BE 起草者在 Spark 3.5.2 实测);SR 得 NULL。文档第 55 行只写了 DOUBLE/FLOAT。
- 改法:先补文档,由人决定是否对齐(见 §4);要对齐就新增 `spark_decimal_to_int`。

#### N-S5 ceil/floor(LARGEINT) 溢出成 BIGINT_MIN
- 根因:`rewriteCeilFloor` 的 `isIntegerType` 判断不含 LARGEINT。
- 改法:LARGEINT 原样返回。
- 步骤:先写 FE 测试,断言计划不含 `ceil(`,并断言 `ceil(cast('170141183460469231731687303715884105727' as largeint))` 原值返回。

#### N-S6 Double.toString 的 Java 8–17 差异(并入 N-I8)
- 含义:Spark 把 DOUBLE 转回 DECIMAL 或字符串时用 Java 的 `Double.toString`。Java 8–17 的这个算法(FloatingDecimal)有个老缺陷 JDK-4511638:少数数值打印出来的位数比"最短往返"多一位或末位不同,Java 19 才修。SR 用的是最短往返。所以绝对值 ≥2^53 的数会在最后几位上差一点,例如 `percentile_approx` 对 `DECIMAL(38,0)` 的 `2707772172257312768`:Spark(Java 17)得 `2707772172257312800`,SR 得 `2707772172257313000`。
- 生产 Spark 3.5.2 只能跑在 Java 8/11/17 上(本机 17.0.17),都带这个行为,所以它是生产上真实会出现的差异。
- 处理:与 N-I8 共用 `java_double_to_string` 工具;percentile 的 DOUBLE→DECIMAL 回转也改用它解析出的十进制串。按 N-I8 的步骤做,不单独立项。

#### N-S7 时间戳转 INT 溢出值与 Spark 3.5 不同(需求负责人补充,2026-11-12 实测)
- 复现(Spark 方言,`set time_zone='Asia/Shanghai'`):`select cast(cast('2300-01-01 00:00:00' as timestamp) as int);`
- Spark 3.5.2(ansi=false):`1823828608`(epoch 秒数按 Java `long.toInt` 取低 32 位);SR:`551129920`。
- 先在 BE UT 里对 3–5 个超出 INT 范围的时间戳断言 Spark 实测值,再查 SR 的 DATETIME→INT 路径是先转了别的中间表示(如 `yyyyMMddHHmmss` 数字)还是时区处理不同。4.2 语义(溢出返回 NULL)由版本开关处理,不在本单。

#### N-S8 `grouping_id()` 无参数被拒(需求负责人补充,2026-11-12 实测)
- 复现(Spark 方言):`select a, count(*), grouping_id() from (select 1 a, 2 b) t group by a grouping sets ((a),());`
- Spark 3.5.2 / 4.2:接受,`grouping_id()` 等于以全部 GROUP BY 列为参数;SR:`GROUPING functions required at least one parameters`。
- 做法:Spark 方言分析期把无参 `grouping_id()` 展开成 `grouping_id(<GROUP BY 列,按出现顺序>)`。先写 FE 测试断言上面语句非空输入时的 Spark 实测结果 `[(1,1,0),(NULL,1,1)]`(需在本机 Spark 3.5.2 跑一次确认原文),再实现。

#### N-S9 `try_divide` 在 ANSI 下报错(需求负责人补充,2026-11-12 实测;人定 Q1728:本轮修,不等二期)
- 复现:`set sql_dialect='spark'; set spark.sql.ansi.enabled=true; select try_divide(1,0);` SR 报 `Division by zero`;Spark 3.5.2/4.2 返回 NULL。
- 根因:`SparkMathAggFunctions.java:118` 把 `try_divide` 直接映射成 `ArithmeticExpr.DIVIDE`,ANSI 的 SET 置了 sql_mode 除零位后 `arithmetic_expr.cpp:304` 报错。
- 做法:映射成不受除零位影响的形式,例如 `if(b = 0, NULL, a / b)` 的参数级包装(a、b 只求值一次,用现有单次求值包装);先写 FE/e2e 测试断言 ANSI 开、关两种情况下都为 NULL。

#### N-S10 关 ANSI 时的补测差异(需求负责人补充,2026-11-12,先核对 allowlist 再定)
用例 `handbook/plans/active/2026-11-12-spark42-alignment/research/ansi-probe/an.sql`,对照 `cmp-an.txt` 的 42f(与 3.5.2 关 ANSI 结果相同)与 SRf 两行。测试实例构建是否等于分支尖端未核对,先在分支构建上复测:
| 用例 | Spark(关 ANSI) | SR | allowlist |
|---|---|---|---|
| `1 = '1.5'` | true(字符串按 INT 截断) | 0 | 未见 |
| `1 in ('x')` | false | NULL | 未见 |
| `2147483647 + 1`、`-(-2147483648)` | -2147483648(INT 回绕) | 2147483648 | 未见(abs 已登记接受) |
| `round(2147483647, -1)` | -2147483646 | 2147483650 | 未见 |
| `cast(12345678901.9 as decimal(5,1))` | NULL | 12345678901.9(**超出声明精度原样返回**) | 未见 |
| `cast(128 as tinyint)`、`cast(1.5e10 as int)` | -128、2147483647 | NULL、NULL | `cast_f_to_int` 已登记 |
| `date_add('2026-01-01','1.5')` | 报错 SECOND_FUNCTION_ARGUMENT_NOT_INTEGER | NULL | 未见 |
| `parse_url('http://a b','HOST')` | NULL | `a b` | 未见 |
| `sequence(1,5,0)` | 报错 | `[]` | 未见 |
| `'abc' like 1` | false | 分析期报错 | 未见 |
处理:每条先在分支构建上复测;已登记的跳过;其余按"能小改就对齐,否则登记 allowlist 并写进 docs/en"分流,各写一条先红的测试。DECIMAL 精度那条是静默错值,优先。

## 4. 决定与推荐处理(2026-11-11)

| 项 | 状态 | 处理 |
|---|---|---|
| N-I6 护栏范围 | **人已定** | 仅 Spark 方言,报错。按 N-I6 步骤执行。 |
| N-I2 `user()` 格式 | 推荐:修 | 改为裸用户名(按 N-I2 推荐方案)。理由:改动只在 FE、约半天;不修会让按 `current_user()` 过滤的视图静默返回 0 行,不适合当接受项。 |
| N-S4 DECIMAL→INT 溢出 | 推荐:对齐 | 生产口径是 ansi=false,Spark 的 `Decimal.toInt` 为截断后取低 32 位(回绕)。做法:BE 新增 `spark_decimal_to_int/bigint/smallint/tinyint`(unscaled 除以 10^scale 向零截断,取 int128 低位再截到目标宽度),FE 用 cast marker 在源为 DECIMAL、目标为整数时改名。先写 BE 单测断言 `cast(cast('12345678901.9' as decimal(20,1)) as int)` 的 Spark 实测值(在本机 Spark 3.5.2 跑出原文),再实现。ANSI 开启时保持报错。 |
| N-S6 Double.toString | 推荐:做,并入 N-I8 | 见 N-S6。生产 Spark 3.5.2 的 JVM 必然是旧算法,不做就会在字符串化与 percentile 回转上留下末位差异。按 N-I8 第 5 条的两层结构写,4.2 阶段只换常量。 |
| 4.2 生产 JVM | **人已定(2026-11-11):Java 21** | 4.2 阶段 FE 写入 `digit_mode = SHORTEST`(位数复用 Ryu,与实测 Spark 4.2.0 + Java 21 一致);3.5.2 阶段仍为 `JDK17`。本次实现不变,两种模式都要有单测。 |
| B3 ANSI cast 在 CASE 中报错 | **写明** | 施工方案 §9 已补"4.2 阶段之前必须解决"及推荐方案(见下)。本次不实现。 |

**B3 推荐方案(4.2 阶段实现,本次只写进施工方案)**:让 BE 的条件表达式对"可能报错"的分支按行选择求值。`VectorizedIfExpr`/`CaseExpr` 在 Spark 方言节点上,先算条件,再只对选中行构造子 chunk(用 filter 后的 selection)求值该分支,结果按位置散回。只对子树里含"会报错的表达式"(ANSI cast、`raise_error`、`spark_split_part` 等)的分支启用,其余分支保持现有整块求值,避免性能退化。这样 B3 与 B2(运行期 `split_part(…,0)` 由 NULL 改回报错)两个接受项可一并消除。


**起草代码时新暴露的事项(2026-11-11):人已确认全部按下表"推荐"执行。**

| 项 | 推荐 | 理由 / 做法 |
|---|---|---|
| D1 两参 `unix_timestamp`/`to_timestamp`/`to_date` 在夏令时缺口与重叠上与 Spark LEGACY 不同(范围外既有缺陷,N-I1 单参 VARCHAR 形式会继承) | 另立条目修,排在本单之后 | Asia/Shanghai 在 1940–1949、1986–1991 有夏令时。实测:`1986-05-04 02:30:00` Spark NULL / SR 515527200;`1986-09-14 01:30:00` 527016600 / 527013000;`1940-06-01 00:30:00` NULL / -933667200。改法要同时动 `spark_to_timestamp`/`spark_to_date`,本单不做,N-I1 的测试避开这些时刻,并在 allowlist 登记 3 条。 |
| D2 `from_unixtime` 年份超出 1..9999 返回 NULL(Spark 输出 5 位年或公元前年) | 接受,登记 | DATETIME 本身表示不了;写进 docs/en 与 allowlist。 |
| D3 夏令时重叠第二小时,带 `Z` 的格式打 `+0900`(Spark `+0800`) | 接受,登记 | 只在 1986–1991 每年 1 小时内出现;与 D1 一起修时再处理。 |
| D4 N-S2 新状态格式,新旧 BE 混部读不了 | 不需要兼容 | `spark_percentile_approx` 本身是本分支新增、未发布的函数,不存在旧格式的线上状态。实现时不必做版本协商。 |
| D5 N-S4 在 ANSI 开启时:SR 现状返回 NULL,Spark 报 CAST_OVERFLOW | 本次按现状(NULL),列入 4.2 清单 | 3.5.2 基线 ansi=false 不受影响;4.2 默认 ANSI,与 B3 一起在施工方案 §9 解决。docs/en 如实写 NULL。 |
| D6 N-I6 白名单是否放行 min/max/bool_or 等与重复无关的函数 | 不放行 | 这种形状(常量 UNION + 多 DISTINCT)本就少见,显式报错比静默放行安全;白名单只保留 BE 有去重证据的 4 个:`array_agg`、`group_concat`、`spark_collect_list`、`spark_collect_set`。 |
| D7 N-I6 护栏不覆盖 Spark 方言建的视图(视图体按 StarRocks 方言重新解析,节点没有方言标记) | 接受,登记 | 这是"按节点判断"的直接后果;视图体里 Spark 专有的函数已在建视图时改名固化,只有这类上游形状漏网。写进 docs/en。 |
| D8 N-I2 是否连 `session_user()` 一起改 | 不改 | Spark 3.5.2 没有 `session_user()`,现有测试按此断言;整改单原文作废。 |

## 5. 未覆盖、未能验证

- 跨 BE 合并:集群只有 1 个 BE,只验证了单 BE 两阶段和四阶段;序列化按本机字节序。
- percentile_approx 大数据量逐位对照:`id%997`、30 万行、accuracy 100 时,Spark 得 497,SR 得 498;SR 在 auto 与 force_streaming 下也不同。差异属于合并顺序,在精度界内,已登记。没有在 local[1] 单线程下做逐位对照。
- resolve_civil_fields:只读代码加抽查,结论成立;只被 spark_* 调用,不影响默认方言。
- pmod 的 DECIMAL256 中间和只测了 1 条;N-B1 改完后要重做类型矩阵。
- ANSI 下 TINYINT/SMALLINT 列转换只抽查了报错路径。
- B1 与物化视图改写没有测。
- FE/BE 单测通过的数字来自实现方自报,复审没有构建。

## 6. 实现草稿(可直接照抄,2026-11-11)

所有草稿都在 `handbook/plans/active/2026-11-11-review-r2-drafts/`(未提交)。草稿里提到的 `/tmp/claude-1026/.../scratchpad/drafts/` 路径,对应这个目录。

| 文件 | 内容 | 状态 |
|---|---|---|
| `fe-drafts.md` | FE 各条:修改位置、代码、单测、csv/docs/allowlist/probes 同步文本、风险与停下条件 | 未构建 |
| `fe/fe-all.patch` | 29 个文件的完整补丁(源码、测试、docs/en、csv),含现有测试的同步修改 | 在 HEAD `37dc17ce0cf` 上 `git apply --check` 通过;FE 单测一条未跑 |
| `be-drafts.md` | BE 各条:修改位置、函数全文、functions.py 注册行(fn_id 400054–400076)、gtest、CMakeLists 登记、风险 | 未在 StarRocks 环境编译 |
| `be/java_double_to_string.{h,cpp}`、`be/java_double_to_string_test.cpp` | N-I8/N-S6 完整文件,拷到 `be/src/util/`、`be/test/util/` | g++ 单独编译;52 万 double + 40 万 float 与 Java 17/21 逐字节对拍一致,UBSan/ASan 无报告 |
| `be/harness/` | 对拍工具源码(`gen.py` 生成语料,`J.java`/`V.java` 出 Java 结果,`h2.cpp` 出 C++ 结果;`inc/ryu/ryu.h` 是 Ryu 替身) | SHORTEST 模式只用替身对拍过 |
| `fe/probe*.sql/out`、`be/sp*.out`、`be/bd.jsh` | 测试期望值的 Spark 3.5.2 / SR / jshell 实测原文 | — |

**使用顺序**

1. BE 先行(FE 解析新函数依赖 functions.py 注册):按 `be-drafts.md` 每条"先写 gtest 跑红 → 粘贴实现 → 注册 → 跑绿"。
2. 再 `git apply handbook/plans/active/2026-11-11-review-r2-drafts/fe/fe-all.patch`,但**不要一次性应用后直接跑绿**:按 TDD,先只应用每条的测试部分跑出红,再应用实现部分。`fe-drafts.md` 每节分开给了测试与实现,按节手工应用更稳妥;整份 patch 用来核对最终结果。注意:BE 函数未注册前 FE 测试报 `No matching function`,这不算"红"。
3. 每条完成后按"验证"跑 FE/BE 测试、harness 分组与实机 SQL(9030 先 `set time_zone='Asia/Shanghai'`,其默认是 Asia/Taipei)。

**两份草稿的契约核对(需求负责人,2026-11-11)**

- 函数名一致:FE 改写用到的新函数 spark_pmod、spark_unix_timestamp、spark_from_unixtime、spark_upper/lower、spark_bool_to_string、spark_double/float_to_string、spark_decimal_to_tinyint/smallint/int/bigint,在 BE 草稿里都有注册。`spark_current_user` 与 `spark_cast_string_source` 是 FE 内部的信息函数和标记,分析期就被消掉,BE 不需要。
- pmod DECIMAL:两个操作数同一 DECIMAL 族,各自 (p,s) 可以不同,由 BE 对齐;FE 结果类型按 Remainder 规则在 `DecimalV3FunctionAnalyzer` 计算。两边一致。
- decimal→int:BE 只注册 DECIMAL128 输入,FE 需把 DECIMAL32/64 源先 cast 到 DECIMAL128(沿用 `spark_ceil` 的先例);实现时核对 FE 补丁里是否已有这一步,没有就补。
- **缺口,FE 草稿未覆盖**:BE 草稿让 `spark_percentile_approx` 接收第 4 个常量参数 `TINYINT digit_mode`(用于 DOUBLE→DECIMAL 回转),FE 补丁没有追加这个参数。实现时补上:在 Spark 方言改写 `percentile_approx`/`approx_percentile` 时追加 `IntLiteral(DIGIT_MODE_JDK17, TINYINT)`(没有 accuracy 时先补默认 `10000`,保证位置固定为第 4 个);FE 的聚合函数签名增加 4 参形式;测试断言计划为 `spark_percentile_approx(x, 0.5, 10000, 0)`。若 BE 在 merge 阶段 `ctx->get_constant_column(3)` 取不到该参数,停下回报(备选是把 digit_mode 序列化进中间状态)。

**草稿起草者列出的停下条件(实现时遇到就回报,不要自行发挥)**

- N-I6:红测不报错,说明方言标记在某条改写重建 CallOperator 时丢了(清单见 `fe-drafts.md` N-I6 节),在丢失处补 `withSparkDialectOf` 后再试;若单测环境的 `runningUnitTest` 让该 SQL 被提前改写而红不起来,也停下。
- N-S3:`array_join(array_concat(...))` 方案需要压测,不过就改用 BE `spark_concat_ws`,并回报。
- N-I3:FE 折叠(Java `Locale.ROOT`)与 BE(ICU)是否逐字一致,要以 BE 单测为准,不一致就禁止 FE 折叠。
- SHORTEST 模式:必须用真 Ryu 重跑 `be/harness` 语料,作为 L0 证据贴出。

## 复核记录(需求负责人,2026-11-11)

在 9030 实机(Spark 方言)与本地 Spark 3.5.2(ansi=false)上重跑:

| 项 | SR | Spark 3.5.2 |
|---|---|---|
| N-B1 `pmod(cast(rand()*100 as int)-50,7)` 20 万行 min/max | -6 / 6 | 0 / 6 |
| N-I1 `unix_timestamp(timestamp 1960-06-01 12:00)`、`unix_timestamp('1969-12-31 23:59:00')`、`from_unixtime(-28860)` | 0、0、NULL | -302472000、-28860、1969-12-31 23:59:00 |
| N-I2 `user()`、`current_user()` | `'root'@'127.0.0.1'`、`'root'@'%'` | app、app |
| N-I7 `cast(true as string)`、`concat('a',true)`、`concat_ws(',',true,false)` | 1、a1、1,0 | true、atrue、true,false |
| N-I6 常量 UNION 上 `count(distinct x), sum(distinct x)` | 3、4 | 2、3(上一轮已实测) |

用例文件:`.../scratchpad/review2/chk.sql`(SR)、`.../scratchpad/review2/sp/chk.sql`(Spark)。
