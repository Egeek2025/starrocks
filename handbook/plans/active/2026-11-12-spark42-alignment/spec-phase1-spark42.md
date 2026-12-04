# 规格:Spark 方言对齐 Spark 4.2(一期:关 ANSI + LEGACY)

- 日期:2026-11-12;状态:**已验收**(2026-11-12 人确认"验收通过")。实现在分支 `feature/spark-sql-dialect-4.1` HEAD `3e81995c7c7`(6 个提交,未 push);审查记录 `drafts-p1/review-impl-r{1..4}.md`。拷问 Q1712–Q1721 见 `grill-state.md`。
- 前置:交接单 `../2026-11-11-spark-alignment-code-review-r2.md` 全部整改完成、3.5 的提交拆分完成;本期在同一分支另起阶段。
- 依据:`research/spark42-version-design.md`(事实 F1–F10、差异全景、逐条实现表 V1–V9d)与 `research/evidence-v42/`、`research/ansi-probe/`(实测原文)。
- 格式:前六节按 to-spec 模板;第 7 节"实现细节"是人要求的施工步骤,含文件与类名,以本分支 37dc17ce0cf 为准,动手前先核对。

## 1. Problem Statement

生产 Spark 即将从 3.5.2 升级到 4.2(JDK 21,`spark.sql.ansi.enabled=false`,`timeParserPolicy=LEGACY`)。StarRocks 的 Spark 方言(`sql_dialect='spark'`)现在只按 3.5.2 对齐:

- 同一条 SQL 在 Spark 4.2 上的结果与在 SR Spark 方言上不同,且多数是静默的:时间戳转整数溢出(4.2 NULL、3.5 回绕、SR 另一个值)、`GROUPING SETS (())` 空输入行数、`split` 空正则、`collect_set` 对 NaN 去重、`Double.toString` 位数等。
- 4.2 新写法(`::`、`<<`、`session_user()`)在 SR 上报语法错或"不支持",3.5 应报错的写法(嵌套同名 CTE)SR 却放行。
- 会话变量 `spark_version` 已存在但没有任何读取点;ANSI、时间解析策略的有效值散落在多处直接读 `SessionVariable`,分析期读到的是"查询时"的会话而不是"写 SQL 时"的语义。

## 2. Solution

- 不新开方言。`sql_dialect='spark'` 不变,新增/改造三个会话变量:`spark_version`(3.5/4.2)、三态 `spark_ansi_enabled`、新增 `spark_time_parser_policy`;各自的 `default` 跟随版本。
- 每条语句解析时计算一次不可变的语义快照 `SparkSemantics`,挂在该语句所有 Spark 方言节点上;解析期与分析期只读快照。
- 所有因版本而不同的行为,在解析期或分析期固化成不同的函数名或常量参数;BE 不读任何 `spark_*` 变量。视图保存的是改写后的 SR SQL,所以视图天然保持建视图时的版本语义。
- 一期只保证 `ansi=false` + LEGACY 完整对齐 4.2;CORRECTED 维持现状;EXCEPTION 按 CORRECTED 处理并给警告;ANSI 是二期(`spec-phase2-ansi.md`)。
- 4.2 新增的 135 个函数一律明确报"不支持"(`session_user` 例外);新语法只支持 `::`、`<<` `>>` `>>>`,其余报"不支持";3.5 下这些全部按语法错误拒绝。

## 3. User Stories

1. 作为从 Spark 4.2 迁来的分析师,我想 `SET spark_version='4.2'` 后同一条 SQL 在 SR 得到与 Spark 4.2 相同的结果,以便直接复用报表 SQL。
2. 作为仍在 Spark 3.5 的用户,我想不设任何变量时行为与现在完全一样,以便升级 SR 不影响我。
3. 作为管理员,我想用用户属性 `session.spark_version` 给一类账号设默认版本,以便不改应用代码。
4. 作为用户,我想 `SET spark.sql.ansi.enabled=false` 与 `SET spark_ansi_enabled=false` 效果相同,以便照搬 Spark 的 conf 写法。
5. 作为用户,我想 `SET spark.sql.legacy.timeParserPolicy=LEGACY` 被接受并生效,以便与生产 conf 一致。
6. 作为用户,我想 `spark_version` 设成 3.5、4.2 以外的值时立刻报错,以便发现拼写错误。
7. 作为 4.2 用户,我想 `cast(timestamp'2300-01-01' as int)` 返回 NULL;作为 3.5 用户,我想它返回 Spark 3.5 的回绕值 1823828608。
8. 作为 4.2 用户,我想 `select count(*) from t where false group by grouping sets (())` 返回一行 `0`;3.5 下仍为 0 行;`((),())`、`((a),())`、ROLLUP、CUBE 两版都保持 0 行。
9. 作为 4.2 用户,我想 `a ! in (1)`、`a ! between …`、`a ! like …`、`is ! null` 报语法错误,而 `!a` 仍是 NOT。
10. 作为 3.5 用户,我想嵌套同名 CTE 报 AMBIGUOUS_ALIAS_IN_NESTED_CTE 风格的错误;作为 4.2 用户,我想内层定义优先。
11. 作为 4.2 用户,我想 CTE 名只有大小写不同时报 DUPLICATED_CTE_NAMES;NATURAL JOIN 的列匹配遵循大小写设置。
12. 作为 4.2 用户,我想 DOUBLE/FLOAT 转字符串与 Spark 4.2 + JDK 21 逐字相同(最短表示);3.5 下保持 JDK 17 的位数。
13. 作为 4.2 用户,我想 `split('abcd','',2)` 返回 `["a","bcd"]`;3.5 下返回 `["a","b"]`。
14. 作为 4.2 用户,我想 `collect_set` 把多个 NaN 去重成一个;3.5 下 NaN 不去重;两版都把 0.0 与 -0.0 视为相同。
15. 作为 4.2 用户,我想 `session_user()` 返回裸用户名;3.5 下它报"函数不存在"。
16. 作为 4.2 用户,我想 `1::string` 等同 `cast(1 as string)`,`5 << 1` 等于 10,`-8 >> 1`、`-8 >>> 1` 与 Spark 相同;3.5 下这些是语法错误。
17. 作为 4.2 用户,我想 `|>`、`QUALIFY`、`SELECT * EXCEPT`、SQL 脚本、`EXECUTE IMMEDIATE` 等报明确的"Spark 4.2 语法暂不支持:<名称>",而不是含糊的语法错误或被静默回退到 StarRocks 解析器。
18. 作为 4.2 用户,我想调用 4.2 新增函数(如 `percentile_cont`、`st_*`)时得到"Spark 4.2 函数暂不支持:<名>"。
19. 作为视图作者,我想在 3.5 会话建的视图在 4.2 会话查询时仍是 3.5 语义,反之亦然。
20. 作为物化视图作者,我想物化视图的刷新结果不随刷新时的会话变量改变。
21. 作为用户,我想 `EXPLAIN` 能看出走的是哪个版本的函数(函数名或常量参数可见),以便排查。
22. 作为用户,我想 `spark_time_parser_policy` 为 EXCEPTION 时收到一条警告,说明按 CORRECTED 处理。
23. 作为维护者,我想差分测试能 `--spark-version 4.2` 对照 Spark 4.2.0 + JDK 21,以便持续验证。
24. 作为维护者,我想 allowlist 能对同一探针在 3.5 与 4.2 下给出不同处置。
25. 作为维护者,我想有一条守护测试禁止 Spark 方言代码绕过快照直接读 `spark_*` 会话变量,以便视图语义不会悄悄漂移。
26. 作为维护者,我想 `docs/en` 的 Spark 方言文档写清版本开关、默认值、已知差异与不支持清单。
27. 作为默认方言用户,我想以上改动对 `sql_dialect='StarRocks'` 零影响。

## 4. Implementation Decisions

- **开关模型**(Q1714):`spark_version` 取值 `3.5`/`4.2`,默认 `3.5`,写入时校验;`spark_ansi_enabled` 从布尔改为字符串三态 `default/true/false`(旧值 `true/false` 原样有效),`default` 的有效值 = `version == 4.2`;新增 `spark_time_parser_policy` 取 `default/LEGACY/CORRECTED/EXCEPTION`,`default` 的有效值为 3.5 → EXCEPTION、4.2 → CORRECTED;`spark_legacy_size_of_null` 的有效值 = 变量值 && !有效 ANSI。`SET spark.sql.legacy.timeParserPolicy` 映射到新变量;版本不接受 `spark.*` 形式。
- **语义快照**(Q1714):不可变值对象 `SparkSemantics{version, ansi, timeParserPolicy, sizeOfNull, digitMode, caseSensitive}`,只有一个工厂方法从 `SessionVariable` 计算。解析器入口每条语句算一次;Spark 方言构造的 `FunctionCallExpr` 用"持有快照"替代现有的 `sparkDialect` 布尔(`isSparkDialect()` 改为快照非空)。分析期改写从节点取快照,不再读会话。
- **固化规则**:版本差异必须落在改写结果里(函数名或常量参数),不得在 BE 运行期判断。BE 新函数/新参数一律常量。
- **语法差异**:解析期根据快照处理。`!` 的限制在 AST 构造处按 token 文本判定;`::`、移位运算需要语法文件新增 token 与规则,3.5 下由构造器报语法错误;不支持的 4.2 结构用专门的"不支持"异常,并保证不会触发向 StarRocks 解析器的方言回退(或回退后仍报同一错误)。
- **函数差异**:`spark_split` 增加常量参数 `legacy_truncate`;`spark_collect_set` 增加常量参数 `dedup_nan`(并修 ±0.0);时间戳转整数新增 4.2 变体(溢出 NULL);`session_user` 在 4.2 映射到现有 `SPARK_CURRENT_USER` 信息函数。
- **计划形状差异**:4.2 下"恰好一个空分组集"改写为全局聚合;3.5 下嵌套同名 CTE 在解析期报错。
- **不支持清单**:4.2 新增函数名单与新语法名单以数据形式维护(与现有 `SparkFunctionCatalog` 的不支持表同一机制),错误文本带"Spark 4.2"字样;3.5 下这些函数名报"函数不存在"(与 Spark 3.5 一致)。
- **视图**(Q1720):不改元数据格式;靠固化规则保证。
- **差分测试**:harness 增加版本维度;4.2 侧 Spark conf 固定为 `ansi=false`、`timeParserPolicy=LEGACY`、session 时区 Asia/Shanghai,JVM 用 JDK 21;allowlist 加版本列。

## 5. Testing Decisions

- 好测试只看外部行为:SQL 进、结果出(值、类型、错误类),不断言内部类名或改写细节;唯一例外是 `EXPLAIN` 里能看出固化的函数名/常量,用于证明视图稳定。
- **最高接缝:差分 harness**(`tools/spark-compat/diff`):每个用户故事至少一条探针,同一探针在 `--spark-version 3.5` 与 `4.2` 下各对照一次 Spark 实测;这是验收的主证据。
- **FE 接缝**:`fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/` 现有测试风格(参照 `SparkFunctionSemanticsTest`、`SparkInformationFunctionAlignmentTest`、`SparkCommandSetTest`、`SparkStatementDialectGuardTest`):快照有效值矩阵、SET 映射、语法拒绝、视图双向固化、守护测试。
- **BE 接缝**:只给新增常量参数的函数补 UT(参照现有 `SparkStringFunctionsTest` 与 `array_agg` 相关测试),期望值取自 Spark 实测原文。
- 测试先行:每一项先写 harness 探针或 FE/BE 测试并看到失败(失败原因必须是行为不符),再实现。

## 6. Out of Scope

- ANSI 语义(类型推导、运行期报错、惰性求值):二期。
- CORRECTED/EXCEPTION 下格式化与解析族的完整对齐;EXCEPTION 的"跨版本不一致即报错"语义。
- 4.2 新增函数与新语法的实际实现(除 `session_user`、`::`、移位运算)。
- encode/decode(SR 本就不支持,两版都拒绝)。
- 平台(onedata)侧如何设置 `sql_dialect`、`spark_version`:不在本规格。
- `storeAssignmentPolicy`、`createHiveTableByDefault`(生产 3.5.2 与 4.2 一致)。

## 7. 实现细节:参考代码与照抄说明(2026-11-12 更新)

**参考代码已写好**:`drafts-p1/p1-all.patch`,65 个文件,+5520/-483,基线 `dfb652d5ecc`(r2 整改已提交);已在干净的基线上 `git apply --check` 通过。各部分的逐项说明在 `drafts-p1/{fe-a,fe-b,be,tool}/notes.md`,合并与集成在 `drafts-p1/integration-notes.md`,共享契约在 `drafts-p1/contract.md`,期望值在 `research/evidence-p1/expected.md`。原施工步骤 S1–S5 的设计保留在本节末尾的"原设计"中,与草稿冲突时**以草稿和 expected.md 为准**。

### 7.1 已验证到什么程度

| 部分 | 已做 | 未做(实施人员第一步) |
|---|---|---|
| FE(会话变量、快照、映射、解析器) | ANTLR 4.9.3 重新生成语法并编译;改动源码 `javac` 零错误;Spark 方言全部测试类 387/387 通过;关键项有撤改即失败证明 | 正式构建 `./build.sh --fe`、`run-fe-ut.sh`、checkstyle |
| BE(时间戳转整数、spark_split、移位、collect_set、N-I9) | 核心算法抽成 `spark_dialect_kernels.h`,宿主机 g++ 与 Spark 3.5.2/4.2.0 对拍约 2.2 万组全部一致,故障注入能失败;`regexp_split` 修复先红后绿 | BE 编译与 gtest(`be/notes.md` 第 4、5 节有命令) |
| 工具(harness 版本维度) | 25 个单测通过;3.5 输出与改动前逐条相同;62 个 v42 探针在 Spark 两版上与 expected.md 一致 | 连 SR 跑 `--spark-version 4.2` 全量基线(需要 SR 新构建与共享环境时段) |

### 7.2 照抄顺序

每步:应用对应文件 → 构建 → 先跑该步测试(在基线上应为红,原因是行为不符)→ 实现后为绿 → 回报里贴输出。

1. **工具**(可最先,独立):`tools/spark-compat/diff/**`。运行 `python3 -m unittest test_allowlist`;`python3 run.py --spark-only --spark-version 4.2 --only 'v42_*'`。
2. **BE**:`be/src/exprs/{spark_dialect_kernels.h, spark_date_functions.*, math_functions.*, string_functions.*, regexp_split.*, agg/array_agg.h, agg/factory/aggregate_resolver_others.cpp}`、`be/test/**`、`gensrc/script/functions.py`(400077–400087)。先跑 `regexp_split_test`(N-I9,基线红)与 `spark_{date,math,string}_functions_test`、`aggregate_test`;注意两阶段聚合 merge/final 阶段能读到 `spark_collect_set` 的常量第 2 参,在真实集群上验证。
3. **FE 快照与会话变量**:`SessionVariable`、`SparkConfMapper`、`SetStmtAnalyzer`、`SparkSemantics`(新)、`SparkDialect`、`SparkAstBuilder`、`FunctionCallExpr`、`SparkExprs`、`Spark2SRFunctionCallTransformer`、`SparkFunctionCallTranslator`、`SparkCaseInsensitiveNames`、`ExpressionAnalyzer`(sparkRewriteContext)。测试:`SparkSemanticsTest`、`SparkSemanticsUsageTest`、`SparkCommandSetTest`;S2 合入后 3.5 全量 harness 必须与合入前一致(纯重构)。
4. **FE 映射**:`SparkFunctionRewriter`、`SparkMathAggFunctions`、`SparkStringFunctions`、`FunctionSet`、`Spark42NewFunctions`(新)、`FunctionAnalyzer`、`SlotRef`、`SelectAnalyzer`、`ExpressionAnalyzer`(collect_set 两参、列优先的 current_user)。测试:`SparkVersionAlignmentTest`、`SparkFunctionTest`、`SparkCommandMiscTest`。
5. **FE 解析器**:两个 `.g4`、`SparkExprBuilder`、`SparkRelationBuilder`、`SparkGroupingClauses`(新)、`Spark42UnsupportedSyntax`(新)、`SparkOutputNaming`。测试:`SparkVersion42ParserTest`、`SparkVersion42PlanTest`。
6. **端到端**:部署新构建,`run.py --spark-version 3.5` 与 `--spark-version 4.2` 全量;4.2 的剩余差异先对照 `research/spark42-version-design.md` §3 与本规格第 6 节,再决定登记 allowlist,不要直接 `--update-allowlist`。
7. **文档**:`docs/en/sql-reference/Spark_sql_dialect.md` 按原设计 S5 第 2 条写(草稿未含文档);`docs/zh`、`docs/ja` 不改。

### 7.3 草稿相对原设计的变化(已按实测定)

- **快照传递**:解析期用 `SparkSemantics.enter/current` 作用域(注册回调拿不到会话);分析期只读节点上的快照,守护测试禁止分析期读会话。`SparkCaseInsensitiveNames.bind` 拿不到节点,经 `SparkSemantics.of(session)` 读,列入白名单。
- **EXCEPTION 警告**:4.1 没有 SHOW WARNINGS 通道,只在 `SET` 时按 `SparkSetStmt` 现有 notice 写日志。
- **Spark 语义错误一律抛 `SemanticException`**,不触发方言回退;4.2 不支持语法在回退前识别。
- **时间戳转整数**:常量参数 `null_on_overflow` 代替两套函数名;DATE 源返回类型化 NULL;字面量 `TIMESTAMP` 源也改写。同时修掉 3.5 的错误(SR 原先按 `yyyyMMddHHmmss` 数字转)。
- **`current_user`/`user`/`session_user` 列优先**:Spark 两版无括号写法都是"有同名列取列,否则当函数"(`su.sql`);草稿用 `SlotRef` 回退标记实现,`session_user` 只在 4.2 带标记。同时修掉 3.5 的错误(SR 原先总当函数)。
- **`current_date`/`current_timestamp`/`current_time` 列优先**(已做):与上一条同一机制,回退标记泛化为"回退表达式"(`SlotRef` 持有待克隆的未分析表达式和结果列名)。`current_date`/`current_timestamp` 两版都带标记(含反引号写法),无同名列时换入的就是带括号写法翻译出的函数,所以计划(分区裁剪、常量折叠)、视图定义文本、列名(`current_date()`)与带括号写法一致;有同名列时列名取查询里的写法。`current_time` 只在 4.2 带标记,无同名列时分析期报 `Spark 4.2 syntax is not supported yet: CURRENT_TIME`(TIME 类型一期不支持),3.5 下是普通列。`current_path` 仍在解析期报不支持。
- **日期与整数的加减**(已做,2026-11-12 人定并入一期):Spark 方言里 `date ± n`、`n + date`(n 为 TINYINT/SMALLINT/INT)改写成现有的 `date_add`/`date_sub` 映射,结果是 DATE;Spark 报错的形式(`date` 与 BIGINT/DECIMAL/DOUBLE/FLOAT/字符串/BOOLEAN/日期相加减,`n - date`,`timestamp ± n`,`date`/`timestamp` 的 `* / % div`)按 Spark 的错误类报错(3.5 与 4.2 只有措辞和未定型 `NULL` 操作数的差异,按 `SparkSemantics` 分支);结果是 interval 的形式(`date - date`、`timestamp - timestamp`、`date - timestamp` 等)报 `Spark interval result is not supported yet: <表达式>`。解析期给 Spark 方言的 `+ - * / % div` 打标记,分析期按操作数类型改写(无日期/时间戳操作数时计划与改前逐字相同),`current_date - 7` 因此能裁剪分区,无别名时列名取 `date_sub(dt, 7)`。同时修掉 3.5 的静默错值。
- **移位**:两版的 `shiftleft/shiftright/shiftrightunsigned` 都改用 Java 语义的 `spark_shift_*`,操作数非 INT/BIGINT 先按 Spark 方言 CAST 转 INT,BIGINT 移位数 `& 63` 后转 INT。同时修掉 3.5 的 `shiftrightunsigned(-8,1)=124`。
- **`collect_set`**:两版都把 ±0.0 视为同一元素;3.5 保留首次出现的原值、多个 NaN 不去重;4.2 输出归一化值、NaN 去重(`cs.sql` 实测)。
- **`spark_split`**:空正则按 UTF-8 字符切;只在 limit 为正常量时使用;顺带修 N-I9(`regexp_split` 空正则不终止)。
- **V2**:4.2 下恰好一个空分组集改为全局聚合,`grouping_id()` 替换成 `CAST(0 AS BIGINT)`;无参 `grouping_id()` 两版都在解析期展开(r2 N-S8)。
- **V5/V7**:3.5 规则照 Spark `assertNoNameConflictsInCTE`(CTE 定义体与表达式子查询开头的 WITH);4.2 大小写重名报 `DUPLICATED_CTE_NAMES`;3.5 完全相同的 CTE 重名也报错(Spark 3.5.2 本就报,SR 原先放行)。

### 7.4 草稿中已按推荐处理、实施时可推翻的取舍

1. 3.5 下 `<<`、`>>`、`::` 抛 `SemanticException`(不回退;SR 解析器本也读不了)。
2. 4.2 会话开着 `enable_dialect_downgrade` 时,`QUALIFY`、`SELECT * EXCEPT` 报"不支持",不再回退到 SR 解析器按 SR 语义执行(Q1718)。
3. 3.5 下 `|>` 报错的 token 文本是 `'|>'`,Spark 原文是 `'>'`;错误类相同,不再细调。
4. 4.2 下 `spark_ansi_enabled=default` 的有效值是 ANSI 开,一期不实现 ANSI,使用 4.2 时须显式 `SET spark.sql.ansi.enabled=false`;文档写明。

### 7.5 已知局限(不在一期)

- `group by grouping sets (())` 且没有任何聚合函数时,4.2 返回恰好一行,SR 改写后返回每个输入行。
- `group by a grouping sets (())` 被 SR 报错(3.5 缺口);NATURAL JOIN 整体不支持(3.5 缺口)。
- `select array(1)[0] >> 1` 在 Spark 4.2 本身就是语法错误,SR 照抄同一行为。
- 非空正则走 RE2,与 `java.util.regex` 在零宽匹配等处不同(既有限制)。
- DOUBLE/FLOAT 转 INT 的饱和与 NaN(移位会跟随),属既有 CAST 差异(allowlist `cast_f_to_int`)。
- lambda 体内的无括号 `current_user`、`current_date` 等不走列优先替换。

### 7.6 原设计(保留供对照)


每步先红后绿;步骤间可并行的标"可并行"。行号以 37dc17ce0cf 为准,r2 整改后会漂移,按符号定位。

#### S1 会话变量与 SET 映射(FE,1 天)

1. `qe/SessionVariable.java`
   - `SPARK_VERSION`(约 925、2939 行):保留字符串;在 setter 与 `VariableMgr` 写入路径校验只接受 `3.5`、`4.2`(参照同文件现有枚举型变量的校验写法;若无现成机制,在 `SetStmtAnalyzer` 对该变量名加校验),错误文本 `spark_version must be one of 3.5, 4.2`。
   - `SPARK_ANSI_ENABLED`(约 927、2942 行):类型从 `boolean` 改为 `String`,默认 `"default"`,接受 `default/true/false`(大小写不敏感,存小写)。删除 `isSparkAnsiEnabled()`,改为 `getSparkAnsiEnabledRaw()`(只给快照工厂用)。
   - 新增 `SPARK_TIME_PARSER_POLICY = "spark_time_parser_policy"`,`String`,默认 `"default"`,接受 `default/LEGACY/CORRECTED/EXCEPTION`(存大写,`default` 存小写)。
   - `SPARK_LEGACY_SIZE_OF_NULL` 不变,getter 改名 `getSparkLegacySizeOfNullRaw()`。
2. `qe/SparkConfMapper.java`
   - `case "spark.sql.ansi.enabled"`(约 149 行):写 `SPARK_ANSI_ENABLED` 为 `"true"/"false"`(现状),一期**保留** `applyAnsiSqlMode` 行为不变(二期改)。
   - 新增 `case "spark.sql.legacy.timeparserpolicy"`:校验取值后写 `SPARK_TIME_PARSER_POLICY`;`RESET` 分支(约 193–200 行)把它恢复为 `default`。
   - `spark.sql.legacy.sizeofnull` 不变。
3. 测试(先红):`SparkCommandSetTest` 增加:三个变量的合法/非法取值;`SET spark.sql.legacy.timeParserPolicy=LEGACY` 后 `SHOW VARIABLES LIKE 'spark_time_parser_policy'` 为 `LEGACY`;`RESET` 恢复;`SET spark_ansi_enabled=true` 旧写法仍有效。

#### S2 语义快照 `SparkSemantics`(FE,1 天,依赖 S1)

1. 新建 `connector/parser/spark/SparkSemantics.java`(final、不可变、`equals/hashCode`):
   ```
   enum Version { V3_5, V4_2 }
   enum TimeParserPolicy { LEGACY, CORRECTED, EXCEPTION }
   enum DigitMode { JDK17, SHORTEST }   // 与 r2 N-I8 的 digit_mode 常量取值一致
   static SparkSemantics of(SessionVariable sv)  // 唯一工厂;sv 为 null 时返回 defaults()(3.5、ansi=false、EXCEPTION、sizeOfNull=true、JDK17)
   ansi = raw=="default" ? version==V4_2 : Boolean.parseBoolean(raw)
   timeParserPolicy = raw=="default" ? (V4_2 ? CORRECTED : EXCEPTION) : valueOf(raw)
   sizeOfNull = svRaw && !ansi
   digitMode = V4_2 ? SHORTEST : JDK17
   caseSensitive = sv.isSparkCaseSensitive()
   boolean warnExceptionPolicy()  // timeParserPolicy==EXCEPTION 时为 true,解析器据此加警告
   ```
   注意:一期按 Q1715,`EXCEPTION` 在实现上按 CORRECTED 走,`timeParserPolicy()` 对外返回 CORRECTED,另给 `requestedTimeParserPolicy()` 供警告与 EXPLAIN 使用。
2. 接线:
   - `SparkDialect.parse`(约 59 行):开头 `SparkSemantics semantics = SparkSemantics.of(sessionVariable);`,传给 `new SparkParser(sessionVariable, semantics)` 与 `new SparkAstBuilder(sessionVariable, semantics)`;EXCEPTION 时调用现有的 warning 通道(`ConnectContext` 的 warning 列表)写 `spark.sql.legacy.timeParserPolicy=EXCEPTION is treated as CORRECTED`。
   - `SparkParseOptions`:加 `SparkSemantics.Version version` 字段(`from(sv)` 内取 `SparkSemantics.of(sv).version()`),供语法门控。
   - `SparkAstBuilder`(约 62 行):构造参数加 `SparkSemantics`,传给 `SparkExprBuilder`,替换现有 `boolean ansiEnabled`;`SparkExprBuilder.java:705` 的 `foldStringCast` 改用 `semantics.ansi()`。
   - `sql/ast/expression/FunctionCallExpr.java`(约 70–85 行):`boolean sparkDialect` 换成 `SparkSemantics sparkSemantics`(可空);`isSparkDialect()` = `sparkSemantics != null`;`setSparkDialect(boolean)` 删除,所有调用点改为 `setSparkSemantics(semantics)`(`rg -n "setSparkDialect\("` 列出全部调用点,逐个改;拷贝构造函数/`clone` 要带上快照)。`CallOperator.sparkDialect` 保持布尔,转换处取 `isSparkDialect()`。
   - `SparkFunctionRewriter.Context`(约 111 行):新增 `SparkSemantics semantics()`;`ExpressionAnalyzer` 的 `sparkRewriteContext(scope)`(约 1194 行调用点)用 `node.getSparkSemantics()` 构造。`SparkFunctionRewriter.java:229` 改为 `ctx.semantics().ansi()`,`:327` 改为 `ctx.semantics().sizeOfNull()`。r2 整改新增的 `digit_mode` 常量来源改为 `ctx.semantics().digitMode()`。
   - `SparkCaseInsensitiveNames.java:74` 的 `isSparkCaseSensitive()` 改从快照取(该处若拿不到节点,经调用方传入)。
3. 守护测试 `SparkSemanticsUsageTest`(先写,先红):扫描 `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/**` 与 `ExpressionAnalyzer` 中 Spark 分支,断言除 `SparkSemantics.java` 外不出现 `getSparkAnsiEnabledRaw`、`getSparkVersion`、`getSparkTimeParserPolicy`、`getSparkLegacySizeOfNullRaw`、`isSparkCaseSensitive`。
4. 快照矩阵测试 `SparkSemanticsTest`:version × ansi(default/true/false) × policy(4 种) × sizeOfNull,断言有效值;`of(null)` 等于 `defaults()`。
5. 行为不变证明:S2 合入前后跑一遍 3.5 全量 harness,结果与 allowlist 完全一致(纯重构)。

#### S3 harness 版本维度(工具,2 天,可与 S4 并行)

1. `tools/spark-compat/diff/run.py`:
   - 加 `--spark-version 3.5|4.2`(默认 3.5)、`--spark-home`、`--java-home`;4.2 默认 `/opt/cluster/spark/oss-4.2.0` + `/usr/java/jdk-21.0.9`,3.5 保持现状。约 393、413 行写死的 `spark-sql_2.12-3.5.2.jar` 检查改为按版本取 jar 名(4.2 是 `spark-sql_2.13-4.2.0.jar`,以实际目录为准)。
   - Spark 侧 conf:两版都显式设 `spark.sql.ansi.enabled=false`(4.2 默认 true,必须显式关)、`spark.sql.legacy.timeParserPolicy=<policy>`、`spark.sql.session.timeZone=Asia/Shanghai`。参照 `research/evidence-v42/probe.py` 的 SparkSession 配置。
   - SR 侧每个会话先 `SET spark_version='<v>'`。
   - 结果文件名带版本:`spark_<version>_<policy>.jsonl`、`sr_<version>_<policy>.jsonl`。
2. `allowlist.csv`:列从 `probe,policy,side,...` 改为 `probe,version,policy,side,...`;迁移脚本把现有行全部填 `3.5`;`test_allowlist.py` 同步。
3. 先跑一次 4.2 基线(此时 SR 尚未实现 4.2 行为):预期差异就是 V1–V9 加上新函数/语法,把清单与 `research/spark42-version-design.md` §3 对一遍,多出来的项回报需求负责人,不要直接登记 allowlist。
4. 新增探针(`probes/` 下新建 `v42_*.sql` 组):用户故事 7–19 每条至少一条,原文取自 `research/evidence-v42/cases.sql`、`c2.sql` 与 `research/ansi-probe/gs.sql`。

#### S4 版本差异逐项(FE/BE,4–6 天,依赖 S2;各项之间可并行,同一文件的串行)

每项:先加 harness 探针 + FE/BE 测试,看到 4.2 下失败,再实现。

- **V1 时间戳转整数**(FE+BE)
  - 先修 3.5(r2 N-S7):BE 实现 `spark_timestamp_to_int(DATETIME) -> INT`:epoch 秒(按会话时区)取 `int64`,再 `static_cast<int32_t>` 取低 32 位;`spark_timestamp_to_bigint` 直接返回秒;smallint/tinyint 同理截位。
  - 4.2 变体 `spark_timestamp_to_int_null` 等:秒数超出目标类型范围返回 NULL。
  - FE:`SparkFunctionRewriter.rewriteCastSource`(约 223 行)增加"源为 DATETIME、目标为整数"分支,按 `ctx.semantics().version()` 选两个函数名之一;`functions.py` 新 fn_id 从 r2 已用的最大号之后顺排。
  - 探针:`cast(timestamp'2300-01-01 00:00:00' as int)`(3.5:1823828608;4.2:NULL)、`cast(timestamp'1900-01-01 00:00:00' as int)` 与 bigint/smallint/tinyint 各一,期望值先在两版 Spark 上实测落原文。
- **V2 空分组集**(FE 解析期)
  - `SparkRelationBuilder` 分组集构造处(约 640–675 行):当 version=4.2 且 grouping sets 列表**恰好一个且为空**、且没有其他 GROUP BY 表达式时,不生成 GroupingSets,改成不带 GROUP BY 的聚合(聚合函数照常);`grouping()`/`grouping_id()` 在这种形状下按 Spark 4.2 实测值替换为常量(先实测)。
  - 测试:`ansi-probe/gs.sql` 全部 10 条在两版下与 Spark 一致;特别覆盖 `((),())`、`((a),())` 不被改写。
- **V3 `!` 限制**(FE 解析期)
  - `SparkExprBuilder.visitPredicated`(约 188 行)及谓词构造处:当 `ctx.NOT()` 的 token 文本是 `!`、且是 `BETWEEN/IN/LIKE/ILIKE/RLIKE/IS NULL/IS TRUE/IS DISTINCT` 这些后缀形式,version=4.2 时抛语法错误(文本参照 Spark 4.2 实测 `[PARSE_SYNTAX_ERROR] Syntax error at or near '!'`);`visitLogicalNot`(约 170 行)不受影响。
  - 测试:`select 1 where 2 ! in (1)` 3.5 返回 1、4.2 报错;`select !true` 两版都为 false。注意关掉/打开 `enable_dialect_downgrade` 各测一次,确认 4.2 报错不会被回退吞掉。
- **V5 嵌套同名 CTE**(FE 解析期)
  - `SparkRelationBuilder` 的 CTE 构造(约 125–192 行):维护外层 CTE 名作用域栈;version=3.5 时,若内层 WITH 定义的名字与外层同名且在内层被引用,抛 `AMBIGUOUS_ALIAS_IN_NESTED_CTE` 风格错误(文本先实测 3.5.2 原文);4.2 保持现状(内层优先)。
  - 测试:`research/spark42-version-design.md` §3.1 的嵌套 CTE 探针。
- **V6 Double.toString 位数**:r2 N-I8 已建好两层结构,这里只把常量来源接到 `ctx.semantics().digitMode()`;探针取 r2 N-I8 的版本矩阵用例,在 4.2 下对照 JDK 21。
- **V7 CTE 大小写与 NATURAL JOIN**(FE)
  - CTE 名冲突:version=4.2 时,同一 WITH 中名字仅大小写不同即报 `DUPLICATED_CTE_NAMES`(不区分大小写比较,因 `spark_case_sensitive` 只允许 false)。
  - NATURAL JOIN:4.2 下列匹配按不区分大小写(caseSensitive=false)执行;先实测 3.5 与 4.2 的差异再决定是否需要改写,若两者在 caseSensitive=false 下结果相同则只加测试。
- **V8 新语法**(语法文件 + FE)
  - `fe/fe-grammar-spark/.../SparkSqlBaseLexer.g4`:新增 `DOUBLE_COLON: '::'`、`SHIFT_LEFT: '<<'`、`SHIFT_RIGHT: '>>'`、`SHIFT_RIGHT_UNSIGNED: '>>>'`(`>>` 与 `array<array<int>>` 冲突:Spark 4.2 的写法是 `SHIFT_RIGHT: '>>' {isShiftRightOperator()}?;`、`SHIFT_RIGHT_UNSIGNED: '>>>' {isShiftRightOperator()}?;`,用 lexer 语义谓词在类型尖括号内不产出该 token,见 Spark v4.2.0 `SqlBaseLexer.g4` 第 569–585 行(副本 `research/evidence-v42/` 未收,用 `git -C /home/app/workspaces/spark show v4.2.0:sql/api/src/main/antlr4/org/apache/spark/sql/catalyst/parser/SqlBaseLexer.g4` 取),照抄谓词及其 lexer 成员方法。)
  - `SparkSqlBaseParser.g4`:`primaryExpression` 加 `primaryExpression DOUBLE_COLON dataType #castByColon`;`valueExpression` 加移位运算的优先级层(位置照 Spark 4.2 语法:在加减与位与之间)。
  - `SparkExprBuilder`:`visitCastByColon` → 同 `visitCast`(非 TRY);移位 → SR 已有的 `bit_shift_left`、`bit_shift_right`、`bit_shift_right_logical`(`gensrc/script/functions.py` 约 249 行起;右操作数为 BIGINT,先确认 Spark 对负移位数和超宽移位数的结果并实测比对,结果类型与 Spark 一致:左操作数类型);version=3.5 时这些 visit 方法一律抛语法错误。
  - 其余 4.2 结构(`|>`、`QUALIFY`、`SELECT * EXCEPT`、`COLLATE`、`col:path`、SQL 脚本、`CALL`、`EXECUTE IMMEDIATE`、VARIANT/TIME/GEO 类型、`$$` 字符串):一期**不改语法文件**;它们在现有语法下已是语法错误。在 `SparkDialect.parse` 的错误出口加一层识别:version=4.2 且错误位置的 token 属于上述关键字/符号时,把错误改写为 `Spark 4.2 syntax is not supported yet: <名称>`。名称表放常量数组,附 R2 原文出处。
- **V9a `split`**(FE+BE):`SparkStringFunctions.java` `register("split", ...)`(约 366 行)给 `spark_split`(或现映射目标)追加常量 BOOLEAN 参数 `legacy_truncate = version==3.5`;BE 在"空正则 + limit>0"分支按参数决定:true → 结果截成 limit 个单字符;false → 前 limit-1 个单字符 + 剩余整体。依赖 r2 N-I9 先修掉内存超限。
- **V9b `collect_set`**(FE+BE):`SparkMathAggFunctions.java` 约 284–313 行给 `spark_collect_set` 追加常量 BOOLEAN `dedup_nan = version==4.2`;BE `exprs/agg/array_agg.h`(约 515、656 行的 IsSet 路径)哈希/比较时:先把 -0.0 归一为 0.0(两版都做,r2 N-I10);`dedup_nan` 为 true 时所有 NaN 归一为同一个规范 NaN。注意状态序列化格式不变,常量参数在 init 时读取。
- **V9c `session_user`**(FE):`SparkMathAggFunctions.java` 约 340 行 `register("user"...)` 旁增加 `register("session_user", c -> c.size()==0 && c.semantics().version()==V4_2 ? new InformationFunction(SPARK_CURRENT_USER...) : null)`;3.5 下返回 null 交由"函数不存在"报错。若注册回调拿不到快照,给回调上下文 `c` 增加 `semantics()`。
- **V9d 新增函数**:`SparkFunctionCatalog` 不支持表旁新增 `SPARK_42_NEW_FUNCTIONS`(135 个名字,来源 `research/evidence-v42/R2-functions-grammar.md`),4.2 下报 `Spark 4.2 function is not supported yet: <name>`;3.5 下报现有"函数不存在"。加一条测试保证名单与 R2 原文条数一致。

#### S5 视图固化与文档(1 天,依赖 S4)

1. FE 测试(参照 `SparkStatementDdlTest`):3.5 会话建视图 `v35 as select cast(timestamp'2300-01-01' as int), split('abcd','',2)`,4.2 会话查询仍得 3.5 值;反向同理;`SHOW CREATE VIEW` 中可见固化后的函数名/常量。物化视图各一条。
2. `docs/en/sql-reference/Spark_sql_dialect.md`:新增"Spark version"一节(三个变量、默认值、有效值规则、EXCEPTION 警告、视图语义);"Not supported in 4.2"清单;已知差异表加版本列。`docs/zh`、`docs/ja` 不改(既定约束)。
3. `tools/spark-compat/golden/function_status.csv` 的 notes 对 V9a–V9c 注明版本差异。

#### 原验收

- `--spark-version 3.5` 全量 harness 与 S2 前完全一致;`--spark-version 4.2` 全量 harness 只剩 allowlist 中带 `4.2` 的既有 3.5 已知差异与本规格第 6 节的范围外项。
- FE:`SparkSemanticsTest`、`SparkSemanticsUsageTest`、新增 V1–V9 测试与相关现有套件通过;BE:新增/修改函数 UT 通过。
- 每项在回报里贴先红、后绿的输出。
