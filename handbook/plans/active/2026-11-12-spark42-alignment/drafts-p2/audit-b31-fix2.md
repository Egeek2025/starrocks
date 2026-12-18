# 第 31 批 fix2 第一次交付:R1 的 P0 + P1、range()、NATURAL JOIN(审计代理,2026-12-18)

依据:`audit-b31-R1.md` 的 s35 P0/P1(第 39、638 行起)与 s42a P0/P1(第 6722、7975 行起),共 28 + 91 条，下表逐条归簇，合计 s35 28 / s42a 91。
- Spark 期望:用本机 Spark 3.5.2 / 4.2.0 实测，或读 golden 文件。
- SR 实际：在集群上复现，用临时库 `b31tmp_*`,全部已 `drop database … force`,`show databases like 'b31%'` 为空。
- 复现方式：本机 `replay.py --db-prefix b31tmp --keep-db` 跑 4 个文件，再到集群上逐条执行，原生方言和 Spark 方言对照。
- 未编译、未提交。撤改项接着 fix1 往下编号:P31-4..7。
- P2 留到第二次交付(构建 b31fix3)。

## 1. 逐簇定性(s35 / s42a 条数)

| # | 簇(代表语句) | s35 | s42a | 定性 | 处理 |
|---|---|---|---|---|---|
| A | not-in-unit-tests-single/multi-column:6,7,8,9(`... NOT IN (...) -- Matches ...`) | 6 | 6 | **工具**:语句以 `--` 注释结尾时,replay 追加的 `;` 落进注释里，这条语句和下一条 `select '@@Q'` 粘成一条，报 PARSE_SYNTAX_ERROR,之后的结果整体错位。证据：同一 jsonl 里前一条报 "Syntax error at or near 'select'";在集群上单独执行，各条都等于 Spark | 实施会话:`replay.py` 改成追加 `"\n;"`,单测覆盖结尾注释 |
| B | ON 里的 IN/EXISTS/NOT IN 子查询，外连接或半连接、反连接(in-joins:21,22,24,27,28,30;in-subquery-in-join-condition:7,13,19,23,25,37;exists-in-join-condition:7,13,17,23,27,29,41) | 6 | 19 | **原生优化器缺陷**:在原生方言复现，结果同样错。`s1 LEFT JOIN s2 ON s1.id = s2.id AND s1.id IN (SELECT id FROM s3)` 只返回 2 行;计划里在 LEFT OUTER JOIN 下面先对 s1 做了 LEFT SEMI JOIN,也就是保留侧被提前过滤。同文件里 NOT EXISTS 和"子查询只引用被补空侧"的写法是对的(exists-in-join-condition 有 36 条 match) | **停，待定**,见第 3 节 Q-B |
| C | 关联子查询的 count bug:标量 count 带 HAVING(scalar-subquery-count-bug:7,8;scalar-subquery-select:43),以及 EXISTS 包着只有聚合、没有 GROUP BY 的子查询(exists-count-bug:3,4,5,6,8,9) | 2 | 9 | **原生优化器缺陷**:解相关时没按 count bug 的语义处理:HAVING 过滤掉时应为 NULL;`EXISTS (SELECT count(*) …)` 恒为真 | **停，待定**,见第 3 节 Q-C |
| D | USING 连接后限定名访问连接列(using-join:4,18,26,34 的 `nt1.*, nt2.*`,以及 P2 里 `nt2.k cannot be resolved` 一组) | 4 | 4 | **原生分析器语义**:`QueryAnalyzer#createJoinRelationFields` 把 USING 列从两侧的限定名里拿掉了;Spark 保留 `nt1.k`、`nt2.k` 和 `nt1.*` | **停，待定**,见第 3 节 Q-D |
| E | 嵌套 CTE 同名(cte-nonlegacy:6,8,12,13,14,15,17,18) | 0 | 8 | **方言缺口**:`spark.sql.legacy.ctePrecedencePolicy` 原先被当作未知键忽略，检查只按版本做 | **P31-6 已修**:支持 EXCEPTION/CORRECTED,默认值随版本 |
| E' | cte-legacy:5,6,7,8,12,13,14,15,17,18,19,21(LEGACY,外层定义优先) | 3 | 11 | LEGACY 不支持 | **P31-6**:`SET …=LEGACY` 改为明确拒绝，已写入 unsupported 文档。之后的语句按 CORRECTED 执行，属于"未支持的 SET 之后"(工具归类，见 F) |
| F | 文件里 `SET` 了方言不支持的语义键之后的语句:intersect-all:18(`setopsPrecedence.enabled=true`)、group-by:23、group-by-alias:31,32,33(`groupByAliases=false`)、grouping_set_grand_total_disabled:0,1,6,7(4.2 的 `lowerEmptyGroupingSetToGlobalAggregate.enabled=false`) | 2 | 8 | 有意差异(已在文档 SEMANTIC_DEFAULTS 里) | 前两个键原本就拒绝;第三个键原先被当未知键忽略,**P31-7** 把它加进 SEMANTIC_DEFAULTS,也改为拒绝。**实施会话**:`classify.py` 增加一类 `known:after-unsupported-conf`(同一文件里在一条被拒绝的语义 SET 之后的语句) |
| G | ORDER BY 键相等的行顺序(order-by-nulls-ordering:13,15;exists-orderby-limit:4;having:15 中 avg 两行都是 3;order-by:4 中 a 相等) | 3 | 5 | **工具**:排序键相等的行之间没有确定顺序;order-by-nulls-ordering 里还有 FLOAT 列的显示差异(`1` 对 `1.0`) | 实施会话:比较时在排序键相等的段内按多重集比较 |
| H | group-by-alias:8(`concat_ws(' ', a, b)`,Spark 有一行空串) | 0 | 1 | 大概率是工具：空串行在 `mysql -B` 输出里是空行，被解析时丢掉了(SR 少的正好是这一行) | 实施会话核对;是工具问题就修解析 |
| I | grouping_set:10/12 `GROUPING SETS ((a + b), (b + a), (b))` | 1 | 1 | **方言缺口**:Spark 按语义把 `b + a` 归并成 `a + b`;方言把它当成两个不同的分组表达式，所以 `a + b` 列在第二组里是 NULL | 第二次交付修(解析期把可交换运算的分组表达式归一) |
| J | grouping_set:14/16 `SELECT c1 … GROUP BY GROUPING SETS (())`;grouping_set:33,34 `GROUPING SETS ((),()) … grouping_id()`(grand_total_disabled:6,7 同样问题，已归入 F) | 1 | 3 | **方言缺口**(该报错未报):MISSING_AGGREGATION / MISSING_GROUP_BY / UNSUPPORTED_GROUPING_EXPRESSION | 第二次交付修 |
| K | union:4,10,11(ANSI 下 STRING 与数值做集合运算) | 0 | 3 | **方言缺口**:在 3.5 和 4.2 的 ANSI 下实测,STRING 遇到整数提升为 BIGINT,遇到小数、DECIMAL、FLOAT 提升为 DOUBLE,遇到 DATE、BOOLEAN 提升为对应类型;`'str'` 报 CAST_INVALID_INPUT。方言仍按 STRING 处理 | 第二次交付修。集合运算的类型推导在原生 `QueryAnalyzer`,要加一个方言钩子，和 ON 谓词钩子的做法相同 |
| L | window-with-aggregates:0–6,8–12(4.2) | 0 | 12 | **有意差异候选**:Spark 4.2 在 ORDER BY 含聚合、select 又含窗口函数时报 UNSUPPORTED_EXPR_FOR_OPERATOR / UNRESOLVED_COLUMN,SR 返回合理结果 | **请你定**(Q-L):我倾向归 `known:` 并写进已知差异 |
| M | group-by-filter:78 `sum(x) FILTER (WHERE str)` | 0 | 1 | **方言缺口**:应报 INVALID_AGGREGATE_FILTER.NOT_BOOLEAN | 第二次交付修(分析期判断类型) |

## 2. 本次改动(只改方言代码;一处原生钩子，见下)

- **P31-4 `range()`**(Q2)
  - 改动:`SparkRelationBuilder#visitTableValuedFunction` / `#buildRange`。
  - 翻译:`range([start, ]end[, step[, numPartitions]])` 改写成 `generate_series(CAST(start AS BIGINT), CASE WHEN step > 0 THEN end - 1 ELSE end + 1 END, step)`。原生的 generate_series 包含终点,Spark 不含，所以终点减 1(步长为负时加 1)。
  - 列与别名：只有一列 `id BIGINT`;`t(i)` 形式的别名可以改列名，别名列数不对时报 NUM_TABLE_VALUE_ALIASES_MISMATCH。
  - 错误：参数个数不对报 WRONG_NUM_ARGS;字面量 NULL 报 UNEXPECTED_INPUT_TYPE;步长为 0 时报 generate_series 自己的错误(Spark 是 FAILED_FUNCTION_CALL,按 Q3 属于错误类不同)。其他表值函数仍不支持。
  - 集群上已验证 generate_series 的各种边界：空区间、负步长、`6+cos(3)` 取整、Long 上界附近、100 万行。
- **P31-5 NATURAL JOIN**(Q2)
  - 解析期：USING 列表先放一个空的 `SparkNaturalJoin.Columns`。
  - 分析期:`QueryAnalyzer#visitJoin` 在读 USING 列表之前调用 `SparkNaturalJoin.resolve`,填入两侧共有的列名。按 Spark 的 `intersect` 比较，大小写敏感(本机实测 `k` 和 `K` 算两列)。没有共有列时，内连接变成笛卡尔积，外连接用 ON TRUE。
  - 报错与 Spark 一致:NATURAL CROSS 报 INCOMPATIBLE_JOIN_TYPES;NATURAL SEMI/ANTI 报 "Unsupported natural join type"。
  - 输出列序:inner、left、right、full 都实测过，结果都是 `k b a c` 这种顺序，与 USING 的列序一致。
  - **原生改动只有这一处**:在 `QueryAnalyzer#visitJoin` 加了一行钩子(另加一个 import)。只有方言建的 `Columns` 列表才会生效，原生和 Trino 的 JoinRelation 不受影响。写法和已有的 `SparkDialectHooks.analyzeDroppedClauses` 等钩子相同。如果你认为这也算改原生，请定;不加这行的替代办法只有继续把 NATURAL 归 unsupported。
- **P31-6 `spark.sql.legacy.ctePrecedencePolicy`**
  - 新增会话变量 `spark_cte_precedence_policy`(default/CORRECTED/EXCEPTION),定义在 `SessionVariable` 里，写法同其他 `spark_*` 变量。
  - SparkConfMapper:建立键到变量的映射,`SET` 和 `RESET` 都可用;LEGACY 改为明确拒绝;`normalizeSetValue` 加了取值校验。
  - `SparkRelationBuilder#raisesOnNestedCteNames`:原先只按版本判断，现在先看这个变量。
  - 4.2 下报的是 4.2 的消息文本(SQLSTATE 42KD0)。
  - 本机实测四种组合:3.5 默认报错,3.5 设 CORRECTED 得 2,4.2 设 EXCEPTION 报错,4.2 默认得 2。
- **P31-7**:把 `spark.sql.analyzer.lowerEmptyGroupingSetToGlobalAggregate.enabled` 加进 SEMANTIC_DEFAULTS,设为 false 时拒绝。
  - 因为 `Map.of` 最多 10 对，这里改成了 `Map.ofEntries`。
  - 已知边界：在 3.5 模式下设 false 也会被拒绝，而 Spark 3.5 根本不认识这个键。

**测试**
- FE 单测(新):`SparkB31QueryFixesTest`,共 12 个。
- test/sql(新，只有 T):`test_spark_b31_range_natural`,注释里的期望都是 3.5/4.2 实测值。

**撤改项**(`toggle-fixes-p31.py`)
- P31-4:range 分支置为 false。
- P31-5:恢复成 `throw unsupported("NATURAL JOIN")`。
- P31-6:ConnectContext 取 null,变成只按版本判断。
- P31-7:把键名改掉。
- 本机验证:P31-1..7 全部 off→on 以及逐项 off→on 之后，所有方言源文件和 SparkConfMapper 的 sha 都不变。cycle.sh 的正则已经接受 `P31-<n>`,不用再改。

**文档**(en/zh/ja 同步,`docs/*/sql-reference/Spark_sql_dialect.md`)
- 支持范围：加入 NATURAL JOIN 和 `range()`。
- unsupported 新增 4 条:
  - 其他表值函数和 LATERAL;
  - 日期/时间戳加减以外的 INTERVAL 值;
  - DISTINCT 聚合带 FILTER;
  - ctePrecedencePolicy=LEGACY。
  - 前三条是你按 Q2 定的，集群上已确认这三种目前都报明确错误。
- 已知差异新增 2 条(你定的):
  - 首列不能是 FLOAT/DOUBLE/ARRAY/MAP 等。集群实测 `create table f2(f double, id int)` 报 "Data type of first column cannot be DOUBLE"。
  - CTAS 对 DOUBLE 推导成 DECIMAL(38,9)。集群实测样本:`CREATE TABLE c AS SELECT 1 AS id, c1 FROM VALUES (1.5D) t(c1)` 之后,`typeof(c1)` 是 `decimal(38,9)`;插入 `1.23456789012D` 读回 `1.234567890`;插入 `CAST('NaN' AS DOUBLE)` 报 `Insert has filtered data`。
- 变量表新增 `spark_cte_precedence_policy`;SEMANTIC_DEFAULTS 列表新增 P31-7 的键。

## 3. 请你定

- **Q-B(ON 里的子查询，原生缺陷，25 条 P0,静默错值)**:
  - (a) 另立需求修原生 `SubqueryTransformer` 对 ON 谓词的处理：保留侧的 IN/EXISTS 不能下推成对输入的半连接;
  - (b) 方言在分析期拒绝"外连接、半连接、反连接的 ON 里，引用保留侧的 IN/EXISTS/NOT IN 子查询"(需要在 `QueryAnalyzer#visitJoin` 再加一个方言钩子，拿两侧 scope 判断引用了哪一侧),把错值变成明确报错;同文件里现在 match 的写法(子查询只引用被补空侧，或 NOT EXISTS)不受影响;
  - (c) 只写已知差异。
  - 我倾向 **(b) 先做，(a) 另立需求**。
- **Q-C(count bug,11 条 P0)**:原生解相关缺陷。
  - 方言能低成本绕开 EXISTS 这一半：子查询的 select 项全是聚合、没有 GROUP BY/HAVING/LIMIT/OFFSET 时,`EXISTS` 恒为真,`NOT EXISTS` 恒为假，在解析期就能改写。代价是这个子查询本身不再被分析，其中的错误(比如列名写错)也不会报出来。
  - 标量 count 带 HAVING 的那一半，只能改原生。
  - 我倾向 EXISTS 一半做方言改写(第二次交付),标量那一半另立原生需求，或者先归 known。
- **Q-D(USING 后的限定名,P0 4 条,另有 P2 一组报错)**:要改原生的 USING 作用域，或者在方言里把 USING 改写成 ON 并自己合并 `*` 的输出列(改动大)。我倾向另立需求，本批先归 known,写进已知差异。
- **Q-L(window-with-aggregates,4.2 P1 12 条)**:我倾向归 known,写进已知差异：方言能执行的，Spark 4.2 报错。

## 4. 预计各类计数变化(第一次交付;都是上限)

- range:原先被归 `unsupported:docs-unsupported` 的约 s35 87 / s42a 100 条变成可执行，按结果重新分类(table-valued-functions、postgreSQL/union、window_part2、aggregates_part1 …)。
- NATURAL JOIN:约 s35 44 / s42a 约 200 条命中这个文本(s42a 里含 postgreSQL/join 等),会变成可执行或得到 Spark 的报错。
- cte-nonlegacy:s42a 的 8 条 P1 → match;s35 的 8 条 P2(3.5 下设了 CORRECTED 却仍报错)→ match。
- cte-legacy 与 grand_total_disabled:SET 变为 unsupported,其后的语句等 `known:after-unsupported-conf` 规则落地后归入这一类。
- 工具类(A、F、G、H)由实施会话改。改完后 s35 约 11 条、s42a 约 20 条 P0/P1 会离开 P0/P1。

## 5. 验证命令

见 `notes-b31.md` N7。本机已做:
- Spark 3.5/4.2 实测(NATURAL 的 6 种写法、range 的 14 条、CTE 策略的 4 种组合、ANSI 集合运算的类型提升);
- 集群原生方言复现 B、C、D;
- 集群验证 generate_series 的边界与 CTAS 样本;
- toggle 的 sha 往返;
- 新增行都不超过 120 列。
