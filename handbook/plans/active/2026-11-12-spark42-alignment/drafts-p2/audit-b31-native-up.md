# 第 31 批后续：方言绕开的原生缺陷，改在 port41 修(审计代理,2026-12-21)

**工作方式**
- 按人定的方案，改动直接放在 port41(分支 `feature/spark-sql-dialect-4.1`)的工作树里，不在 origin/main 上验证。
- 每个缺陷的原生改动是一组可以单独摘取的文件，只动原生代码和原生测试，不混方言代码;测试类都是新名字。
- 未编译、未提交、未 push。
- 撤改项接在 `P/plan-audit/toggle-fixes-p31.py` 里，编号从 P31-89 起。本机核对过：整体和逐项 off→on 后 fe 的 sha 不变(`8733e83efa97c433`)。
- checkstyle 预检无违规。
- 之前从 origin/main 开过 5 个 `up-*` worktree:`up-lambda-body-root`、`up-using-qualified-names`、`up-subquery-in-outer-join-on`、`up-scalar-count-having`、`up-exists-union-column-stats`,对应分支 `native/<短名>`。只有 `up-subquery-in-outer-join-on` 里有改动，已原样搬进 port41;其余四个没有改动。这些 worktree 请统一删除。

| 缺陷 | 结论 | 撤改项 |
|---|---|---|
| 1. lambda-body-root | 已修 | P31-89 |
| 2. using-qualified-names | 只交设计(改动面大) | — |
| 3. subquery-in-outer-join-on(Q-B) | 已修 | P31-90 |
| 4. scalar-count-having(Q-C 后半) | 只交根因与方案 | — |
| 5. exists-union-column-stats(native-column-statistics) | 只交根因与方案(已在集群上用默认方言复现) | — |

## 1. lambda-body-root(P31-89)

**根因**
- 这个缺陷只存在于我们的 4.1 fork,上游 origin/main 没有。
- 上游的 `ExpressionAnalyzer.analyze/analyzeExpression/bottomUpAnalyze` 返回 void,节点永远就地分析，不存在根节点被替换的情况，所以不能、也不需要向上游提 PR。
- fork 为了 Spark 方言改成了返回 `Expr`:`bottomUpAnalyze` 在 `SparkDialectHooks.beforeVisit/afterVisit` 返回替换节点时，会把替换后的节点交回给调用者。
- `Visitor#visitLambdaFunctionExpr` 没有用这个返回值，导致 lambda 体的根节点被方言改写(例如整数 `y + 1` 换成 spark_add)后，替换结果丢失，`transform` 的类型变成 `ARRAY<INVALID_TYPE>`。

**改法**(`fe/fe-core/src/main/java/com/starrocks/sql/analyzer/ExpressionAnalyzer.java`,共 3 行)
- 把 `node.setChild(0, ExpressionAnalyzer.analyzeExpression(node.getChild(0), ...))` 的结果写回去。

**对 analyzeExpression 各返回路径的核对**
- 有 lambda 的表达式:`bottomUpAnalyze` 原样返回 `expression`。嵌套 lambda 的情况下，写回的就是原节点，没有变化。
- 不是 Spark 表达式:原样返回，写回的还是原节点。
- 是 Spark 表达式:返回 `beforeVisit` 的替换结果，或 `afterVisit` 的结果(没有替换时就是原节点)。这正是需要写回的情况。
- 写回发生在设置 `node.setType(FUNCTION)` 和 `clearLambdaInputs` 之前，对 lambda 参数和作用域没有影响;原生默认方言的行为完全不变。

**同类隐患(没有改，记在这里)**
- `analyzeHighOrderFunction` 里对数组/map 输入做 `bottomUpAnalyze(visitor, arrayExpr|expr, scope)` 时，同样没有写回返回值。
- 目前方言改写不替换这些输入的根节点(现有用例都正常),因此没有能让它变红的测试，暂不改动。

**测试**:`fe/fe-core/src/test/java/com/starrocks/sql/analyzer/LambdaBodyRootAnalyzeTest.java`(新)
- 原生默认方言里没有会替换根节点的路径，所以用 Spark 方言解析;分析前把解析器加的恒等 `coalesce` 包装(P31-72)摘掉，这样测试不依赖 P31-72 是否存在。
- `replacedRootOfALambdaBodyIsKept`:`transform(array(32, 97), y -> y + 1)` 的类型里没有 INVALID,输出里有 spark_add。
  - 绿：修复后;红:P31-89 off,类型是 `ARRAY<INVALID_TYPE>`。
- `bodyThatIsNotReplacedIsUnchanged`:`filter(..., y -> y > 1)` 的类型是 ARRAY。修复前后都绿，是回归保护。

**撤改**:P31-89 off 后，调用还在，但返回值被丢掉。off 状态可以编译(只是一个表达式语句)。

**风险**:低，只影响替换根节点的路径。

**需要实施会话做的验证**
1. `cycle.sh sync`;
2. `cycle.sh fe-ut "LambdaBodyRootAnalyzeTest,SparkB31Fix9Test,SparkB31Fix8Test,SparkFunctionTest"`,全绿;
3. `cycle.sh revert "LambdaBodyRootAnalyzeTest" "P31-89"` → `REVERT OK`。

**验证通过后撤掉方言规避 P31-72(先别动，等放行)**
- 方言代码:`fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkExprBuilder.java`
  - `visitLambda` 里的 `arguments.add(lambdaBody(expr(ctx.expression())));` 改回 `arguments.add(expr(ctx.expression()));`;
  - 删掉私有方法 `lambdaBody(Expr)`(第 1311 行附近)。
- 撤改脚本:`toggle-fixes-p31.py` 删掉 P31-72 条目和它的文档行。删除后，P31-72 本身就不存在了，`SparkB31Fix9Test#lambdaBodyRewriteIsKept` 改由 P31-89 保证。
- UT:
  - `SparkB31Fix9Test#lambdaBodyRewriteIsKept` 断言的是 spark_add 和没有 INVALID,撤掉规避后仍然成立，不用改，只把类注释里 "the lambda body kept under coalesce (P31-72)" 这句改掉;
  - 它在 N38 里的撤改归属改为 P31-89。
- test/sql:`test/sql/test_spark_b31_fix8/R/test_spark_b31_fix8` 第 113 行，错误原文里的 `map{k:coalesce(v)}` 改回 `map{k:v}`,`(k, v) -> coalesce(v)` 改回 `(k, v) -> v`。要用 sql-record 重录，不要手改。
- 回放期望:`tools/spark-compat/sqltest/expected/s35.tsv`、`s35a.tsv`、`s42.tsv` 里各有 3 行，错误原文含 `-> coalesce`/`coalesce(v)`(higher-order-functions 等)。撤掉规避后，由 replay-check-all `--update-expected` 重写。
- 记录:`P/b31/open-native.md` 的 `open:native-lambda-body-root` 改为"已修(P31-89),P31-72 已撤"。

## 2. using-qualified-names(只交设计)

**语义**
- Spark、PostgreSQL、MySQL 一致:`a JOIN b USING (k)` 之后，`a.k`、`b.k` 都能解析;`SELECT *` 中合并列 k 只出现一次;`SELECT a.*` 含 a.k,`SELECT b.*` 含 b.k。
- 外连接时:`a.k`/`b.k` 是各自那一侧的值，可能为 NULL;不加限定的 `k` 是合并列(FULL 时为 coalesce)。
- NATURAL JOIN 相当于 USING 所有同名列(原生 SR 不支持 NATURAL,方言把它改写为 USING)。

**现状(原生，与 origin/main 相同)**
- `QueryAnalyzer#createJoinRelationFields` 的处理:
  - 每个 USING 列只保留一个字段:INNER/LEFT 用左侧字段(带左别名),RIGHT 用右侧字段,FULL 用一个不带别名的 coalesce 字段;
  - 其余同名字段全部删掉。
- 结果:INNER/LEFT 时 `b.k` 解析不到，`b.*` 不含 k;FULL 时 `a.k` 和 `b.k` 都解析不到。
- `RelationTransformer#deduplicateUsingColumns` 按同样的规则去掉输出列。`buildFullOuterJoinUsingPlan` 依赖"USING 列排在最前面，按 usingColNames 的顺序"来按下标改写。

**设计(改 Field 的可见性，不改作用域结构)**
1. `Field` 加一个标志 `usingHidden`:被 USING 合并掉的那一侧字段，按原别名保留。
   - 不加限定的解析看不到它:`RelationFields#resolveFields` 在 `tblName == null` 时过滤掉，避免 `k` 有歧义;
   - 不加限定的 `*` 也看不到它:星号展开过滤掉;
   - 带限定名的解析(`b.k`)和带限定的 `b.*`(`resolveFieldsWithPrefix`)能看到它。
2. `createJoinRelationFields`:在现有输出字段后面追加两侧被合并掉的 USING 字段(带 usingHidden)。
   - 追加在末尾，前面字段的顺序和下标不变,`buildFullOuterJoinUsingPlan` 的按下标改写不受影响;
   - FULL 时，两侧的字段都追加，并取 nullable 版本。
3. `deduplicateUsingColumns`:按同样的顺序，在末尾追加被合并掉的那一侧 ColumnRefOperator,保证字段和列一一对应。
   - LogicalProject 会多投影几列，后面的列裁剪会去掉没用到的。
4. 星号展开:
   - `SelectAnalyzer` 在 `*` 时跳过 usingHidden;
   - 在 `b.*` 时,b 的字段按 b 原来的列顺序排列，包括 usingHidden 的 k。为了和 Spark 的 `b.*` 列顺序一致，需要按字段原来的序号排序。
5. 嵌套 USING(`(a JOIN b USING (k)) JOIN c USING (k)`):
   - 内层的 usingHidden 字段同名，会被外层 `createJoinRelationFields` 的 `leftAllFields` 过滤找到;
   - 必须让外层取可见的那个(`leftFields.get(0)` 现在恰好是可见字段，但要显式过滤 usingHidden)。
6. 外连接 nullable:追加的字段沿用 `getFieldsWithNullable` 处理后的 scope,LEFT 时右侧字段可为 NULL,和现在 joinedFields 的规则一致。

**影响面**
- `Field`、`RelationFields`、`QueryAnalyzer`(createJoinRelationFields)、`SelectAnalyzer`(星号展开)、`RelationTransformer`(deduplicateUsingColumns)五个文件，估计 120 到 180 行，另加测试。
- 风险点:
  - 依赖 scope 字段个数或下标的地方:CTAS/INSERT 的列数用的是 select 输出，不受影响;但 view 的 schema 推导、`getAllFields` 的直接使用者(物化视图改写、Generated column collector)需要逐个核对;
  - `fromFullOuterJoinUsing` 的歧义规则要同步调整。
- 超过 100 行，又牵涉星号展开和计划下标，按指示不硬改，只交设计。

**测试设计(实现时用)**
- `UsingJoinQualifiedNameTest`(新):对 INNER/LEFT/RIGHT/FULL 分别验证 `a.k`、`b.k` 可解析，`SELECT *` 中 k 只出现一次，`a.*`、`b.*` 的列，嵌套 USING,以及 LEFT 时 `b.k` 可为 NULL。
- test/sql:新建 `test_using_join_qualified_names`。

**修好后方言要改的清单(只列，不动)**
- 文档已知差异(en/zh/ja):"USING / NATURAL JOIN 后的限定名"一条(en 第 530 行附近，以 "after `nt1 JOIN nt2 USING (k)`" 开头)要删掉。
- `open-native.md` 的 Q-D 行改为已修。
- 方言里 `SparkNaturalJoin`(NATURAL 改写为 USING)本身不用改;用 ON 的规避只写在文档里，没有对应代码。
- 回放(natural-join、using-join)里归为 `known:` 的条目，由 replay-check-all 重分类。

## 3. subquery-in-outer-join-on(Q-B,P31-90)

**根因**
- `RelationTransformer#parseJoinOnPredicate` 在翻译 ON 里的 IN/EXISTS 子查询时，一律传 `useSemiAnti = true`。
- Step3 用 `SubqueryUtils.rewriteScalarOperator` 把子查询挂到它引用的那一侧(leftOpt 或 rightOpt),于是变成该侧的 LEFT SEMI / ANTI JOIN,即一个过滤。
- 对 INNER/SEMI 连接，这样做是等价的。但对 LEFT OUTER(或 LEFT ANTI、FULL)的左侧来说，这些行必须全部保留:ON 不成立只意味着右侧为 NULL,而不是删掉左侧行。
- 现象:`x LEFT JOIN y ON x1 = y1 AND x1 IN (SELECT z1 FROM z)` 只返回 2 行(应为 5 行)。

**改法**(`fe/fe-core/src/main/java/com/starrocks/sql/optimizer/transformer/RelationTransformer.java`,+8 行 -2 行)
- 当子查询引用的是连接要保留全部行的一侧时，传 `useSemiAnti = false`:
  - 左侧：任意 LEFT OUTER(含 ASOF LEFT)、LEFT ANTI(含 NULL AWARE)、FULL;
  - 右侧:RIGHT OUTER、RIGHT ANTI、FULL。
- 这时子查询按 select 列表里的方式求成布尔值(outer apply),再放进 ON 里与其他条件一起判断，不再过滤这一侧。
- 另一侧和 INNER/SEMI 连接的路径不变。

**测试**
- `fe/fe-core/src/test/java/com/starrocks/sql/plan/SubqueryInOuterJoinOnTest.java`(新):
  - `subqueryOfTheKeptSideIsNotAFilter`:LEFT JOIN 配 IN、NOT IN、相关 EXISTS,RIGHT JOIN 配右侧 IN;计划里不应出现 SEMI/ANTI JOIN。修复后绿;P31-90 off 时红，会出现 LEFT SEMI JOIN 或 NULL AWARE LEFT ANTI JOIN。
  - `subqueryOfTheOtherSideStillFilters`:LEFT JOIN 里引用右侧的 IN,以及 INNER JOIN,仍然是 LEFT SEMI JOIN。修复前后都绿，是回归保护。
- `test/sql/test_spark_b31_native_outer_join_on_subquery/T/test_spark_b31_native_outer_join_on_subquery`(新，默认方言):5 条语句，注释里是 PostgreSQL/Spark 语义下的期望行。R 由实施会话用 sql-record 录制，按注释逐条核对。
  - 修复前，第 1、2、3 条会少行。

**撤改**:P31-90 off 时，两处都改回 `true`。

**风险**
- FULL OUTER JOIN 的 ON 子查询，原来走的是什么路径、改后能不能跑通，没有在本机验证，所以测试里没放 FULL;请实施会话在集群上跑一条 FULL JOIN 的语句，看结果。
- 布尔化的 apply 会多一个 LEFT OUTER JOIN 加聚合，计划成本略高，但语义正确。
- 已有计划测试里，ON 子查询带 OR 的用例本来就是非 semi 路径(会报 "referencing columns from more than one table"),不受影响。我 grep 过，没有现有用例覆盖到 ON 里引用被保留侧的 AND 子查询。

**需要实施会话做的验证**
1. `cycle.sh fe-ut "SubqueryInOuterJoinOnTest,SubqueryTest,JoinTest"`,外加 N24 全量。SubqueryTest 的计划文本如果变了，请贴原文，由我判断。
2. `cycle.sh revert "SubqueryInOuterJoinOnTest" "P31-90"` → `REVERT OK`。
3. 构建部署后，`cycle.sh sql-record test/sql/test_spark_b31_native_outer_join_on_subquery`,逐条对照 T 的注释。

**修好后方言要改的清单(只列，不动)**
- P31-8 的拒绝(`SparkJoinConditionSubqueries.check`,由 `QueryAnalyzer.java:1228` 调用)可以撤：删掉这个调用和 `SparkJoinConditionSubqueries` 里对应的拒绝逻辑，以及 toggle 里的 P31-8 条目。
- 文档 Unsupported 一节的对应条目要删掉:en 第 210 行 "A subquery in the `ON` condition of a `LEFT`, `RIGHT`, or `FULL OUTER JOIN` or a `LEFT ANTI JOIN` that refers to the side whose rows the join keeps",zh/ja 对应的行同样删掉。
- `open-native.md` 的 Q-B 行改为已修。
- 回放里 P31-8 归为 unsupported 的条目，由 replay-check-all 重分类。

## 4. scalar-count-having(Q-C 后半，只交根因与方案)

**现象**:`SELECT *, (SELECT count(*) FROM r WHERE l.a = r.c HAVING count(*) >= 2) FROM l`。分组被 HAVING 过滤掉时,Spark 得 NULL,SR 得 0。

**根因**
- 相关标量子查询解相关后，变成 `l LEFT JOIN (r 按 c 分组，HAVING 过滤) ON a = c`。
- `ScalarApplyNormalizeCountRule`(模式 `Apply(Leaf, Aggregate)`)把子查询结果里的 count 改写成 `ifnull(count, 0)`,用来处理"左侧行没有任何匹配行时 count 应为 0"这个 count bug。
- 带 HAVING 时，内层是 `Filter(count >= 2)` 在 `Aggregate` 之上;解相关以后，过滤仍留在内侧。于是"被 HAVING 过滤掉的分组"和"根本没有行的分组"在 LEFT JOIN 之后都表现为缺失，都被 `ifnull` 填成 0。
- 正确的语义是：没有行时 count = 0,再对 0 求 HAVING,结果为真得 0,为假得 NULL;被 HAVING 过滤掉的分组得 NULL。
- 只看连接结果，这两种情况分不开。

**方案**
- 把 HAVING 移到连接之上:内层只做聚合，不做 HAVING 过滤;子查询的值写成 `CASE WHEN having_pred(ifnull(count, 0)) THEN ifnull(count, 0) END`。
- 前提:HAVING 只引用聚合结果和相关列。新增一条规则，模式为 `Apply(Leaf, Filter(Aggregate))`,只在 apply 是标量、HAVING 只引用聚合输出、并且聚合里有 count 时触发。
  - 去掉 Filter;
  - 把 Filter 的谓词里聚合列替换为 `ifnull(col, 0)`(只对 count 做替换);
  - 以 CASE 的形式并入 apply 的 subqueryOperator。
- 必须在 `PushDownApplyFilterRule`(它会把相关谓词拆出来)之后、`ScalarApplyNormalizeCountRule` 之前运行，规则顺序要放进 `SubqueryRewriteRules`。
- 规模估计 80 到 120 行，加计划测试。
- 风险：规则顺序与已有的 Apply 改写之间的相互作用，以及 HAVING 里有非聚合表达式的情况，需要在实现时逐个排除。按"100 行内且安全"的标准，这次不实现。

**测试设计**
- 计划测试 `ScalarSubqueryCountHavingTest`(新):断言输出表达式里有 CASE 和 `ifnull(count)`,子查询侧没有对 count 的过滤。
- test/sql:新建 `test_scalar_subquery_count_having`,覆盖 HAVING 为真/假、分组为空的组合。

**修好后方言要改的清单**
- 文档已知差异"A scalar subquery with `count` and `HAVING`"(en 第 519 行起)删掉，并删掉 zh/ja 的对应条目。
- `open-native.md` 的 Q-C 后半改为已修。

## 5. exists-union-column-stats(只交根因与方案)

**复现**
- 已在集群上用默认方言复现。复现时在临时库 `b31tmp_nat` 里建了表，复现后已用 force 删掉，复查为空。
- 语句:`SELECT * FROM emp WHERE EXISTS (SELECT * FROM dept WHERE dept_id = emp.dept_id AND state = 'CA' UNION SELECT * FROM dept WHERE dept_id = emp.dept_id AND state = 'TX')`
- 报错:`only found column statistics: {6: dept_id, 7: dept_name, 8: state}, but missing statistic of col: 5: dept_id.`
- 回放里同类的语句有 14 条(s35 和 s42a 各 14 条):exists-joins-and-set-ops 17/18/20/22/24,in-set-operations 16/17/19/21/22/23/25/27,column-resolution-sort 4。

**共同点与根因**
- 共同点：相关谓词出现在子查询里一个集合运算(UNION/INTERSECT/EXCEPT)的分支内部，或者出现在带 LIMIT 的子查询的 ORDER BY 里。
- 现有的 Apply 下推规则(`PushDownApplyFilterRule` 等)只处理 Filter/Project/Aggregate,不会把 Apply 下推进 Set 操作，也不会把相关谓词从集合运算的分支里提出来。
- 结果是外层列(上例中的 `5: dept_id`)残留在内侧分支的 Filter 里，这个计划在语义上不完整;第一个碰到它的环节是统计估算(`Statistics.java:144`),于是报出这条内部错误。
- 我 grep 过，没有任何地方对这种情况给出明确的"不支持"报错。

**方案**
- 短期(约 30 行):分析期或 `SubqueryUtils` 构建 apply 时，检查相关列是否出现在集合运算的分支里或子查询的 ORDER BY 里，出现时报明确的 `Not support correlated subquery in set operation`。这样只是把内部错误换成明确的报错，行为由"内部错误"变为"明确拒绝"，需要人定是否接受。
- 长期：实现 Apply 穿过 Set 的下推。
  - EXISTS/IN 对 UNION ALL:`Apply(R, Union(A, B))` ≡ `Apply(R, A) OR Apply(R, B)`,或者改成在 Union 的各个分支上各带一份相关谓词，再按相关列 group by;
  - INTERSECT/EXCEPT 要把相关列作为额外输出列，参与集合运算的键，然后在连接里使用。
- 长期方案涉及 Set 的输出列改写，属于优化器的大改动(远超 100 行),这次不实现。

**修好后方言要改的清单**
- 方言侧没有规避代码。
- `classify.py` 的 `open:native-column-statistics` 分类，以及 `open-native.md` 的对应行，要改为已修或"明确拒绝"。

## 6. 文件清单汇总(port41 工作树，未提交)

| 缺陷 | 原生代码 | 测试 | 撤改项 |
|---|---|---|---|
| lambda-body-root | `fe/fe-core/src/main/java/com/starrocks/sql/analyzer/ExpressionAnalyzer.java` | `fe/fe-core/src/test/java/com/starrocks/sql/analyzer/LambdaBodyRootAnalyzeTest.java`(新) | P31-89 |
| subquery-in-outer-join-on | `fe/fe-core/src/main/java/com/starrocks/sql/optimizer/transformer/RelationTransformer.java` | `fe/fe-core/src/test/java/com/starrocks/sql/plan/SubqueryInOuterJoinOnTest.java`(新)、`test/sql/test_spark_b31_native_outer_join_on_subquery/T/test_spark_b31_native_outer_join_on_subquery`(新，R 待录) | P31-90 |

共享的记录文件:`P/plan-audit/toggle-fixes-p31.py`(新增 P31-89、P31-90 和路径常量 `EXPRANALYZER`、`RELTRANSFORMER`)、本文件。

## 项 A:EXISTS/IN/标量子查询里集合运算丢关联列(P31-91)

**根因(复核过协调者的结论，属实)**
- `RelationTransformer#processSetOperation` 末尾 `return new LogicalPlan(root, outputColumns, List.of())` 丢掉了各分支 `visit(relation)` 返回的 correlation。
- 分支是 SelectRelation,由 `QueryTransformer.plan(node, outer)` 产生关联列，带外层映射时能取到外层列。
- 外层 Apply 的 `correlationColumnRefs` 因此为空,`SubqueryUtils.containsCorrelationSubquery` 返回 false。于是 `ExistentialApply2JoinRule` / `QuantifiedApply2JoinRule` / `ScalarApply2JoinRule` 都把它当作不相关子查询转成连接，分支 Filter 里的外层列悬空，直到统计估算(`Statistics.java:144`)才报 `only found column statistics`。

**改法**(`fe/fe-core/src/main/java/com/starrocks/sql/optimizer/transformer/RelationTransformer.java`,+4/-1)
- 循环里把各分支的 `getCorrelation()` 去重并按出现顺序并入局部变量 `setCorrelation`,返回时传出。
- 用新名字是为了不遮蔽字段 `correlation`。
- UNION/INTERSECT/EXCEPT 都走这个方法;嵌在 CTE、派生表里的集合运算原本就沿用 `getCorrelation()` 往上传(`transform`、`visitCTE`、`visitSubqueryRelation`),自动生效。

**规则走向(按 QueryOptimizer 第 545-561 行的顺序逐条核对，没有规则抢先产生别的结果)**
- 前段 `MergeTwoProjectRule`/`MergeProjectWithChildRule` 可能把 Project 并进 Union,随后 `SeparateProjectRule` 再拆开。两者都不涉及 Apply。
- `PUSH_DOWN_SUBQUERY_RULES`:
  - `MergeApplyWithTableFunction` 的模式要求右边是 TableFunction,不匹配;
  - `PushDownApplyLeftProjectRule`/`PushDownApplyLeftRule` 只处理不相关的标量子查询(`isUnCorrelationScalarSubquery` 要求关联列为空),不动。
- `SUBQUERY_EXTRACT_CORRELATION_PREDICATE_RULES`:
  - `PushDownApplyProjectRule` 只把 Union 上方的 Project 提到 Apply 之上;
  - `PushDownApplyFilterRule`、`PushDownApplyAggFilterRule`、`PushDownApplyAggProjectFilterRule` 要求右边是 Filter、Agg(Filter)、Agg(Project(Filter))。Apply 右边是 Union/Except/Intersect,UNION DISTINCT 时是 Agg(Union),都不匹配。
- `ScalarApply2AnalyticRule`、`ExtractRangePredicateFromScalarApplyRule`,以及 `SUBQUERY_REWRITE_TO_JOIN_RULES` 的五条规则，都要求 `!containsCorrelationSubquery`。现在分支 Filter 含关联列，返回 true,所以都不触发。
- 最后由兜底的 `ApplyExceptionRule` 报 `Not support the subquery!`。EXISTS、NOT EXISTS、IN、NOT IN、标量子查询，以及 UNION/UNION ALL/INTERSECT/EXCEPT,报错一致。
- 不相关的集合运算关联列为空，行为不变。
- 剩下一个旧行为没有改变：外层列只出现在分支的 select 列表里、不在谓词里时，`containsCorrelationSubquery` 只扫谓词，仍按不相关处理。这和 SelectRelation 的现状一致。

**测试**:`fe/fe-core/src/test/java/com/starrocks/sql/plan/SubqueryInSetOperationTest.java`(新,52 行)
- `correlatedSetOperationIsNotSupported`:6 条 SQL,覆盖 EXISTS+UNION、NOT EXISTS+UNION ALL、EXISTS+INTERSECT、EXISTS+EXCEPT、IN+UNION ALL、select 列表里的标量子查询+UNION。断言报错信息含 `Not support the subquery`。
  - 绿：修复后。
  - 红：撤掉修复(P31-91 off)后，报错变回 `only found column statistics`,或者生成了计划不报错，断言都会失败。
- `uncorrelatedSetOperationIsPlanned`:不相关的 EXISTS(UNION) 能出计划;IN(EXCEPT) 仍是 LEFT SEMI JOIN。修复前后都应绿，是回归保护。
- test/sql:`test/sql/test_spark_b31_native_exists_union/T/test_spark_b31_native_exists_union`(新，默认方言，三条):
  - 相关 UNION 报错;
  - 相关 INTERSECT 配 NOT EXISTS 报错;
  - 不相关 UNION 返回 eue 的全部 4 行。
  - R 由实施会话录制，前两条应为 `E: ... Not support the subquery!`。

**撤改项**:P31-91 off 时，返回值改回 `List.of()`;off 状态能编译。

**风险**
- 原来"碰巧能跑"的相关集合运算现在会报错。我 grep 过现有的 FE 计划测试和 sql/subquery 资源，没有相关集合运算的用例;原来这类语句都在统计阶段报内部错误，所以实际上没有能跑的用例会被打掉。
- 物化视图的规则式改写在 545 行之前，只在有物化视图时触发，不会碰 Apply。

**方言侧(这批不动，放行时改)**
- 回放基线里这个错误不是每种模式 6 条，而是 s35 和 s42a 各 14 条;s35a、s42 是 0 条。
- `column-resolution-sort` 4:ORDER BY all 被当成列名，是另一个原因，修复后仍报 `only found column statistics`。按指示没有处理，`open:native-column-statistics` 分类留给它一条。
- exists-joins-and-set-ops 17/18/20/22/24 和 in-set-operations 16/17/19/21/22/23/25/27(共 13 条)修复后都报 `Not support the subquery!`:
  - s35:Spark 3.5 本身就报 `UNSUPPORTED_SUBQUERY_EXPRESSION_CATEGORY.ACCESSING_OUTER_QUERY_COLUMN_IS_NOT_ALLOWED`,所以是两边都报错、错误类不同，应归 `known:error-class`(或现有的错误类差异分类)。
  - s42a:Spark 4.2 返回行，仍是 "raises where Spark returns rows",建议新开分类 `unsupported:native-correlated-set-operation`,并在文档 Unsupported 一节补一条"集合运算分支里引用外层列的子查询"。
- `classify.py` 第 495-498 行，`only found column statistics` 的分支要么保留(只剩 ORDER BY all 一条),要么加上按 `Not support the subquery` 的判断和新分类。
- `b31/open-native.md` 的 `open:native-column-statistics` 行，改为"关联集合运算：明确拒绝(P31-91);ORDER BY all 那条另行跟踪"。
- 文档里需要新增 Unsupported 条目(en/zh/ja)。

**需要实施会话做的验证**
1. `cycle.sh fe-ut "SubqueryInSetOperationTest,SubqueryTest,SetTest"`(SetTest 指 sql/plan 下现有的集合运算计划测试)。
2. `cycle.sh revert SubqueryInSetOperationTest P31-91` → `REVERT OK`。
3. 部署后用 `cycle.sh sql-record` 录 `test_spark_b31_native_exists_union`。

**没法验证的点**
- 没有编译，也没有跑 UT。
- "ApplyExceptionRule 兜底"是读代码得到的;如果实际报出别的信息，请贴原文给我改断言。

## 项 B:标量子查询 count + HAVING(P31-92)

**机理(复核过协调者的结论，属实)**
- 子查询计划是 `Project ← Filter(HAVING) ← Agg ← Filter(关联)`。各规则依次处理:
  1. `PushDownApplyProjectRule` 把 Project 提到 Apply 之上;
  2. `PushDownApplyFilterRule`:check 看的是整个右子树是否含关联列，所以 HAVING 这个不相关的 Filter 进了 `apply.predicate`;
  3. `PushDownApplyAggFilterRule` 把聚合改成按关联列分组，并设 `needCheckMaxRows=false`;
  4. 关联 Filter 再由 `PushDownApplyFilterRule` 收进 `correlationConjuncts`;
  5. `ScalarApply2JoinRule` 的前置规则 `ScalarApplyNormalizeCountRule` 把值改成 `ifnull(count,0)`;
  6. `transformCorrelateWithoutCheckOneRows` 把 HAVING 拼进 LEFT JOIN 的 ON。
- 结果：被 HAVING 过滤掉的组成了未匹配行，被填成 0。
- 不相关的 count+HAVING 不走这条路:`PushDownApplyFilterRule` 不触发，assert-one-row 会补 NULL,结果本来就对。

**改法**(`fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rule/transformation/ScalarApplyNormalizeCountRule.java`,+16/-1,没有新增规则)
- 在原有的 ifnull 替换之后，如果 `apply.getPredicate()` 非空，并且它用到的列全部是本规则匹配到的聚合输出(`new ColumnRefSet(agg.getAggregations().keySet()).containsAll(having.getUsedColumns())`,不含分组键、关联列和左侧列):
  - 值改成 `CASE WHEN having' THEN value' ELSE NULL END`,其中 having' 和 value' 里的 count 都换成 `ifnull(count,0)`,其他聚合保持原样;
  - predicate 置空;
  - `apply.getOutput().setNullable(true)`:原来 count 的输出列标为不可空，现在值可能为 NULL,标为可空是保守做法。物理 Project 的槽位可空性取自表达式本身，不受这一步影响。
- 原有的提前返回(值里没用到 count)不变，所以 (1) 值是 max 等聚合时，计划不变;(2) 没有 HAVING 时 predicate 为空，计划不变;(5) predicate 引用了非聚合输出列时跳过，保持原行为。
- 语义依据：标量聚合对空输入 count=0,其他聚合为 NULL,这样在连接之后对补空行求 HAVING,与 Spark 一致。HAVING 结果为 NULL 时走 ELSE,即 NULL,和过滤掉的语义相同。
- 优化器可能把单分支 CASE 简化成 `if(x, y, NULL)`(SimplifiedPredicateRule),语义相同;测试不依赖具体写法。

**本地 Spark 3.5 实测**(`scratchpad/b31/nat_sch.sql`,run.sh 35 false),l=(1,2,3),r=(1,10),(1,20),(2,5):

| 子查询 | Spark 结果 | 说明 |
|---|---|---|
| `count(*) ... HAVING count(*) >= 2` | (1,2) (2,NULL) (3,NULL) | 组被过滤、空组 HAVING 为假，都是 NULL |
| `count(*) ... HAVING count(*) < 2` | (1,NULL) (2,1) (3,0) | 空组 HAVING 为真，得 0 |
| `count(d) ... HAVING sum(d) > 25` | (1,2) (2,NULL) (3,NULL) | HAVING 用非 count 聚合 |

修复后按 CASE 逐行推算，三条都与 Spark 一致;修复前，第 1、3 条的 (2,·)、(3,·) 和第 2 条的 (1,·) 是 0。

**测试**:`fe/fe-core/src/test/java/com/starrocks/sql/plan/ScalarSubqueryCountHavingTest.java`(新,65 行)
- `havingIsEvaluatedOnTheCountAfterTheJoin`:分别是 `HAVING count(*) >= 7`,以及 count(v5) 配 `HAVING sum(v6) > 9`。断言计划里含该阈值的行都带 ifnull,即 HAVING 是在连接之后对 ifnull(count) 求值，不再是 Agg 的 having 或连接条件里的 `count >= 7`。
  - 绿：修复后。
  - 红:P31-92 off 后，阈值所在的行是 `having: N: count >= 7`,不带 ifnull。
- `otherSubqueriesAreUnchanged`:修复前后都应绿，是回归保护。
  - (1) 值是 max、HAVING 是 count 时，阈值所在的行不带 ifnull;
  - (2) 没有 HAVING 时，计划里有 ifnull,没有 CASE WHEN,也没有 `if(`。
- (5) 用 SQL 构造不出来：引用外层列的 HAVING 会被 PushDownApplyFilterRule 归进关联谓词，非等值时直接报错。这一条靠代码里的 containsAll 兜底，没有写测试。
- test/sql:`test/sql/test_spark_b31_native_scalar_count_having/T/test_spark_b31_native_scalar_count_having`(新，默认方言，三条，就是上表的三条;注释写了 Spark/PostgreSQL 的期望行)。R 由实施会话录制，并逐行对照注释。

**撤改项**:P31-92 off 时，条件改成 `if (false && ...)`,也就是回到原来"HAVING 在 ON 里 + ifnull"的行为;off 状态能编译。

**风险**
- 只有 `FunctionSet.COUNT` 被视为"空输入得 0"的聚合，这和原规则的范围一致。count_if、ndv 等在空输入上也可能非 NULL,但原规则本来也没覆盖，我没有扩大。
- 另外看到但没有验证:`ScalarApply2AnalyticRule`(改写成窗口函数)没有检查 `apply.getPredicate()`。外层 WHERE 与子查询行集相同、子查询带 HAVING 时，可能丢掉 HAVING。这是另一个潜在缺陷，只登记，不处理。
- 改动修改了输入算子 apply 的输出列的 nullable(设为 true)。这是保守改动，但属于在规则里改输入对象，请评审关注。

**方言侧(这批不动，放行时改)**
- 回放受影响的条目:
  - scalar-subquery-count-bug 7、8(s35 和 s42a,rows differ):修复后应为 match;
  - scalar-subquery-select 43(s42a,`HAVING cnt = 0`,rows differ):修复后应为 match;
  - nested-scalar-subquery-count-bug 7(s42a,raises):原因是派生表嵌套，不在这次范围内，仍报错;
  - join-lateral 60/63:LATERAL 本身不支持，不受影响。
- 文档"已知差异"里 "A scalar subquery with `count` and `HAVING`"(en 第 519 行起，以及 zh/ja 的对应条目)要删掉。
- `b31/open-native.md` 第 8 行 Q-C(后半)改为已修(P31-92)。classify 里这几条是 rows differ,不在 open:native 分类，重跑回放即可。

**需要实施会话做的验证**
1. `cycle.sh fe-ut "ScalarSubqueryCountHavingTest,SubqueryTest,SparkB31Fix3Test"`,外加 sql/subquery 的计划文件用例(scalar-subquery.sql 所在的测试类)。现有用例里没有带 HAVING 的相关 count 标量子查询，预期不变。
2. `cycle.sh revert ScalarSubqueryCountHavingTest P31-92` → `REVERT OK`。
3. 部署后用 `cycle.sh sql-record` 录 `test_spark_b31_native_scalar_count_having`,逐行对照注释。

**没法验证的点**
- 没有编译，也没有跑 UT。
- 计划文本里阈值所在的行，是我按 CSE 命名规则(公共子表达式列名取函数名 ifnull)推出来的;如果断言因为文本形态失败，请贴计划原文。

## 项 A/B 文件清单与撤改自查

| 项 | 原生代码 | 测试 | 撤改项 |
|---|---|---|---|
| A | `RelationTransformer.java`(+4/-1;该文件累计 +12/-3,含 P31-90) | `SubqueryInSetOperationTest.java`(新)、`test/sql/test_spark_b31_native_exists_union/T/test_spark_b31_native_exists_union`(新) | P31-91 |
| B | `ScalarApplyNormalizeCountRule.java`(+16/-1) | `ScalarSubqueryCountHavingTest.java`(新)、`test/sql/test_spark_b31_native_scalar_count_having/T/test_spark_b31_native_scalar_count_having`(新) | P31-92 |

- `toggle-fixes-p31.py` 新增 P31-91、P31-92 和路径常量 `NORMALIZECOUNT`。
- 整体 off→on、逐项 off→on 后，fe 源码的 sha 回到 `26f3690625f5ae55`。
- 改动和新增的 Java 文件过了 checkstyle,无违规。
- 本文件里 P31-90 一节的 T 路径已按协调者的改名更新为 `test_spark_b31_native_outer_join_on_subquery`。
- USING 没有碰。

## 方言侧撤改(P31-72 撤掉、P31-8 收窄、文档、分类;审计代理,2026-12-21)

**前提**
- 原生四项已在 b31n56b 上提交(07b70caae3a、9fbe73975c3、e4fc612ee0a、aa1fc5dc8cc、0e1264af656)。
- 本节只改工作树，未编译、未提交;USING 没有碰。

### 1. 撤 P31-72(lambda 体外包 coalesce)

**改动**
- `SparkExprBuilder.java`(+1/-14):删除私有方法 `lambdaBody()` 及其注释;`visitLambda` 改回 `arguments.add(expr(ctx.expression()))`。其余 import 仍有使用，不用删。
- `toggle-fixes-p31.py`:删除 P31-72 条目及其注释行。
- `SparkB31Fix9Test.java`:
  - 类注释改为"lambda 体由分析器保留(P31-89,取代 P31-72)";
  - `lambdaBodyRewriteIsKept` 用例本身不变，只加一行注释：撤掉 P31-89 时它会红。去掉包装后，这个用例只靠 P31-89 保证为绿。
- `LambdaBodyRootAnalyzeTest.java`(原生测试,+4/-11):删除"分析前摘掉 coalesce 包装"的代码和对应的注释句子，因为包装已经不存在。断言不变;撤掉 P31-89 仍会红。

**需要重录的 R**
- `test/sql/test_spark_b31_fix8/R/test_spark_b31_fix8` 第 113 行(T 不动),预期为:

  `... Cannot resolve "map_filter(map{\'a\':1,\'b\':2}, lambdafunction(map{k:v}, namedlambdavariable(), namedlambdavariable()))" due to data type mismatch: The second parameter requires the "BOOLEAN" type, however "lambdafunction(map{k:v}, namedlambdavariable(), namedlambdavariable())" has the type "INT". SQLSTATE: 42K09 in map_filter(map{\'a\':1,\'b\':2}, (k, v) -> v).`

  也就是两处 `map{k:coalesce(v)}` 变成 `map{k:v}`,末尾的 `(k, v) -> coalesce(v)` 变成 `(k, v) -> v`;列位置 `column 7 to line 1, column 50` 不变。

**open-native**:`open:native-lambda-body-root` 改为"已修(P31-89),P31-72 已撤"。

### 2. P31-8:只撤保留侧部分，保留"semi/anti 引用右侧"的拒绝

**先在集群上核对(b31n56b,FE 今天 03:30 启动，默认方言)**
- 用 Spark golden 的 x/y/z 和 s1/s2/s3 数据建了临时库 b31tmp_p318,逐条执行 s42a 里 33 条被 P31-8 拒绝的语句，与回放里 Spark 4.2 的结果比对(脚本 `scratchpad/b31/p318_check.py`)。临时库用完已 force 删除，复查为空。
- 保留侧(提示为 "rows the join keeps"),共 25 条:LEFT OUTER、RIGHT OUTER、FULL OUTER、LEFT ANTI,配 IN、NOT IN、EXISTS,含相关子查询。
  - 结果全部与 Spark 一致：exists-in-join-condition 7/13/17/23/27/29/41,in-joins 21/22/24/27/28/30,in-subquery-in-join-condition 7/8/13/14/19/20/23/24/25/26/37/38。
  - FULL OUTER 也在其中(上一轮我标为未验证的风险，现已排除)。
- 同时引用两侧的 in-subquery-in-join-condition 43/44,原生报 `referencing columns from more than one table`;Spark 也报错。
- 右侧(提示为 "right side"),共 8 条:LEFT SEMI / LEFT ANTI 的 ON 里 IN、NOT IN、EXISTS、NOT EXISTS 引用右侧，即 exists-in-join-condition 21/22/25/26 和 in-subquery-in-join-condition 17/18/21/22。原生仍报 `Unknown error`,P31-90 没有覆盖这一类，所以这部分拒绝保留。
- 另外顺手测了两条:
  - `x RIGHT ANTI JOIN y ON ... AND EXISTS (... WHERE z2 = y2)` 报 `Index 3 out of bounds for length 2`;
  - `RIGHT SEMI JOIN ... EXISTS (... y2)` 报 `Unknown error`。
  - Spark 没有 RIGHT SEMI/ANTI,所以与方言无关。我推断 P31-90 之前 RIGHT ANTI 也是报错(走的是和 RIGHT SEMI 相同的 semi 路径),但没有在旧构建上验证。这一点登记为原生后续项(RIGHT SEMI/ANTI 的 ON 子查询)。

**改动**
- `SparkJoinConditionSubqueries.java`(+19/-54):
  - `check` 只保留 LEFT SEMI / LEFT ANTI 的 ON 里 IN、EXISTS、NOT EXISTS 引用右侧时的拒绝，提示文案不变("... refers to the right side (the StarRocks planner cannot plan it)");
  - 删除保留侧的判断(leftKept/rightKept);
  - 类注释改为说明保留侧已由 P31-90 原生修复。
  - 类还有别的用途，所以没有删类。
- `QueryAnalyzer.java`:调用处保留，只改注释(+1/-1)。
- `SparkB31Fix3Test.java`:删除 `subqueryOnTheKeptSideOfAnOuterJoinIsRejected`(-25)。
  - 选择删除而不是改断言，理由：分析期能断言的只有"不再拒绝"，这是表面测试;真正要证明的"返回保留侧全部行"已由原生的 `SubqueryInOuterJoinOnTest`(撤 P31-90 会红)、`test_spark_b31_native_outer_join_on_subquery`,以及回放里这 25 条变成 match 覆盖。
  - `subqueryOnTheRightSideOfASemiOrAntiJoinIsRejected` 和 `subqueriesThatStarRocksPlansCorrectlyAreKept` 保留不变。
- `toggle-fixes-p31.py`:按指示本应删除 P31-8,但右侧这部分拒绝还在，所以没删，只改了说明。
  - off 时整个检查返回，规划器报 "Unknown error";
  - 红：`SparkB31Fix3Test#subqueryOnTheRightSideOfASemiOrAntiJoinIsRejected`;
  - 条目的替换串没变(条件行未改)。

**需要重录的 R**
- `test/sql/test_spark_b31_fix3/R/test_spark_b31_fix3` 第 8-10 行(T 不动):原来是 `E: ... refers to the rows the join keeps`,改为 5 行：`1 None`、`3 3`、`5 None`、`7 None`、`9 9`(也就是 Spark in-joins:22 的结果，对 s1 LEFT JOIN s2)。
- 协调者的清单里没有这一项，请一并重录。

**open-native**:Q-B 改为"已修(P31-90),P31-8 已撤保留侧部分;semi/anti 引用右侧的拒绝保留"。

### 3. 文档(en/zh/ja 各一份)

- 删除已知差异"外连接或反连接 `ON` 条件中的子查询"整条(默认方言也已修好)。
- 删除已知差异"带 `count` 和 `HAVING` 的标量子查询"整条。
  - 这一条里附带说明的"无 GROUP BY 聚合上的 EXISTS 跟随版本",描述的是与 Spark 一致的行为，不算差异，所以随条目一起删掉。
- Unsupported 一节:
  - 原来的"保留侧 + 右侧"一条，改成只写"`LEFT SEMI`/`LEFT ANTI JOIN` 的 `ON` 子查询引用右侧，规划器无法规划",并加一句"外连接或反连接引用保留侧的子查询，结果与 Spark 一致";
  - P31-91 没有另起一条：现有"规划器无法执行的写法"一条里本来就有"位于集合运算之下(两个关联查询的 `UNION`)",我把它改写为"位于集合运算的分支中(`EXISTS (SELECT ... WHERE z.c = t.c UNION SELECT ...)`,`UNION`/`INTERSECT`/`EXCEPT` 均报 `Not support the subquery!`;Spark 4.2 能执行,Spark 3.5 同样报错)"。这样不会出现两条重复的说法。如果你仍然要单列一条，告诉我即可。
- 行数:en +2/-23,ja +2/-23,zh +2/-19。

### 4. 分类与回放

- `classify.py` 不用改:
  - `Not support the subquery` 本来就在 `PLANNER_DOC_PATTERNS` 里，s42a 的 "raises where Spark returns rows" 会归 `unsupported:docs-unsupported`(planner cannot run it);
  - s35 里 Spark 也报错的情况，归 `known:error-class`;
  - `open:native-column-statistics` 分支保留，只剩 ORDER BY all 一条，所以没有新增 `unsupported:native-correlated-set-operation`。
- `open-native.md`:`open:native-column-statistics` 改为"P31-91 已改为明确报错;ORDER BY all 另是原因，仍开放";Q-C 后半改为"已修(P31-92)"。

**预计会变化的回放条目(实施会话跑 `replay-check-all --update-expected`)**

| 来源 | 模式 | 条目 | 原分类 | 新分类 |
|---|---|---|---|---|
| P31-8 保留侧放行 | s42a | exists-in-join-condition 7/13/17/23/27/29/41,in-joins 21/22/24/27/28/30,in-subquery-in-join-condition 7/8/13/14/19/20/23/24/25/26/37/38,共 25 条 | `unsupported:docs-unsupported` | match |
| P31-8 保留侧放行 | s42a | in-subquery-in-join-condition 43/44 | `unsupported:docs-unsupported` | 两边都报错,`known:error-class` |
| P31-8 保留侧放行 | s35 | in-joins 21/22/24/27/28/30 | `unsupported:docs-unsupported` | match(Spark 3.5 的行与 4.2 相同) |
| P31-8 右侧 | s42a | exists-in-join-condition 21/22/25/26,in-subquery-in-join-condition 17/18/21/22 | 不变 | 不变 |
| P31-91 | s42a | exists-joins-and-set-ops 17/18/20/22/24,in-set-operations 16/17/19/21/22/23/25/27,共 13 条 | `open:native-column-statistics` | `unsupported:docs-unsupported` |
| P31-91 | s35 | 同上 13 条 | `known:error-class` | 仍是 `known:error-class`,SR 报错文本变了(STALE) |
| P31-91 | s35、s42a | column-resolution-sort 4(ORDER BY all) | `open:native-column-statistics` | 不变 |
| P31-92 | s35、s42a | scalar-subquery-count-bug 7/8 | rows differ | match |
| P31-92 | s42a | scalar-subquery-select 43 | rows differ | match |
| P31-92 | s42a | nested-scalar-subquery-count-bug 7 | 不变(派生表嵌套，另一原因) | 不变 |
| 撤 P31-72 | s35/s35a/s42 | 各 3 行 higher-order-functions 的错误文本(`-> coalesce(v)`/`map{k:coalesce(v)}`) | 分类不变 | 文本变为 `-> v`/`map{k:v}`(STALE) |
| 撤 P31-72 | 四种模式 | higher-order-functions 4/5/32/33 | match | 仍为 match,改由 P31-89 保证 |

### 文件清单(本节，工作树未提交)

- 方言:
  - `SparkExprBuilder.java` +1/-14
  - `SparkJoinConditionSubqueries.java` +19/-54
  - `QueryAnalyzer.java` +1/-1(只改注释)
- 测试:
  - `SparkB31Fix3Test.java` -25
  - `SparkB31Fix9Test.java` +6/-4
  - `LambdaBodyRootAnalyzeTest.java` +4/-11
- 文档:`docs/{en,zh,ja}/sql-reference/Spark_sql_dialect.md`
- 记录:`toggle-fixes-p31.py` +4/-9,`b31/open-native.md` +4/-4,本文件。

**自查**
- checkstyle 无违规;SparkB31Fix9Test 的类注释有一行超过 130 字符，已经拆行修正。
- toggle 整体 off→on、逐项 off→on(P31-8、P31-89..92)后,fe 源码的 sha 都回到 `edb657515ca21e79`;每一项 off 都确实改动了源码。

**实施会话该跑的**
1. `cycle.sh fe-ut "SparkB31Fix3Test,SparkB31Fix9Test,LambdaBodyRootAnalyzeTest,SubqueryInOuterJoinOnTest,SparkB31Fix8Test,SparkFunctionTest"`,外加 N24 全量。
2. 撤改证明:
   - `cycle.sh revert SparkB31Fix3Test P31-8`(用例为 subqueryOnTheRightSideOfASemiOrAntiJoinIsRejected);
   - `cycle.sh revert "LambdaBodyRootAnalyzeTest,SparkB31Fix9Test" P31-89`;
   - P31-90/91/92 的撤改证明之前已经做过，不用重复。
3. 部署后:
   - 用 sql-record 重录 `test_spark_b31_fix8`(第 113 行)和 `test_spark_b31_fix3`(第 8-10 行);
   - `replay-check-all --update-expected`,按上表核对变化的条目。

**无法验证的点**
- 没有编译，也没有跑 UT。
- 那 25 条保留侧语句，我是在默认方言里核对结果的;Spark 方言下的结果要等回放确认(方言对 IN 的浮点键改写只影响 FLOAT/DOUBLE,这几条都是 INT)。
- s35 的 in-joins 6 条，我是按 Spark 3.5 的行与 4.2 相同推断会变成 match 的。
- scalar-subquery-count-bug 7/8 在 s35 会不会变成 match,也要看回放。

## 项 C:USING/NATURAL 连接后的限定名与限定星号(P31-93;审计代理,2026-12-21,基于 fb301b5ba7b)

**现象**:`nt1 JOIN nt2 USING (k)` 之后:
- `nt2.k` 解析不到(RIGHT JOIN 时是 `nt1.k`,FULL 时两者都解析不到);
- `nt2.*` 不含 `k`;
- 原因:`QueryAnalyzer#createJoinRelationFields` 只保留合并列，两侧被合并掉的键列从作用域里删掉了。

### 设计(以审计报告第 2 节为基础，按 Spark 实测调整了顺序)

**Field 新增 `usingHidden`**
- 新增静态方法 `Field.usingHidden(other)`,返回 `visible=false, usingHidden=true` 的副本。
- 原有三个公开构造函数都把它设为 false,拷贝构造函数照抄;69 处 `new Field(` 的行为不变。
- 6 参构造函数改为委托给新增的 7 参私有构造函数，字段赋值不变。

**RelationFields#resolveFields**
- 名字不带限定时跳过隐藏字段，所以不加限定的 `k` 仍只解析到合并列，不会多出歧义。
- 带限定时可以命中隐藏字段(`canResolve` 按别名匹配)。
- struct 路径下，隐藏字段只在限定名的表名与它的别名匹配时才参与。

**QueryAnalyzer#createJoinRelationFields 的作用域布局**
- 顺序为：合并列 → 被合并的键列(隐藏) → 其余列 → 一侧多出的同名非键列(隐藏)。
  - 被合并的键列：INNER/LEFT 取右侧键,RIGHT 取左侧键,FULL 取两侧键(先左后右),各自按 USING 顺序;
  - 其余列：左侧在前、右侧在后，嵌套 USING 已隐藏的键留在原位;
  - 同名非键列：例如先用 ON 连接后一侧有两个 `a`,第二个放到最后。
- 键 = 每侧按名字找到的第一个非隐藏字段(新增 `firstUsingField`),原来选合并列的逻辑不变，只是候选里排除了隐藏字段。
- 外连接时，隐藏键取 joinedFields 里的可空副本，所以 LEFT JOIN 的 `b.k` 可为 NULL。
- 合并列仍占前 N 个下标,`buildFullOuterJoinUsingPlan` 按下标改写成 coalesce 的做法不用改。
- 这样排是为了让 `t2.*` 直接按作用域顺序输出就与 Spark 一致(下面有本地实测)。

**RelationTransformer#deduplicateUsingColumns**
- 按同样的布局、同样的键下标规则拼出列(+51/-21)。
- `findColumnByName` 改为跳过隐藏字段(新增 `findUsingColumn`);没有隐藏字段时，行为与原来完全相同。
- FULL 时，合并槽位里的左侧列在隐藏块里再出现一次(同一个 ColumnRef),`buildFullOuterJoinUsingPlan` 只替换合并槽位，隐藏块里的仍是原列。

**SelectAnalyzer 的星号**
- 限定星号 `b.*` 会包含隐藏字段，顺序就是作用域顺序(键列在前);不加限定的 `*` 仍只按 `isVisible` 过滤。
- 星号输出的字段改为普通可见字段，所以派生表外层能用不加限定的名字引用。

**SparkViewAliases(方言文件，只改 2 行)**:统计视图星号列数时，限定星号也计入隐藏键，与 SelectAnalyzer 一致。

**USING 顺序与嵌套的依据：本地 Spark 4.2.0 实测**(`scratchpad/b31/uq_spark*.sql`)

| 查询 | Spark 结果 | 说明 |
|---|---|---|
| `t2.*`,t2 列序为 (v2, k) | (k, v2) | 键列在前 |
| `m2.*` of `USING (a, b)`,m2 列序为 (d, b, a) | (a, b, d) | 按 USING 顺序 |
| `m2.*` of `m1 JOIN m2 USING (b) JOIN m3 USING (a)` | (b, d, a) | m2.a 不是外层的键，所以留在后面 |
| `m2.*` of `m3 JOIN (m2 JOIN m1 USING (b)) USING (a)` | (a, b, d) | m2.a 是外层的键，排到前面 |

- 我按上面的布局逐条推演，这几条都与 Spark 一致。
- `SELECT *` 里一侧多出的同名非键列(r9/r10:`m1 JOIN m2 ON m1.b = m2.b JOIN m3 USING (a)` 里的 `m2.a`):Spark 会列出,SR 不列出。原来 SR 是直接删掉这一列，现在可以用 `m2.a`、`m2.*` 取到。为了不让不加限定的 `a` 出现歧义，这一点不改，作为已知差异写进文档。

**嵌套 USING 的结论**
- 协调者原来预期"嵌套同名时外层会丢内层的隐藏字段，记为已知限制"。按现在的布局，内层隐藏的键会留在外层作用域里，所以嵌套 USING/NATURAL 也能解析(FE 用例、T 第 7 条、回放 natural-join 26/30 都覆盖到)。
- 真正剩下的限制只有上面一条"一侧第二个同名非键列不在 `SELECT *` 里"，已写进三语文档。

### 文件与行数(port41 工作树，未提交)

| 类别 | 文件 | 行数 |
|---|---|---|
| 原生 | `fe/fe-core/src/main/java/com/starrocks/sql/analyzer/Field.java` | +25 |
| 原生 | `fe/fe-core/src/main/java/com/starrocks/sql/analyzer/RelationFields.java` | +10/-1 |
| 原生 | `fe/fe-core/src/main/java/com/starrocks/sql/analyzer/QueryAnalyzer.java` | +46/-2 |
| 原生 | `fe/fe-core/src/main/java/com/starrocks/sql/analyzer/SelectAnalyzer.java` | +8/-2 |
| 原生 | `fe/fe-core/src/main/java/com/starrocks/sql/optimizer/transformer/RelationTransformer.java` | +51/-21 |
| 原生测试 | `fe/fe-core/src/test/java/com/starrocks/sql/plan/JoinUsingQualifiedNameTest.java` | 新 |
| 原生 test/sql | `test/sql/test_spark_b31_native_using_qualifier/T/test_spark_b31_native_using_qualifier` | 新，默认方言;8 条查询的期望行写在注释里，取自本地 Spark 4.2.0 |
| 方言 | `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkViewAliases.java` | +2/-1 |
| 文档 | `docs/{en,zh,ja}/sql-reference/Spark_sql_dialect.md` | 见下 |
| 记录 | `toggle-fixes-p31.py` | 新增 P31-93,路径常量 `SELECTANALYZER`、`RELATIONFIELDS` |
| 记录 | `b31/open-native.md` | Q-D 改为已修 |

- 文档：删除两条已知差异，即 "`t.*` of a join `USING`" 和 "Qualified references to the columns of a `USING` or `NATURAL` join";新增一条 "A second column of a `USING` name on one side of a join"。三语各一份。
- 拆分提交时：原生(Field、RelationFields、QueryAnalyzer、SelectAnalyzer、RelationTransformer、JoinUsingQualifiedNameTest、test/sql 新目录)为一组;方言(SparkViewAliases、文档)为一组。

### 测试与红绿

**`JoinUsingQualifiedNameTest`**(PlanTestBase;t0 的列 a=1..3、b=4..6、c=7..9)
- `qualifiedNamesAreTheColumnsOfEachSide`:
  - INNER、LEFT、RIGHT、FULL 四种连接下，`select a.v1, b.v1` 都输出 `OUTPUT EXPRS:1: v1 | 4: v1`;
  - FULL 时合并列是 `coalesce(1: v1, 4: v1)`,`a.v1`、`b.v1` 仍是各自的列;
  - 嵌套 `a join b using (v1) left join c using (v1)` 输出 `1: v1 | 4: v1 | 7: v1`。
- `qualifiedStarIncludesTheKeyFirst`:
  - `b.*` 为 `4|5|6`;
  - 子查询 b 的列序是 (v3, v2, v1) 时,`b.*` 为 `4: v1 | 6: v3 | 5: v2`;
  - FULL 的 `a.*, b.*` 为 `1|2|3|4|5|6`;
  - 不加限定的 `*` 仍是 `1|2|3|5|6`(回归保护);
  - 派生表外层不加限定引用 `v1` 得到 `4: v1`。
- 红绿预期：修复后两个方法都绿。修复前，或者撤掉 P31-93 后，限定名报 cannot be resolved,`b.*` 缺 v1,两个方法都红。

**test/sql**:8 条查询，覆盖：
- LEFT JOIN 无匹配时 `uq2.k` 为 NULL;
- RIGHT JOIN 无匹配时 `uq1.k` 为 NULL;
- FULL OUTER JOIN;
- `uq1.*, uq2.*`(uq2 的列序是 (v2, k),检验键列在前);
- LEFT JOIN 的 `uq2.*` 含 NULL 行;
- 不加限定的 `*` 只含一个 k;
- 嵌套 USING;
- 派生表引用限定名。

撤掉 P31-93 时，第 1、2、3、4、5、7、8 条会红(报错或少列)。

**撤改项 P31-93**:改两处，都改回原来的可见性。
- `RelationFields` 带限定解析时排除隐藏字段;
- `SelectAnalyzer` 星号只保留可见字段。
- 作用域布局保持新的，所以 off 状态能编译，行为等同原来(`b.k` 解析不到,`b.*` 缺 k)。

**自查**
- checkstyle 无违规。
- toggle 整体 off→on、P31-93 单项 off→on 后,fe 源码 sha 回到 `626022ea5657c912`;off 时源码确实有变化。

### 预计会变化的回放条目(实施会话跑 `--update-expected` 时核对)

| 文件 | 模式 | 条目 | 原分类 | 新分类 |
|---|---|---|---|---|
| using-join | s35、s42a | 4、18、26、34 | `open:P0`(nt1.*, nt2.* 少列) | match |
| using-join | s35、s42a | 5 6 7 8 10 19 20 21 22 27 28 29 30 31 35 36 37 39 40(19 条) | `open:P2`(限定名报错) | match |
| using-join | 仅 s42a | 41(`... b USING(col1) WHERE b.col1`,Spark 返回 0 行) | `open:P2` | match |
| natural-join | s35、s42a | 12、15、22、26、30 | `open:P0` | match |
| natural-join | s35、s42a | 16 17 18 19 20 23 27 29 | `open:P2` | match |
| natural-join | 仅 s42a | 32、33(一侧两个 c1,报 "Column 'c1' is ambiguous") | `open:P2` | 不变，另一个原因 |
| natural-join | s35、s42a | 24(派生表外层的 nt2.k,Spark 也报错) | `known:error-class` | 不变 |

- 合计：s35 using-join 23 条、natural-join 13 条;s42a using-join 24 条、natural-join 13 条，预计都转为 match。
- natural-join 22 和 26/30 的行与列序是按 Spark 的结果推断的，请以回放为准。

### 风险
- 所有 USING 连接的作用域都多出了隐藏字段，物理计划多投影几列，但会被列裁剪去掉。现有 JoinTest 里 FULL USING 的槽位编号(`coalesce(8: v1, ...)`、`<slot 10>`)不受影响，因为没有新建 ColumnRef。
- 依赖作用域字段个数的地方(ExpressionMapping、FieldReference、关联字段下标)两端是一致的;我核对过 `getAllFields()` 的 49 处调用，涉及连接作用域的只有星号展开、SparkViewAliases、SparkNaturalJoin(按 isVisible 过滤，隐藏字段自动排除)。
- Trino 解析器同样走原生 USING 逻辑，所以 Trino 下 `b.k` 也会变成可以解析(更宽松，不会把原来能跑的查询打掉)。
- struct 类型的 USING 列配合限定名访问子字段的写法没有测试。

### 无法验证的点
- 没有编译，也没有跑 UT。
- `OUTPUT EXPRS` 里的列编号是按 PlanTestBase 的扫描顺序推的;如果断言失败，请贴计划原文。

### 给实施会话的 N59 步骤草稿
1. `cycle.sh sync`,然后 `cycle.sh fe-ut "JoinUsingQualifiedNameTest,JoinTest,AnalyzeJoinTest,AnalyzeAsofJoinTest,AnalyzeStmtTest,TableFunctionTest,TrinoQueryTest,SparkParserBasicTest,SparkB31Fix3Test"`,外加 N24 全量(USING 是公共路径，建议全量)。
2. `cycle.sh revert JoinUsingQualifiedNameTest P31-93` → `REVERT OK`。
3. 构建 b31n59,部署并核对制品和 FE 启动时间。
4. `cycle.sh sql-record test/sql/test_spark_b31_native_using_qualifier`,逐条对照 T 的注释;再跑 harness 全量 test_spark_b31_*。
5. `replay-check-all --update-expected`,按上表核对 using-join 和 natural-join 的变化，其余条目应无变化。
6. 提交拆成三个:
   - `[BugFix] Resolve the qualified names of the columns of a USING join`(原生 5 个文件 + JoinUsingQualifiedNameTest + test/sql 新目录 + R);
   - `[Doc] Spark dialect: ...`(SparkViewAliases + 三语文档 + open-native);
   - `[Tool] ...`(toggle P31-93 + 本报告 + 回放 expected)。

### 项 C 补:N59 的 T q3 报 `Column 'k' is ambiguous`(只读定位后选 A)

**1. 在哪一步报歧义**
- `SelectAnalyzer#analyzeOrderBy` 在 `computeAndAssignOrderScope` 构造的 ORDER BY 作用域里解析 `k`。
- 这个作用域的第一层是输出作用域，收录 SlotRef 或带别名的输出项。q3 的三个输出项 `uq1.k`、`uq2.k`、`k` 都是 SlotRef,输出名都是 `k`。
- 不带限定的 `k` 在这一层命中三个字段,`Scope#resolveField` 直接抛 `Column 'k' is ambiguous`,不会退到第二层的 FROM 作用域(连接作用域里不带限定的 `k` 只剩合并列，本来是唯一的)。

**2. 这是 SR 原有的行为，与 P31-93 无关**(在集群上验证，两种方言结果一样)
- `SELECT x1 AS k, x2 AS k FROM (select 1 k, 2 x1, 3 x2) t ORDER BY k`:默认方言和 Spark 方言都报 `Column 'k' is ambiguous`,本地 Spark 4.2 返回 `2 3`。
- `select t1.k, t2.k from (select 1 k) t1 join (select 1 k) t2 on t1.k = t2.k order by k`:SR 同样报歧义。
- P31-93 之前 `uq2.k` 本身就解析不到，这条语句在更早一步就失败了，所以这个问题以前没暴露。

**3. Spark 的解析方式(本地 4.2 实测)**
- ORDER BY 先按 select 列表解析;列表里同名项有歧义时，回落到 FROM 子句的输出去解析。
- USING 连接里，不带限定的 `k` 在 FROM 那一层只匹配合并列(隐藏键是元数据列，不参与不带限定的匹配),所以能解析:`ORDER BY k` 按合并列排序。
- ON 连接时 FROM 那一层也有两个 `k`,Spark 报 `UNRESOLVED_COLUMN.WITH_SUGGESTION`。

**选 A**:q3 改成 `ORDER BY 3, uq2.v2`(第 3 列就是合并列 k),在 T 注释里说明原因;期望行不变。
- 本地 Spark 4.2 实测新写法返回 (NULL,four,four)(one,one,one)(one,one,one)(three,NULL,three)(two,two,two),与原注释一致。
- 不在 P31-93 里修，因为这是 ORDER BY 的通用解析规则(输出层有歧义时 SR 报错，而 Spark 回落到 FROM 层),与 USING 限定名无关。要改得动 `SelectAnalyzer` 的 ORDER BY 作用域规则，影响所有方言的 ORDER BY,应另立一项评估。
- 回放里没有命中这条规则的 using-join/natural-join 条目:7、37、19 等用的是别名 `key` 或限定名 `nt2.k`。所以第 8 条里预计转 match 的清单不变。
- FE 用例 `JoinUsingQualifiedNameTest` 不涉及 ORDER BY,不用改。

**建议登记为待评估项**:`open:order-by-ambiguous-output-fallback`。即 ORDER BY 的名字在输出层有歧义时,Spark 回落到 FROM 层,SR 报 ambiguous。默认方言和 Spark 方言都是这样。

**改动文件**:只有 `test/sql/test_spark_b31_native_using_qualifier/T/test_spark_b31_native_using_qualifier` 的 q3(多一行注释,ORDER BY 改写)。

**重录步骤**:
1. 用 `cycle.sh sql-record test/sql/test_spark_b31_native_using_qualifier` 重录 R(只有 q3 变化，期望 5 行同上);
2. 不需要重新构建,b31n59 上直接录即可;
3. 不需要重跑 fe-ut,也不需要再做 revert 证明;但如果要证明这份 T 撤掉 P31-93 会变红，第 3 条现在也会报 `uq1.k`/`uq2.k` cannot be resolved。

### 项 C 补 2:更正上一节，并在 SR 上实测 T 全部 8 条

**更正**:上一节说"改成 `ORDER BY 3` 即可",这个判断没有在集群上验证，是错的。上一节对第 1、2 点的定位也不准确：实际报歧义的不是 ORDER BY 项本身。

**真正的路径**
- 查询带 ORDER BY 时,`QueryTransformer#projectForOrder` 会把每个 SlotRef/带别名的输出项登记到 ORDER BY 作用域，调用的是 `ExpressionMapping#put(expression, ...)`。
- 对 SlotRef,它要先在 ORDER BY 作用域里解析一次(`scope.tryResolveField`)。
- 这个作用域的第一层是 `SelectAnalyzer#computeAndAssignOrderScope` 里的输出字段。`enable_strict_order_by=true`(集群默认值)时,`removeDuplicateField` 按"名字 + 原始表达式"去重。
- q3 的三个输出 `uq1.k`、`uq2.k`、`k` 名字相同、原始表达式不同，三个都保留下来。
- 于是登记不带限定的输出项 `k` 时，在第一层命中三个 `k`,`Scope#resolveField` 抛 `Column 'k' is ambiguous`。
- 这一步与 ORDER BY 写的是什么无关(序号、限定名都一样),这就是实施会话看到 `ORDER BY 3`、`ORDER BY uq1.k` 也失败的原因;不带 ORDER BY 时不走 `projectForOrder`,所以能跑。

**是原有行为(集群实测，不用 USING,与 P31-93 无关)**
- `select t1.a as k, t2.b as k, k from (select 1 k, 5 a) t1 join (select 2 b) t2 on true order by 3` → `Column 'k' is ambiguous`;
- 去掉 `order by 3` → `5 2 1`;
- 本地 Spark 4.2 带 `ORDER BY 3` → `5 2 1`。
- 这是原生的 ORDER BY 缺陷：输出里有不带限定的 SlotRef,又有其他同名、来源不同的输出项时，任何 ORDER BY 都会报歧义。建议登记为 `open:native-order-by-duplicate-output-names`,另起一项，不在 P31-93 里处理。

**T 的改动**
- q3 改为 `SELECT uq1.k AS a, uq2.k AS b, k AS m FROM uq1 FULL OUTER JOIN uq2 USING (k) ORDER BY m, uq2.v2;`,用别名区分三列，三种 k 都还覆盖到;注释里说明了原因。
- 本地 Spark 4.2 结果:(NULL,four,four)(one,one,one)(one,one,one)(three,NULL,three)(two,two,two),与注释一致。

**SR 实测**:在 b31n59 上(FE StartTime 2026-12-21 06:18:43),用临时库 b31tmp_uq 执行整份 T。8 条全部通过，行与顺序都与 T 注释一致:

| 条目 | 内容 | 结果 |
|---|---|---|
| q1 | LEFT JOIN | (one,one,one)×2、(three,NULL,three)、(two,two,two) |
| q2 | RIGHT JOIN | (one,one,one)、(NULL,four,four)、(one,one,one)、(two,two,two) |
| q3 | FULL OUTER JOIN | (NULL,four,four)、(one,one,one)×2、(three,NULL,three)、(two,two,two) |
| q4 | `uq1.*, uq2.*` | (one,1,one,1)、(one,1,one,5)、(two,2,two,22) |
| q5 | LEFT JOIN 的 `uq2.*` | (one,1)、(one,5)、(two,22)、(NULL,NULL) |
| q6 | 不带限定的 `*` | (four,NULL,4)、(one,1,1)、(one,1,5)、(three,3,NULL)、(two,2,22) |
| q7 | 嵌套 USING | (one,one,one,one)×2、(two,two,NULL,two) |
| q8 | 派生表引用限定名 | NULL、four、one、one、two |

临时库用完已 force 删除，复查为空。

**改动文件**:只有 `test/sql/test_spark_b31_native_using_qualifier/T/test_spark_b31_native_using_qualifier`(q3 及其注释)。原生代码没有改。

**重录**:在 b31n59 上运行 `cycle.sh sql-record test/sql/test_spark_b31_native_using_qualifier` 即可，不用重新构建，也不用重跑 fe-ut。

### 项 C 补 3:s42a 里没有预测到的 36 条变化(只读核对,b31n59,对比 HEAD~1)

核对方式：按 (file, idx, sha1, occ) 比较 category 和 kind;原始数据看 `b31/replay-b31n59/s42a.jsonl.gz`。

**1. 转为 match 的 25 条：都是 USING 限定名修复带来的正确变化**
- 共同点：每条都用到了被隐藏的那一侧键列(`cte1.col1`/`t4.col1`、`t2.c1`、`t3.c1`、`v2.col1`/`v2.col2`)。原来 SR 报 `Column ... cannot be resolved`,现在结果与 Spark 一致。

| 文件 | 条目 | 写法 | 结果 |
|---|---|---|---|
| cte | 46、47 | `SELECT cte1.col1 FROM t4 JOIN cte1 USING (col1)` 及对称写法 | 两边都是空集(表本身无数据),与 Spark 相同 |
| generators-resolution-edge-cases | 21 | `explode(array(t1.c1, t2.c1))` over FULL OUTER JOIN USING | SR 6 行 {NULL,3,1,NULL,2,2},与 Spark {1,2,2,3,NULL,NULL} 多重集相同(无 ORDER BY) |
| in-subquery/in-count-bug | 10、11、18、19 | 子查询 `t1 join t3 using (c1) where t3.c1 = t1.c2` | `0 1`,与 Spark 一致 |
| order-by-and-having-on-top-of-aggregate-with-join | 18 19 24 25 42 43 48 49 | `v1 NATURAL JOIN v2 ... ORDER BY MAX(v2.col1)` 等 | 行与顺序都与 Spark 相同 |
| 同上 | 66 67 72 73 90 91 96 97 | `... HAVING MAX(v2.col1) > 5` 等，没有 ORDER BY | 行集合与 Spark 相同 |

没有误判。

**2. known:error-class 变为 open:P1 的 11 条：不是 P31-93 新引入的宽松，而是它把两个原有的差异暴露了出来**

(a) join-resolution-edge-cases 10、11、12
- SQL 分别是:
  - `SELECT 1 FROM t2 NATURAL JOIN t1 JOIN t2 ON t2.col1 = t1.col1 WHERE t2.col2 = 1`
  - 同一语句改成 `GROUP BY t2.col2 HAVING t2.col2 = 1`
  - 同一语句改成 `ORDER BY t2.col2`
- Spark 报 `AMBIGUOUS_REFERENCE`(t2 出现了两次);SR 现在返回空集(表无数据)。
- 原来 SR 报的是 ``Column '`t1`.`col1`' cannot be resolved``(t1.col1 是被 NATURAL 合并掉的键列),碰巧和 Spark 一样是报错，归为 error-class。
- 真正的原因是 P31-17:同一个表不加别名自连接时，方言给右侧的表生成一个别名(`SparkRelationBuilder#visitJoinRelation`,注释里写明了 "a qualified reference t.c reads the left input (Spark reports it as ambiguous)")。这一点文档里已经作为已知差异登记了(en 第 554 行 "Rarer forms of the 4.2 extensions":"after a join of a table with itself without aliases (`t JOIN t`), `t.c` reads the left side where Spark reports it as ambiguous")。
- 集群实测(Spark 方言，临时库 b31tmp_jr,已 force 删除):不用 USING 的 `SELECT 1 FROM t2 JOIN t1 ON t2.col1 = t1.col1 JOIN t2 ON t2.col1 = t1.col1 WHERE t2.col2 = 1` 同样能跑，返回 2 行;`SELECT t2.col1 FROM t2 JOIN t2 ON true` 也能跑。所以这和 USING 无关。
- 结论：不需要在 SR 侧补拒绝。建议在 classify 里按 (file, idx) 加一条 `known:self-join-unaliased`(写法仿照 `KNOWN_GROUP_BY_ALL_ALIAS_CASES`),理由指向上面那条文档。
- 如果一定要像 Spark 一样报歧义：需要在分析期识别"生成别名的自连接 + 限定名"并抛 AMBIGUOUS_REFERENCE,估计 40-60 行(SparkRelationBuilder 给生成别名打标记，分析器的限定名解析处判断)。这会改变 P31-17 已经认可的行为，并影响 join-empty-relation 17/18 一类用例。不建议。

(b) order-by-and-having-on-top-of-aggregate-with-join 114 115 120 121 138 139 144 145
- 例:`SELECT SUM(col2) FROM v1 NATURAL JOIN v2 GROUP BY v1.col1 HAVING MAX(v2.col1) > 5 ORDER BY MAX(v2.col1)`
- Spark 4.2 报 ``UNRESOLVED_COLUMN.WITH_SUGGESTION (objectName `v2`.`col1`)``;SR 返回 `7, 3`(行集合与对应的无 ORDER BY 版本 66 一致，按 MAX 排序)。
- 这是 Spark 自身的限制。Spark 测试文件第 191、226 行的注释写着 "These mostly fail because Spark does not support referencing any attributes under aggregate expressions in ORDER BY on top of HAVING"。限制与是否为 USING 隐藏列无关。
- 同一文件里，引用可见列(`col1`、`v1.col1`、`v1.col2`)的同类语句 110-113、116-119、134-137、140-143,在这次修改之前就已经是 open:P1(SR 能跑,Spark 报错)。这 8 条只是因为 `v2.col*` 现在能解析，加入了同一组。全组 24 条的 Spark 报错是 20 条 UNRESOLVED_COLUMN、4 条 UNSUPPORTED_EXPR_FOR_OPERATOR。
- 结论：不收窄。要模拟 Spark 的这个限制，就得让 SR 拒绝合法的 SQL,改动大(ORDER BY 作用域按 HAVING 分层，估计远超 100 行),收益是负的。
- 建议：全组 24 条归为 known(新增 `known:order-by-over-having-aggregate`,规则是 file 等于该文件且 kind 为 "runs where Spark raises"),并补一条文档。不影响已转 match 的条目(那些是 ORDER BY 或 HAVING 单独出现的写法,kind 不同)。
- 文档措辞建议(en,放在 Known differences 里):
  "- **`ORDER BY` on top of `HAVING` that refers to a column under an aggregate.** *Symptom*: `SELECT SUM(col2) FROM v1 JOIN v2 USING (col1) GROUP BY v1.col1 HAVING MAX(v2.col1) > 5 ORDER BY MAX(v2.col1)` runs and orders by the aggregate; Spark 4.2.0 raises `UNRESOLVED_COLUMN.WITH_SUGGESTION` (or `UNSUPPORTED_EXPR_FOR_OPERATOR`), because its analyzer does not resolve a column under an aggregate in an `ORDER BY` above a `HAVING`. *Applies to*: the Spark dialect. *Cause*: StarRocks resolves the `ORDER BY` against the `FROM` clause whether or not there is a `HAVING`. *Workaround*: none needed."
- zh 措辞建议:"- **`HAVING` 之上的 `ORDER BY` 引用聚合内的列。** *现象*:... 在方言中按聚合排序返回结果,Spark 4.2.0 报 `UNRESOLVED_COLUMN.WITH_SUGGESTION`(或 `UNSUPPORTED_EXPR_FOR_OPERATOR`),因为其分析器不解析 `HAVING` 之上 `ORDER BY` 中聚合内的列。*适用范围*:Spark 方言。*原因*:StarRocks 不论有无 `HAVING`,都按 `FROM` 子句解析 `ORDER BY`。*规避办法*:无需规避。"
- ja 版按同样的结构翻译。

**3. in-limit 3、15 的 kind 文本变化(rows differ → 空)**
- 这两条都是 `... LIMIT 2` / `LIMIT 2 OFFSET 2`,不带 ORDER BY,结果本身不确定;分类由规则固定为 `tool:nondeterministic-limit`,没有变。
- 这次 SR 碰巧选中了和 Spark 相同的两行(只是顺序不同),逐行比较的 kind 文本于是从 "rows differ" 变成空。上一轮选中的是别的行。
- 与 P31-93 无关，属于正常的不确定性，可以接受;expected 里这类 kind 文本会随运行抖动，建议 replay-check 对 `tool:nondeterministic-limit` 不比较 kind。

### 项 C 补 4(N62):两个 known 分类与 HAVING 文档(已按协调者批准实施)

**classify 规则**:`tools/spark-compat/sqltest/classify.py`
- 新增两个常量，放在 `KNOWN_GROUP_BY_ALL_ALIAS_CASES` 之后:
  - `KNOWN_SELF_JOIN_UNALIASED_CASES`:按 (file, idx) 列出 join-resolution-edge-cases 10、11、12;
  - `KNOWN_ORDER_BY_OVER_HAVING_FILES`:只含 order-by-and-having-on-top-of-aggregate-with-join。
- 在 `kind == "runs where Spark raises"` 的分支里，紧接 `known:group-by-all-alias` 之后加两个分支，分别归为 `known:self-join-unaliased`、`known:order-by-over-having-aggregate`。
- 其他 kind 不受影响。

**测试**:`test_classify.py` 新增 `testN62AcceptedResolutions`。
- 正例：两个新分类各一条。
- 反例:join-resolution-edge-cases 13 仍是 open:P1;同一文件里 kind 为 "raises where Spark returns rows" 的条目不会归入新分类。
- 本机 `python3 -m unittest test_classify`:29 个用例全部通过。
- 红证明：换成 HEAD 版的 classify.py 后，只有这个新用例失败。

**本地核对**:用 b31n59 的 s42a.jsonl 跑新的 classify,order-by-and-having 有 24 条归入 `known:order-by-over-having-aggregate`,join-resolution 有 3 条归入 `known:self-join-unaliased`,其余条目的分类不变。

**文档**:en/zh/ja 三份各新增一条已知差异 "`ORDER BY` on top of `HAVING` that refers to a column under an aggregate",放在 "Window functions over aggregates ..." 之前;其余已知差异没有改动。

**open-native.md**:末尾加了一行注记，说明 `tool:nondeterministic-limit` 的 kind 文本会在多轮之间变化，但 category 不受影响。

**预计变化的 expected 条目(只在 s42a)**:

| 条目 | 原分类 | 新分类 |
|---|---|---|
| join-resolution-edge-cases 10、11、12 | open:P1 | known:self-join-unaliased |
| order-by-and-having 110-121、134-145(24 条) | open:P1 | known:order-by-over-having-aggregate |

- 这 24 条里，有 8 条(114 115 120 121 138 139 144 145)是 N59 时才从 known:error-class 变成 open:P1 的，另外 16 条在 N59 之前就是 open:P1。所以与协调者说的"11 条"相比，实际是 27 条。
- s35、s35a、s42 的 expected 里没有这两个文件的条目，不会变化。
