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

## 原生缺陷成本收益(审计代理,2026-12-21;只读，集群 b31n59 + 本地 Spark 4.2.0 实测)

**实测环境**
- 集群：临时库 b31tmp_cb,用完已 force 删除，复查为空。
- 本地 Spark 4.2:脚本在 `scratchpad/b31/cb_*.sql`。
- 默认方言和 Spark 方言的结果相同;下面的 SR 结果，没有特别说明的都是默认方言。
- 数据:
  - t(k,a,b) = (1,30,200)、(2,20,100)、(3,10,300);u(k,c) = (1,9)、(2,8)、(3,7);
  - x/y/z 与 exists-in-join-condition 相同;
  - w(c1,c2) = (1,10)、(1,20)、(2,5)、(3,7)、(3,7);
  - w2(y,name,z) = (1,ming,10)、(1,ming,20)、(2,ming,5)、(3,ming,7)×2、(2,x,100)。

### A. native-order-by-duplicate-output-names

**① 问题**:输出里有一个不带限定的 SlotRef(如 `k`),同时还有来源不同的同名输出项(别名 `k`,或另一张表的 `k`)。这时只要带 ORDER BY,不管按什么排序都会报 `Column 'k' is ambiguous`。

**② 实测**

| 例 | 语句 | SR | Spark 4.2 |
|---|---|---|---|
| A1 | `select a as k, k from t order by 2` | ambiguous | (30,1)(20,2)(10,3) |
| A2 | `select a as k, k from t order by a` | ambiguous(Spark 方言同样) | (10,3)(20,2)(30,1) |
| A3 | `select t.a as k, u.c as k, k from t join u using (k) order by t.k` | ambiguous | (30,9,1)(20,8,2)(10,7,3) |
| 对照 | A1 去掉 ORDER BY | 3 行，正常 | — |
| 对照 | `select t.k, u.k from t join u on t.k=u.k order by 1` | 正常(两项都带限定，不触发) | — |

**与 enable_strict_order_by 的关系**
- 集群默认值为 true。这时 `SelectAnalyzer#removeDuplicateField` 按"名字 + 原始表达式"去重，同名但来源不同的字段都留在 ORDER BY 作用域的第一层，于是报错。
- 设为 false 时按名字去重，只保留第一个，所以不报错。实测 `order by 2`、`order by a`、`order by 1`、`order by 1 desc` 的结果都正确(例如 `order by 1` 得到 (10,3)(20,2)(30,1))。
- 所以 false 是一个可用的绕开办法，但它会改变 strict 模式下其他场景的歧义检查，不能当作修复。

**③ 根因**
- `QueryTransformer#projectForOrder` 为每个 SlotRef 输出项调用 `ExpressionMapping#put(expression, col)`,这个方法内部会按名字在 ORDER BY 作用域里重新解析一次(`scope.tryResolveField`)。
- 不带限定的 `k` 在第一层命中多个同名字段，于是 `Scope#resolveField` 抛出歧义。
- 问题出在"用名字重新解析一个已经知道是第几个输出项的表达式"。

**④ 修复方案**
- 在 projectForOrder 里，对 SlotRef 输出项不再按名字解析，改为按下标登记：输出字段是同一个对象，可以用 `orderScope.getRelationFields().indexOf(selectRelation 输出字段[i])` 直接找到对应位置;被去重掉的(找不到的)不写 fieldMappings,只写 expressionToColumns。
- 需要在 ExpressionMapping 加一个按下标登记的方法。
- 改动量:2 个文件(QueryTransformer、ExpressionMapping),约 20-30 行，外加计划测试。
- 影响面：所有方言都受影响，只把"原来报错"变成"正常运行"，不改变原来能跑的查询的映射。
- 风险：低到中。需要用现有 ORDER BY 计划测试(OrderByTest、SelectStmtTest 等)回归，重点是别名与源列同名的场景。

**⑤ 收益**
- 真实场景：自连接或 USING 连接后同时输出合并列和各侧列再排序;`select expr as c, c` 这类别名与列同名再排序。BI 生成的 SQL 别名一般唯一，少见;TPC-DS 99 条里没有这种写法(输出列都不重名)。
- 回放:s42a 里单独属于 A 的条目很少，A 往往与 B 同时出现(见 B)。
- 但它是默认方言下的纯缺陷:MySQL 能跑 `select a as k, k from t order by a`。

**⑥ 建议**:做。改动小，原生和 Spark 方言都受益;建议和 B 一起排期，但作为独立的提交和 PR。

### B. order-by-ambiguous-output-fallback

**① 问题**:ORDER BY 的名字在输出层(select 列表)有歧义时,Spark 回落到 FROM 层去解析,SR 直接报 ambiguous。

**② 实测**

| 例 | 语句 | SR | Spark 4.2 |
|---|---|---|---|
| B1 | `select a as k, b as k from t order by k` | ambiguous(Spark 方言同样) | (30,200)(20,100)(10,300),按 t.k 排序 |
| B3 | `select t.k, u.k from t join u using (k) order by k` | ambiguous | (1,1)(2,2)(3,3),按合并列 k |
| B4 | `select a as k, k from t order by k` | ambiguous | (30,1)(20,2)(10,3),按 t.k |
| 反例 | `select t.k, u.k from t join u on t.k=u.k order by k` | ambiguous | `UNRESOLVED_COLUMN.WITH_SUGGESTION`,FROM 层也有歧义 |

**③ 根因**
- `SelectAnalyzer#analyzeOrderBy` → `Scope#resolveField`:第一层(输出层)命中多个字段就直接抛错，不会去父层(FROM 层)找。
- SR 的这种行为和 MySQL 一致:MySQL 也报 "Column 'k' in order clause is ambiguous"。

**与 A 的关系**:触发点不同(B 在分析期解析 ORDER BY 表达式,A 在转换期登记输出项)。B4 这一类(既有别名 k 又有列 k)两个点都会碰到，要两处都改才能跑通;B1、B3 只需要改 B。可以合在一个需求里做，但分成两个提交:A 是原生缺陷，所有方言都修;B 是 Spark 语义，必须按方言开关。

**④ 修复方案**
- 给 Scope 加一个"第一层有歧义时退到父层"的选项，只在 `computeAndAssignOrderScope` 构造 ORDER BY 作用域时，并且语句是 Spark 方言(SparkSemantics)时打开;父层同样有歧义时，照常报错。
- HAVING 是否也要同样回落，需要对照 Spark 的 name-precedence 测试逐条确认，第一版只做 ORDER BY。
- 改动量:2-3 个文件(Scope、SelectAnalyzer,可能加方言钩子),约 30-50 行，外加测试。
- 影响面：只影响 Spark 方言，默认方言保持报错(与 MySQL 一致)。
- 风险：中。Spark 的名字优先级规则很细，回放文件 name-precedence-in-order-by-and-having-with-conflicting-attributes 有 40 多条，其中一部分 Spark 自己也报 AMBIGUOUS。改完要用这个文件逐条回归，防止有的条目从"两边都报错"变成"SR 能跑而 Spark 报错"。

**⑤ 收益**
- 回放:s42a 里 SR 报 ambiguous 而 Spark 返回行的条目，与 A/B 相关的有：
  - name-precedence 8、11、12、14、15(open:P2 3 条，unsupported 2 条);
  - order-by 13、having-and-order-by-recursive-type-name-resolution 26、28(known:duplicate-column-name);
  - group-by-alias 28(open:P2,还涉及 GROUP BY/HAVING,不一定能修好)。
  - 预计 7-9 条转为 match。
- name-precedence 38/39 是另一个原因：输出名来自字面量 `'col1'` 而不是别名，这次不处理。
- 真实场景：少见，主要是迁移过来的 Spark SQL 里"别名与源列同名 + 按该名排序"的写法。

**⑥ 建议**:推迟。放到 A 之后，作为 Spark 名字优先级的专项来做;如果暂时不做，在文档已知差异里补一条。

### C. ScalarApply2AnalyticRule 丢掉相关标量子查询的 HAVING(已确认，会返回错误结果)

**① 问题**:规则把相关标量子查询改写成窗口函数时没有检查 `apply.getPredicate()`(即子查询的 HAVING),HAVING 被丢掉，结果多出行。

**② 实测**

| 例 | 语句 | SR | Spark 4.2 |
|---|---|---|---|
| C-R2 | `SELECT w.c1, w2.z FROM w, w2 WHERE w.c1 = w2.y AND w2.name = 'ming' AND w2.z >= (SELECT avg(w2.z) FROM w2 WHERE w2.y = w.c1 AND w2.name = 'ming' HAVING count(*) > 1) ORDER BY 1, 2` | (1,20)(1,20)**(2,5)**(3,7)×4 | (1,20)(1,20)(3,7)×4 |
| C-R3 | 同上，子查询改为 `max(w2.z) ... HAVING min(w2.z) > 6` | 同样多出 (2,5) | 没有 (2,5) |
| 对照 | 单表形式 `w2.z >= (SELECT avg(x.z) FROM w2 x WHERE x.y = w2.y HAVING count(*) > 1)` | 结果正确 | — |

- C-R2 的 EXPLAIN 里可以看到 `ANALYTIC avg(5: z) partition by 1: c1`,没有 having。
- 对照的单表形式走 INNER JOIN 加 `having: count > 1`,规则没有触发，所以结果正确。

**③ 根因**
- `ScalarApply2AnalyticRule`:check 和 `Transformer#checkPredicate` 只比较了外层 Filter 与子查询的关联/非关联谓词，没有看 apply 上的 HAVING 谓词。HAVING 是在 `PushDownApplyFilterRule` 里从聚合之上搬到 apply.predicate 的。
- origin/main 上同样有这个问题，是上游缺陷。

**④ 修复方案**
- 在 check(或 Transformer#transform 的开头)加 `if (applyOp.getPredicate() != null) return false;`。带 HAVING 的子查询不再改写成窗口函数，走常规的解相关路径(结果正确，P31-92 已经处理了 count 的情形)。
- 改动量:1 个文件，约 3 行，外加 1 个计划测试(断言带 HAVING 时计划里没有 ANALYTIC)和一个 test/sql 用例(C-R2)。
- 影响面：只影响带 HAVING 的子查询，这种情况下少了一个优化。不带 HAVING 的(包括 TPC-DS q1、q30、q81 那种 `> (select avg(...)*1.2 ...)`)计划不变。
- 风险：很低。

**⑤ 收益**:这是一个返回错误结果的缺陷(不报错，静默多出行)。触发条件比较苛刻(外层是同表连接，子查询谓词与外层一致，并且带 HAVING),回放里没有命中的条目;但一旦命中，就是静默的错误结果。

**⑥ 建议**:做。改动最小，修的是错误结果，可以和 P31-89..93 一样单独提上游 PR。

### D. 原生 RIGHT SEMI/ANTI 与 LEFT SEMI/ANTI 的 ON 子查询(根因已定位，范围比原来登记的大)

**① 问题**:semi/anti 连接的 ON 里有相关子查询，并且它引用的是右侧的列时，规划报错。LEFT SEMI/ANTI 引用右侧、RIGHT SEMI/ANTI 引用右侧都会出错;不相关的子查询没问题。

**② 实测**

| 例 | 语句 | SR | Spark 4.2 |
|---|---|---|---|
| D1 | `x RIGHT ANTI JOIN y ON x1=y1 AND EXISTS (... z2 = y2)` | `Index 3 out of bounds for length 2` | 无此连接;等价写法 `y LEFT ANTI JOIN x ...`,SR 与 Spark 都是 (0,2)(1,4)(4,11) |
| D2 | `x RIGHT ANTI JOIN y ON ... AND y2 IN (SELECT z1 ... z2 = y2)` | 同上 Index 错误 | — |
| D3 | `x RIGHT SEMI JOIN y ON ... AND EXISTS (... z2 = y2)` | 同上 Index 错误 | — |
| D4 | RIGHT SEMI,不相关的 `y2 IN (SELECT z1 FROM z)` | 正常，结果 (1,4) | — |
| D7 | `x LEFT SEMI JOIN y ON x1=y1 AND EXISTS (... z2 = y2)` | Index 错误 | 空集 |
| D8 | `x LEFT ANTI JOIN y ON ... AND y2 IN (SELECT z1 ... z2 = y2)` | Index 错误 | (1,1)(2,1)(3,4) |
| D7b | D7 改为 NOT EXISTS | `Unknown error` | (1,1) |
| D5/D6 | RIGHT SEMI/ANTI 的子查询引用左侧 x2 | 分析期报 `x.x2 cannot be resolved` | — |

- D5/D6 是另一个问题。

**能否从 Spark 方言触达**
- RIGHT SEMI/ANTI 不能:Spark 语法里没有这两种连接，`SparkRelationBuilder` 只会产生 LEFT SEMI/ANTI,方言改写也不会生成它们(只有 joinAllowsHint 里比较了这两个枚举值)。
- LEFT SEMI/ANTI 引用右侧(D7、D8、D7b)可以触达，正是 P31-8 现在保留拒绝的那 8 条回放:exists-in-join-condition 21、22、25、26,in-subquery-in-join-condition 17、18、21、22。

**③ 根因**
- `RelationTransformer#isJoinLeftRelatedSubquery`:`node.getRelationFields().getAllFields().get(correlatedFieldId.getFieldIndex())`。
- 关联字段的下标是按 ON 作用域(左右两侧拼接)算的，而 semi/anti 连接的 `node.getRelationFields()` 只有一侧(长度 2),右侧字段的下标是 2、3,于是越界。
- 引用左侧时下标落在前面，碰巧不出错。
- 判断属于哪一侧用的是 `getResolveTableName()` 的别名相等，左侧是嵌套连接时也会命中那个 Preconditions。
- NOT EXISTS 报的是 "Unknown error",应该是同一路径的另一种表现，需要看 FE 栈才能确认，我这里拿不到 FE 日志。

**④ 修复方案**
- 改用 `node.getLeft().getRelationFields().joinWith(node.getRight().getRelationFields())` 取字段，并用"下标是否小于左侧长度"判断属于哪一侧，替换掉按别名的比较。
- 改动量:1 个文件，约 10-15 行。另外:
  - NOT EXISTS 那条要再排查(预计 +10-30 行);
  - D5/D6 是分析期的作用域问题，另算。
- 测试：计划测试覆盖 D1/D2/D3/D7/D8(加 D7b 如果能修好),test/sql 对照 Spark 的结果。
- 语义核对:
  - LEFT SEMI/ANTI 引用右侧时，先用子查询过滤右侧再做 semi/anti,结果等价;
  - RIGHT SEMI 引用右侧同理;
  - RIGHT ANTI 引用右侧(右侧是保留侧)走 P31-90 的布尔路径。
- 影响面：所有方言;原来报错的查询变成可以运行，原来能跑的引用左侧的情形，下标不变。
- 风险：低到中。修好之后，可以撤掉 P31-8 剩下的拒绝(方言侧)。

**⑤ 收益**
- Spark 方言里有 8 条回放(s42a)从 unsupported 变为 match(预计;D7 的空集已与 Spark 对上，D7b 取决于 NOT EXISTS 那条能否修好)。
- 默认方言里 RIGHT SEMI/ANTI 带相关子查询的写法也能运行。
- 真实场景：semi/anti 连接的 ON 里放相关子查询，很少见;TPC-DS 里没有。

**⑥ 建议**:推迟到下一轮原生修复，排在 C、A 之后。下标修复小而安全，可以先做;NOT EXISTS 那条需要先拿到 FE 栈再定。

## 项 D(C 修复):ScalarApply2AnalyticRule 丢失相关标量子查询的 HAVING(P31-94;审计代理,2026-12-21,基于 5f8d9d11d46)

### 修复

**位置**:`fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rule/transformation/ScalarApply2AnalyticRule.java` 的 `check`(+4/-1)。
- 原条件 `applyOp.isScalar() && !containsCorrelationSubquery(apply)` 加上 `applyOp.getPredicate() == null`。
- 依据：`apply.getPredicate()` 只会来自 `PushDownApplyFilterRule` 搬上来的、聚合之上的非关联过滤，也就是 HAVING(以及派生表里的等价写法)。子查询 WHERE 里的非关联谓词在聚合之下，由 `PushDownApplyAggFilterRule` 处理，不会进入 apply.predicate。所以这个条件只会关掉带 HAVING 的子查询的窗口改写;不带 HAVING 的子查询(包括 TPC-DS q1/q30/q81 的 `> (select avg(...)*1.2 ...)`)条件不变，计划不变。
- 关掉改写后，子查询走正常的解相关路径(ScalarApply2JoinRule):HAVING 作为连接条件或聚合的 having 保留下来;值为 count 的情形由 P31-92 处理。
- 代码和测试都不引用 Spark 方言;origin/main 有同样的缺陷，可以单独摘取为上游 PR。

### 测试

**计划测试** `fe/fe-core/src/test/java/com/starrocks/sql/plan/ScalarApply2AnalyticHavingTest.java`(新,48 行，写法参照 SubqueryTest#testSubqueryElimination 的形状)
- `subqueryWithHavingKeepsTheHaving`:两条带 HAVING 的子查询(`having count(*) > 1`、`having min(v6) > 6`),断言计划里没有 ANALYTIC,并且出现 HAVING 条件(`: count > 1` / `: min > 6`)。
  - 绿：修复后。
  - 红:P31-94 撤掉后改写为 ANALYTIC,`assertNotContains` 失败。
- `subqueryWithoutHavingIsStillAWindow`:同一形状但不带 HAVING,断言仍然是 ANALYTIC 加 `max(6: v6)` 加 `partition by: 1: v1`(槽位编号取自 SubqueryTest 现有断言)。修复前后都应绿，防止误伤这个优化。
- 未在 SR 验证：带 HAVING 时，条件在计划里显示为聚合的 `having:` 还是 `other join predicates:`,我没有在 FE 单测环境里核对;断言只要求出现 `: count > 1` / `: min > 6`,两种形态都能匹配。请实施会话核对，失败时贴计划原文。

**test/sql** `test/sql/test_spark_b31_native_scalar_having_analytic/T/test_spark_b31_native_scalar_having_analytic`(新，默认方言;表为 sha_w、sha_w2,在 harness 的临时库里;R 留给实施会话录制)
- C1:`avg ... HAVING count(*) > 1`;C2:`max ... HAVING min(z) > 6`;C4:不带 HAVING 的对照，仍走窗口改写。
- 期望行(本地 Spark 4.2.0 今天重跑确认):

| 条目 | Spark 4.2.0 |
|---|---|
| C1 | (1,20)(1,20)(3,7)(3,7)(3,7)(3,7) |
| C2 | (1,20)(1,20)(3,7)(3,7)(3,7)(3,7) |
| C4 | (1,20)(1,20)(2,5)(3,7)(3,7)(3,7)(3,7) |

- 修复前在集群 b31n59 上的实测(临时库 b31tmp_sha,已 force 删除，复查为空):
  - C1、C2 都多出 (2,5)(缺陷);
  - C4 与 Spark 一致,EXPLAIN 里有 `7:ANALYTIC`。
- 修复后 C1、C2 预期少掉 (2,5)。没有在修复后的 SR 上跑过，请实施会话部署 b31n63 后手工跑 T 核对。

### 撤改项
- P31-94(`toggle-fixes-p31.py`,新增路径常量 `SCALARAPPLYANALYTIC`):off 时条件回到 `applyOp.isScalar()`,只去掉 HAVING 判断;off 状态能编译。
- 自查：整体 off→on、P31-94 单项 off→on 之后,fe 源码 sha 都回到 `f6a2c1895b9c5139`。
- checkstyle 无违规。

### 记录
- `b31/open-native.md` 新增 Q-E 行(已修,P31-94)。
- `Spark_sql_dialect.md` 不改(这是默认方言的缺陷)。

### 回放:预计没有变化
- 我在 b31n59 回放的四种模式里检索了"WHERE 比较的右边是带 HAVING 的标量子查询"的语句，只有 scalar-subquery-predicate 18、19(s35 和 s42a 各 2 条)。
- 这两条子查询带 `GROUP BY t2c`,外层只有 t1,还在 OR 之下，所以窗口改写的前提(外层表集合与子查询表集合相同、没有分组键)不成立，改写本来就不会发生。它们现在报 `Not support the subquery!`(unsupported:docs-unsupported),原因与本次修复无关。
- 因此 replay-check-all 预期没有变化。

### 改动文件与行数(port41 工作树，未提交)

| 类别 | 文件 | 行数 |
|---|---|---|
| 原生修复 | `fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rule/transformation/ScalarApply2AnalyticRule.java` | +4/-1 |
| 原生测试 | `fe/fe-core/src/test/java/com/starrocks/sql/plan/ScalarApply2AnalyticHavingTest.java` | 新,48 行 |
| 原生测试 | `test/sql/test_spark_b31_native_scalar_having_analytic/T/test_spark_b31_native_scalar_having_analytic` | 新 |
| 记录 | `handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/plan-audit/toggle-fixes-p31.py` | +9 |
| 记录 | `handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/b31/open-native.md` | +1 |
| 记录 | 本文件 | 本节 |

### N63 步骤草稿
1. `cycle.sh sync`。
2. `cycle.sh fe-ut "ScalarApply2AnalyticHavingTest,SubqueryTest,ScalarSubqueryCountHavingTest,SubqueryInSetOperationTest,WindowTest"`,外加 N24 的类列表;tag 为 b31n63。
3. checkstyle(改动和新增的两个 Java 文件)。
4. `cycle.sh revert ScalarApply2AnalyticHavingTest P31-94` → 应为 REVERT OK。
5. build b31n63 → deploy → 核对制品和 FE 启动时间。
6. 手工在临时库跑 T 目录里的三条，核对 C1、C2 不再有 (2,5),C4 仍有 (2,5) 且 EXPLAIN 仍有 ANALYTIC;临时库用完 drop database ... force。
7. `cycle.sh sql-record sql/test_spark_b31_native_scalar_having_analytic`。
8. harness 跑四组。
9. replay-check-all,预期没有变化。
10. 提交(不 push),拆成两个:
    - `[BugFix] Keep the HAVING of a correlated scalar subquery out of the window rewrite`:ScalarApply2AnalyticRule.java、ScalarApply2AnalyticHavingTest.java、test/sql 新目录(含 R);
    - `[Tool] ...`:toggle-fixes-p31.py、open-native.md、本报告。

## 项 E(A 修复,P31-95,2026-12-21,基于 d83fd0444df,未编译未提交)

### 改动

| 文件 | 行数 | 内容 |
|---|---|---|
| `fe/fe-core/src/main/java/com/starrocks/sql/optimizer/transformer/QueryTransformer.java` | +15 -1 | `projectForOrder`:输出项是不带 struct 的 `SlotRef`,且在 ORDER BY 作用域第一层(输出)按名字匹配到多个字段时(原先 `put` 在这里必抛 `is ambiguous`),改为按该项自己的输出字段下标登记;找不到下标(被 `removeDuplicateField` 去重掉)只写 `expressionToColumns`。循环结束后把这些项重新写回 `expressionToColumns`,防止后面同名别名的 `new SlotRef(null, k)` 键把它覆盖(`SELECT k, a AS k ... ORDER BY 1` 会被错排成按 a) |
| `fe/fe-core/src/main/java/com/starrocks/sql/optimizer/transformer/ExpressionMapping.java` | +11 | 新增 `put(Expr, int fieldIndex, ColumnRefOperator)`:按下标登记,负下标只写 `expressionToColumns` |
| `fe/fe-core/src/test/java/com/starrocks/sql/plan/OrderByDuplicateOutputNamesTest.java` | 新增 | A1 `select v2 as v1, v1 from t0 order by 2`、A2 `order by v3`(源列)、A4 `select v1, v2 as v1 ... order by 1 desc`、A3 USING 三个同名输出 `order by 3`:断言 OUTPUT EXPRS 与 SORT 的 order by 列;strict=false 计划与 strict=true 相同;回归:`select v2 as v1, v3 ... order by v1`、`select v1, v2 as v3 ... order by v3` 排序键为别名源列 v2 |
| `test/sql/test_spark_b31_native_order_by_duplicate_output/T/...` | 新增 | 默认方言 A1–A6 + strict=false 下 A1/A2,建表数据 t(k,a,b)、u(k,c) |
| `test/sql/test_spark_b31_native_order_by_duplicate_output_spark/T/...` | 新增 | Spark 方言 A1/A2/A3(`values` 写法)+ B 对照两条(修后仍报 ambiguous,R 录错误) |
| `P/plan-audit/toggle-fixes-p31.py` | P31-95 | 撤改:条件末尾加 `&& false`;off→on 后 fe diff sha 与原值一致(自检两次 SAME) |
| `P/b31/open-native.md` | 1 行 | Q-F(A,已修,P31-95) |

文档:`Spark_sql_dialect.md` 的"Duplicate column names that Spark 4.2 still resolves"条目举例都是 `ORDER BY col1` 按名字歧义(B),A 修复后仍成立,不动。

checkstyle 三个 Java 文件通过。新测试未运行(不编译);撤改 P31-95 后修复路径整段不走,A1/A2/A3/A4 回到原来的 `is ambiguous`,预期 `duplicateOutputNamesAreSorted` 与 `planIsTheSameWithoutStrictOrderBy` 红(推断,待 N64 实跑 REVERT OK 确认)。

### 实测

- SR 当前集群(未修,临时库 `b31tmp_obd`、`b31tmp_ob`、`b31tmp_ob4` 已 drop,`show databases like 'b31tmp%'` 为空):两个 T 目录里 A1–A6、Spark 方言 A1–A3 与 B 两条全部 `Column 'k' is ambiguous`;strict=false 下 A1 (30,1)(20,2)(10,3)、A2 (10,3)(20,2)(30,1);strict=false 下 `select k, a as k ... order by 1 desc` (3,10)(2,20)(1,30)、`order by b` (2,20)(1,30)(3,10)、`order by 2 desc` (1,30)(2,20)(3,10),均正确。`select t.a as k from t order by t.k` 默认与 Spark 方言都按 t.k 排(10,20,30)。
- Spark 4.2.0(本地今天重跑):A1 (30,1)(20,2)(10,3);A2 (10,3)(20,2)(30,1);A3 (30,9,1)(20,8,2)(10,7,3);A4 (3,10)(2,20)(1,30);A5 (20,2)(30,1)(10,3);A6 (10,3)(20,2)(30,1);B `select a as k, b as k ... order by k` (30,200)(20,100)(10,300),`select a as k, k ... order by k` (30,1)(20,2)(10,3)。已写进 T 注释。
- 修复后的行为未在 SR 验证(不编译不部署),待 N64。

### 风险

1. 修复分支只在原先必抛错的条件下进入(同一个 `resolveFields(slot).size() > 1` 判断,`tryResolveField` 正是在这个条件下抛错),所以原先能跑的语句(strict 与非 strict)走的仍是原来的 `put`,映射不变;唯一的全局变化是循环后的重新写回,它只写本次走了修复分支的项,对原先能跑的语句是空操作。
2. 按下标登记依赖"输出作用域字段下标 = 输出表达式下标"(`SelectAnalyzer` 里 `outputExprInOrderByScope` 存的是 `outputFields.size()-1`,`SelectRelation` 的 relation fields 即 output scope),在 ORDER BY 作用域里用 `indexOf(field)` 找位置;被去重掉时 `indexOf` 为 -1,只写 `expressionToColumns`。聚合路径(`withAggregation`)同一套逻辑,有 GROUP BY 的同名输出(`select v2 as v1, v1 from t0 group by v1, v2 order by 2`)未写单测,未在 SR 验证。
3. `expressionToColumns` 以 `SlotRef` 的 equals(表名 + 列名,忽略大小写)为键:A4 型(列在前、同名别名在后)若不重新写回,`ORDER BY 1` 会被错排为按别名源列,这是本次加重新写回的原因,单测 A4 覆盖;大小写不同的同名(`select K, a as k`)同一路径,未在 SR 验证。
4. DISTINCT + ORDER BY(`select distinct a as k, k from t order by 2`)、窗口函数输出同名、UNION 分支内、CTE/视图内的同名输出 + ORDER BY:同一代码路径,未写单测,未在 SR 验证;N64 手工补跑这几条(见步骤 5)。
5. `ORDER BY k` 按名字在输出里本身有歧义(B)仍报错,不在本次范围。

可能受影响、N64 要跑的 fe-ut 类:`OrderByTest`、`SelectStmtTest`、`SubqueryTest`、`WindowTest`、`AggregateTest`、`DistinctAggTest`、`SetTest`(UNION + ORDER BY)、`WithTest`/`CTEPlanTest`、`ViewPlanTest`、`ExpressionTest`、`JoinTest`、`AnalyzeSingleTest`、`AnalyzeJoinTest`、`AnalyzeOrderByTest`(若存在)、`JoinUsingQualifiedNameTest`、`ScalarApply2AnalyticHavingTest`,外加 N24 类列表全量。

### 回放预期

b31n63 无回放目录,用最近的 `b31/replay-b31n59` 检索(四组里只有 s42a 有命中):SR 报 `is ambiguous`、Spark 返回行、带 ORDER BY 的 11 条:

| 条目 | 语句要点 | A 单独能否转 match |
|---|---|---|
| group-by-alias 28 | `SELECT 1 AS a, 2 AS a ... ORDER BY a` | 否,ORDER BY 名字歧义(B,分析阶段) |
| having-and-order-by-recursive-type-name-resolution 26、28 | `SELECT array(..) AS col1, col1 ... ORDER BY col1[0]` | 否,`col1` 在 ORDER BY 作用域分析时即歧义(B) |
| name-precedence-in-order-by-and-having-with-conflicting-attributes 8、11、12、14、15 | 输出两个 col1,`ORDER BY col1` | 否(B) |
| 同上 38、39 | 子查询输出两个 col1,外层 `ORDER BY col1` | 否,来源作用域歧义 |
| order-by 13 | `SELECT 1 AS col1, col1 ... ORDER BY col1` | 否(B) |

结论:A 单独修复预计回放无条目变化;s35/s35a/s42 不受影响。若 N64 回放出现任何变化都属预期外,需逐条报回。

### N64 步骤草稿

1. sync 到 port41 当前改动(基于 d83fd0444df)。
2. fe-ut:`OrderByDuplicateOutputNamesTest` + 上面"可能受影响"的类 + N24 类列表全量;全绿后 tag b31n64。
3. checkstyle(三个 Java 文件)。
4. `toggle-fixes-p31.py off P31-95` → 跑 `OrderByDuplicateOutputNamesTest` 须红 → `on P31-95`,fe sha 回到原值,记 REVERT OK。
5. build b31n64 → deploy → 核对 FE 启动时间晚于制品更新。手工跑两个 T 目录(临时库用完 drop 并复查 `show databases like 'b31tmp%'`),逐条对照 T 注释里的 Spark 期望;Spark 方言目录的 B 两条应仍报 ambiguous。另手工跑风险 2–4 的补充语句(`group by` 同名、`select distinct a as k, k ... order by 2`、`select K, a as k ... order by 1`、UNION 分支内、CTE 内各一条),结果与 Spark 对照后写进报告,不入 T。
6. sql-record 两个目录录 R。
7. harness 四组 → `replay-check-all --update-expected`:按"回放预期"核对,预期无条目变化。
8. 提交拆分:①原生修复(`QueryTransformer.java`、`ExpressionMapping.java`、`OrderByDuplicateOutputNamesTest.java`、`test/sql/test_spark_b31_native_order_by_duplicate_output` 含 R);②Spark 方言 test/sql(`..._spark` 含 R)与 `open-native.md`、toggle;③记录与回放 expected。

### 项 E 修订(N64 fe-ut 失败后,2026-12-21,只读推演 + 改工作树,未编译)

N64 fe-ut:1542 个用例中只有 `OrderByDuplicateOutputNamesTest` 两个用例报 `Column 'v1' is ambiguous`,其余 1540 全绿。

**报错语句**:两个用例都在循环里第一条 A1 `select v2 as v1, v1 from t0 order by 2` 处中断(line 42 是 `duplicateOutputNamesAreSorted` 的 `getFragmentPlan`;line 53 是 `planIsTheSameWithoutStrictOrderBy` 里 strict=true 的那次调用,strict=false 那次根本没走到)。A2、A4、A3 没执行到，按下面推演会在同一处抛错。

**v1 按名字解析的全部位置**(调用顺序,`QueryTransformer#plan`):
1. 分析阶段 `SelectAnalyzer#analyzeOrderBy`:`ORDER BY 2` 直接取 `outputExpressions.get(1)`(同一个 SlotRef 实例),注释写明不再分析;`ORDER BY v3` 在 ORDER BY 作用域里解析 v3,不碰 v1。分析阶段不抛错(印证：去掉 ORDER BY 的 A4 能跑,`ORDER BY b` 也报错)。
2. `projectForOrder` 里 `ExpressionMapping#put(SlotRef v1)` → `Scope#tryResolveField` → 第一层两个 v1 → 抛错。上一版已修。
3. **`projectForOrder` 之后的 `project(builder, orderByExpressions + outputExpression)`**(`QueryTransformer` 约 152 行):新建以 ORDER BY 作用域为 scope 的 `ExpressionMapping`,对每个表达式 `outputTranslations.put(expression, col)` → 同样按名字解析 v1 → 抛错。**这是 N64 失败的位置**(推演，没有完整栈;上一版漏看了它)。
4. `sort` 后剪裁用的 `project(builder, outputExpression, limit)`(A2 `ORDER BY v3` 会走):同一方法，同 3。
5. `sort`、`computeOutputs` 用 `SqlToScalarOperatorTranslator.translate`:入口先查 `expressionMapping.get(expression)`(`expressionToColumns`),命中即返回，不进 `visitSlot`,不按名字解析。`ORDER BY 2` 的排序表达式就是输出里的那个 SlotRef 实例，键能命中。
6. DISTINCT 路径 `distinct()` 调同一个 `project()`(已覆盖);其中 Spark 方言 FLOAT/DOUBLE 规范化 `normalized.forEach(...::put)` 仍按名字解析，同名的浮点列 + DISTINCT + ORDER BY 仍会报 ambiguous(未修，未在 SR 验证)。
7. strict=false:第一层按名字去重,`resolveFields(slot)` 只有 1 个，两处都走原来的 `put`,行为不变(SR 上 strict=false 各变体结果正确，见上)。

**修订**(`QueryTransformer.java` 现为 +28 -2,`ExpressionMapping.java` +11 不变):
- 抽出 `isAmbiguousOutputColumn(Scope, Expr)`:不带 struct 的 SlotRef 且在 scope 第一层按名字匹配到多个字段。这正是 `put` → `tryResolveField` 抛错的条件。
- `projectForOrder` 改用这个判断(逻辑同上一版)。
- `project()` 里满足这个判断时只写 `expressionToColumns`,不动 `fieldMappings`。原因:`fieldMappings` 是从 subOpt 复制来的，该字段已由 `projectForOrder` 按下标登记为同一个列;`project` 对 ColumnRef 原样透传(`getOrCreateColumnRefOperator` 返回同一个列),所以登记仍然有效。
- 撤改 P31-95 改为让 `isAmbiguousOutputColumn` 恒 false(`&& false`),两处修复一起撤掉;off→on 后 fe sha 回到原值(SAME),checkstyle 通过。

**改动量与风险**:仍是"只在原先必抛错的条件下改走另一条分支"。`project()` 被大量路径调用，但这个条件在其它作用域里成立时原先同样必抛错，所以对原先能跑的语句没有影响。N64 的 1540 个现有用例全绿，支持"projectForOrder 部分不影响现有路径"。修复不需要让 ORDER BY 项的翻译改走字段下标(第 5 点已靠 `expressionToColumns` 命中);改动量小，值得继续。

**仍是推演、未在 SR 验证的**:
- 第 3 点即 N64 的抛错位置(没有完整 Java 栈);
- 修订后 A1–A6、A3 USING、Spark 方言 A1–A3 能出计划且结果正确;
- 没有第 3/4 点之外的按名字解析点(若 N65 仍报 ambiguous,请贴完整栈);
- 第 6 点 DISTINCT + Spark 浮点规范化的剩余缺口;
- 聚合路径、大小写不同的同名、UNION/CTE/视图内的同名输出。

### N65 续做步骤

1. sync 工作树(含本修订)。
2. 先单跑 `OrderByDuplicateOutputNamesTest`;若仍红，贴完整 Java 栈后停下回报。
3. fe-ut:同 N64 的类列表(新类 + 受影响类 + N24 全量)。全绿后 tag b31n64。
4. 之后沿用 N64 第 3–8 步:checkstyle → revert P31-95 新测试须红(REVERT OK)→ build b31n64 → deploy 并核对 FE 启动时间 → 手工跑两个 T 目录与补充语句(临时库 drop)→ sql-record → harness 四组 + `replay-check-all --update-expected`(预期无变化)→ 三份提交。

## 项 F(B/D 重估,审计代理,2026-12-21;只读，基于 HEAD dda2d602360 / 构建 b31n64)

数据源:`tools/spark-compat/sqltest/expected/{s35,s35a,s42,s42a}.tsv`(HEAD 版本)。查询原文取自 `b31/replay-b31n59/*.jsonl.gz`。实测环境为当前集群(临时库 `b31tmp_d` 已 drop,`show databases like 'b31tmp%'` 为空)和本地 Spark 3.5、4.2。

### B:Spark 方言 ORDER BY 输出层同名歧义回落到 FROM 层

**1) 当前仍受影响的条目**

s35、s35a、s42 三组都没有这几个文件(0 条)。全部命中在 s42a,与 A 落地前相同,A 没有改变任何一条。

s42a 里"SR 报 ambiguous、Spark 返回行"的条目共 25 条，按成因分组:

| 成因 | 条目 | 当前分类 |
|---|---|---|
| **B:ORDER BY 名字在输出层有多个，Spark 回落 FROM** | name-precedence 8、11、14 | open:P2 |
| 同上(GROUP BY ALL) | name-precedence 12、15 | unsupported:docs-unsupported |
| 同上 | order-by 13;having-and-order-by-recursive 26、28 | known:duplicate-column-name |
| 同上(GROUP BY/HAVING 在 SR 已能回落，只差 ORDER BY) | group-by-alias 28 | open:P2 |
| B':字面量自动列名(`SELECT 'col1'`)不在 SR 的 ORDER BY/HAVING 作用域里，名字落到 FROM 层又有歧义 | name-precedence 38(open:P2)、39、40(unsupported) | 不是 B |
| HAVING 遇到 FROM 层歧义时 Spark 取输出别名 | name-precedence 19(unsupported) | 不是 B |
| GROUP BY 别名歧义 / CTE / UNION 同名列 | group-by-alias 27、cte 50、union-resolution 2(known:duplicate-column-name) | 不是 ORDER BY |
| 其它(列解析、生成器、自然连接、连接解析、cte-legacy 等) | columnresolution 42、generators 50–52、join-resolution 2–5、natural-join 32/33 | 不是 ORDER BY |

所以真正属于 B 的是 9 条(s42a):name-precedence 8、11、12、14、15,order-by 13,having-recursive 26、28,group-by-alias 28。之前说的 11 条里,38、39 实为 B'。

**2) Spark 3.5/4.2 实测与逐条判断**

两个版本结果完全一致，不需要按版本区分。数据为 `bv(col1,x)` = (3,10),(1,30),(2,20)。

| 例 | 语句 | Spark 3.5 = 4.2 | 当前 SR(Spark 方言) |
|---|---|---|---|
| B1 | `SELECT col1 AS c, 2 AS col1, 3 AS col1 ... ORDER BY col1` | 按 FROM col1 排:(1,2,3)(2,2,3)(3,2,3) | ambiguous |
| B2 | `SELECT x AS col1, col1 ... ORDER BY col1` | (30,1)(20,2)(10,3) | ambiguous |
| B4 | B1 加 `GROUP BY ALL ... DESC` | (3..)(2..)(1..) | ambiguous |
| B5 | `ORDER BY col1 + 0 DESC`(表达式里) | (10,3)(20,2)(30,1) | ambiguous |
| B8 | `SELECT col1, x AS col1 ... ORDER BY col1 DESC` | (3,10)(2,20)(1,30) | ambiguous |
| B11 | `SELECT x AS col1, x + 1 AS col1 ... ORDER BY col1` | 按 FROM col1 排:(30,31)(20,21)(10,11) | ambiguous |
| B10 | `SELECT x AS k, col1 AS k ... ORDER BY k`(FROM 没有 k) | 报 `UNRESOLVED_COLUMN` | ambiguous(修后仍报错，归 error-class) |
| B6 | group-by-alias 28 原句 | 0 行 | ambiguous(只在 ORDER BY 处报;去掉 ORDER BY 后 B6b/B6c 能跑) |
| B12 | `SELECT x AS col1, col1 ... GROUP BY x, col1 HAVING col1 > 1` | (20,2)(10,3) | **已能跑且一致**:HAVING 在 SR 已回落 FROM,不需要改 |
| B7 | `SELECT 'col1' FROM (SELECT 'a' AS col1, 'b' AS col1) ORDER BY col1` | 1 行 | ambiguous:SR 也把列名起成 col1,但未加别名的字面量不进 ORDER BY 作用域(`outputExprInOrderByScope` 只收 SlotRef 与带别名项)。这是 B',B 修不了 |

逐条判断(SR 修后的结果是推演,**未在 SR 验证**):

- 8、11、14:按 FROM col1 排序，与 Spark 一致。8 的行全相同，顺序不可观测;11、14 的顺序可观测，与 B1/B8 同型。预计转 match。
- 12、15:GROUP BY ALL 按 col1 分组,ORDER BY col1 回落到分组键，是 SR 现有的"按不在输出里的分组键排序"路径。预计转 match。
- order-by 13、having-recursive 26/28:各 1 行，回落后能出结果。array/map 的输出格式与同文件其它已 match 的条目同型。预计转 match。
- group-by-alias 28:只差 ORDER BY,GROUP BY 与 HAVING 已回落。预计转 match(Spark 为 0 行)。
- **新的 P1 风险(SR 能跑、Spark 报错)**:扫了四组里所有"两边都报错、且带 ORDER BY、SR 报 ambiguous"的条目，共 8 条，修后都仍报错:
  - name-precedence 20/21/41/42:歧义发生在 select 列表本身(`col1 AS c` 在 FROM 层就有歧义),ORDER BY 修改碰不到;
  - group-by-alias 29:FROM 层没有 a,回落失败，仍报错;
  - name-precedence 9:回落到的 col1 不是分组键，按推演仍报 "must be an aggregate expression";**这条未在 SR 验证**,是唯一的风险条目;
  - postgreSQL/select_implicit 21/34(s35、s42a):FROM 层本身有歧义，不经过 B。

  修后能跑的只有"输出层多个、FROM 层唯一"这一种形态，而 Spark 在这种形态下必定回落、能跑，所以按规则不会产生 SR 能跑而 Spark 报错的情形。

**3) 修订后的最小方案(只限 Spark 方言)**

- `Scope` 加一个标志，例如 `fallBackToParentOnAmbiguity`:在 `resolveField` 里，第一层匹配到多个且 parent 能唯一解析时，返回 parent 的结果;parent 也解析不了，仍抛原来的 ambiguous。约 +10 行。
- `SelectAnalyzer#computeAndAssignOrderScope`:只在 Spark 方言、非 DISTINCT 分支给 orderScope 设这个标志。约 +5 行。
  - DISTINCT 不设：回落到 FROM 列后,DISTINCT 要求 ORDER BY 项在输出里，行为未核实，先保持报错。
- HAVING 不改:SR 已回落(B12 实测一致)。
- 转换期不受影响:`projectForOrder` 和 `project` 的 A 路径用的是 `RelationFields#resolveFields`,不经过 Scope 的回落;`visitSlot` 用 Scope 解析时，回落得到 FROM 层下标，`fieldMappings` 的来源部分已由 `projectForOrder` 填好(非聚合);聚合时走 `orderSourceExpressions`。
- 不改字段布局、不动作用域内容，所以不改变任何原先能跑的语句(回落只在原先必抛错处发生)。默认方言不变。
- 方言侧配套:
  - `classify.py` 的 `KNOWN_AMBIGUOUS_DUPLICATES` 去掉 order-by 13、having-recursive 26/28;
  - name-precedence 12/15 的 docs-unsupported 键随之失效;
  - `Spark_sql_dialect.md` 的 "Duplicate column names that Spark 4.2 still resolves" 去掉 ORDER BY 那个例子(en/zh/ja),保留 GROUP BY 与 CTE 两例。
- 测试：计划或分析测试覆盖 B1/B2/B5/B8/B11/B4,再加 B10(仍报错)与默认方言对照(仍报错);test/sql 新目录(Spark 方言)。
- 改动量：主代码约 15–20 行(2 个文件)+ 测试 + 文档 3 语言 + classify。
- 风险：低。主要是 `Scope` 被转换期复用(`visitSlot`),但回落只在原先抛错时触发;name-precedence 9 一条待 SR 核实。

**4) 结论**:转 match 9 条(推演，未在 SR 验证),新增风险 0 条(9 号 1 条待核实),改动小，净收益为正。B'(38/39/40)与 HAVING 取别名(19)是另外的问题，不在这次范围。

### D:semi/anti 连接 ON 里引用右侧的相关子查询(`RelationTransformer#isJoinLeftRelatedSubquery`)

**1) 当前分类**:8 条都在 s42a,s35、s35a、s42 没有这两个文件:exists-in-join-condition 21、22、25、26,in-subquery-in-join-condition 17、18、21、22,全部是 unsupported:docs-unsupported(P31-8 的拒绝:`a subquery in the ON condition of LEFT SEMI/ANTI JOIN`)。同文件其它条目(右连接、全外连接引用右侧)已 match。

**2) 集群实测(默认方言，绕开 P31-8)与 "Unknown error" 的来源**

- 第一次执行 `x LEFT SEMI JOIN y ON x1 = y1 AND NOT EXISTS (... z2 = y2)`(以及 EXPLAIN、EXPLAIN VERBOSE、EXISTS、LEFT ANTI + NOT IN)都报 `Index 3 out of bounds for length 2`。
- 同一会话里再多跑几次后，**同一条语句**(包括最开始报 Index 的 EXISTS 那条和 RIGHT SEMI 那条)变成报 `Unknown error`。
- 这符合 HotSpot 的 OmitStackTraceInFastThrow:热路径上反复抛出的隐式数组越界异常，会换成一个预分配、没有 message 的实例，SR 把 null message 显示成 "Unknown error"。
- 所以 D7b(NOT EXISTS)的 "Unknown error" 就是同一个下标越界，没有另一条路径。这是从"同句先后两种报错"推出的，没有 FE 栈。
- 拿不到栈的原因:
  - 集群我只有 MySQL 协议访问，没有读 FE 日志的途径;
  - `trace logs optimizer` 只返回 `PLAN NOT AVAILABLE`(在转换期失败，优化器没开始);
  - `trace logs analyze` 语法不支持;
  - `trace times optimizer` 只显示 Transformer 阶段即结束，与转换期抛错吻合。
- 更确定的办法是写 fe-ut 计划测试(同 `SubqueryInOuterJoinOnTest` 的风格)在本地复现。首次抛出会带 message 和栈，可以直接作为修复的红测试。

**修后与 Spark 的一致性**(按修后的语义推演，未在 SR 验证)

修后 LEFT SEMI/ANTI 引用右侧时，子查询走右侧的 semi/anti apply:`useSemiAnti = !keepsRightRows`,对 LEFT SEMI/ANTI 为 true。也就是先用子查询过滤 y,再做 x 与过滤后的 y 的 semi/anti。这与 ON 谓词的语义等价;NOT IN 在 ON 里取 NULL 时行被排除，与 null-aware anti 过滤一致，且数据里没有 NULL。

| 条目 | 过滤后的 y | 修后 SR(推演) | Spark |
|---|---|---|---|
| exists 21(semi, EXISTS) | (0,2) | 空 | 空 |
| exists 22(semi, NOT EXISTS) | (1,4)(4,11) | (1,1) | (1,1) |
| exists 25(anti, EXISTS) | (0,2) | (1,1)(2,1)(3,4) | 同 |
| exists 26(anti, NOT EXISTS) | (1,4)(4,11) | (2,1)(3,4) | 同 |
| in 17(semi, IN) | 空 | 空 | 空 |
| in 18(semi, NOT IN) | 全部 | (1,1) | (1,1) |
| in 21(anti, IN) | 空 | 全部 3 行 | 同 |
| in 22(anti, NOT IN) | 全部 | (2,1)(3,4) | 同 |

8 条都能与 Spark 一致。

**3) 方案与改动量**

- `isJoinLeftRelatedSubquery`:字段改为从 `node.getLeft().getRelationFields()` 和 `node.getRight().getRelationFields()` 按下标取(关联字段下标是按 ON 作用域，即左右拼接算的)。用"下标 < 左侧字段数"判断属于哪一侧，替换按 `getResolveTableName()` 别名相等的比较和那个没有 message 的 Preconditions。
  - 1 个文件，约 10–15 行。
  - 对 inner/outer 连接,`node.getRelationFields()` 本来就是左右拼接，下标判定不变;只是左侧是嵌套连接时，原来的别名比较可能误判，改后更准。
- NOT EXISTS 的不确定部分：按上面的分析与 EXISTS 是同一处越界，预计不需要额外改动(原先估的 +10–30 行可以去掉)。若 fe-ut 复现出另一个栈，再单独评估。
- 修后可以撤掉:
  - `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkJoinConditionSubqueries.java`(140 行，整个文件);
  - 它在 `QueryAnalyzer` 里的调用;
  - `Spark_sql_dialect.md`(en/zh/ja)Unsupported 里 "A subquery in the `ON` condition of a `LEFT SEMI` or `LEFT ANTI JOIN` that refers to the right side" 一条;
  - P31-8 相关的方言测试与 test/sql 里的拒绝用例(改为结果对照)。
- 测试:
  - fe-ut 计划测试覆盖 LEFT SEMI/ANTI × EXISTS/NOT EXISTS/IN/NOT IN 引用右侧，加 RIGHT SEMI/ANTI 引用右侧(默认方言)和引用左侧的回归;
  - test/sql 默认方言与 Spark 方言各一份，期望行取 Spark。
- 风险：低。`isJoinLeftRelatedSubquery` 被所有带子查询的 ON 调用，但对 inner/outer 连接只换了判定方式(下标与别名在单表两侧时结论相同);左右两侧都被引用的情况仍按原来报 "more than one table"。

**4) 结论**:转 match 8 条(推演，未在 SR 验证),新增风险 0,改动约 15 行，另可删掉约 140 行方言拒绝代码和一条文档，净收益为正。

### 对比表

| 项 | 当前仍受影响条目 | 修后预计转 match | 新风险 | 改动量 | 建议 |
|---|---|---|---|---|---|
| B(Spark 方言 ORDER BY 输出歧义回落 FROM) | 9(s42a) | 9 | 0(name-precedence 9 待 SR 核实) | 主代码约 15–20 行(2 文件)+ 测试 + 文档 3 语言 + classify | 值得现在做 |
| D(semi/anti ON 子查询引用右侧) | 8(s42a) | 8 | 0 | 约 15 行(1 文件);可删方言拒绝约 140 行 + 1 条文档 | 值得现在做，排在 B 之前(更小、更确定、能删代码) |
| B'(字面量自动列名不进 ORDER BY/HAVING 作用域) | 3(name-precedence 38/39/40) | 未评估 | 未评估 | 未评估 | 值得但等需求;暂维持现有分类 |
| HAVING 遇 FROM 歧义取输出别名 | 1(name-precedence 19) | 未评估 | 未评估 | 未评估 | 不值得，改成文档已知差异 |

## 项 G(D 修复,P31-96,审计代理,2026-12-21;基于 dda2d602360 / b31n64,未编译、未提交)

### 改动

| 文件 | 行数 | 内容 |
|---|---|---|
| `fe/fe-core/src/main/java/com/starrocks/sql/optimizer/transformer/RelationTransformer.java` | +12 | `isJoinLeftRelatedSubquery`:关联字段属于 ON 作用域(`RelationId.of(node)`)时，按下标判断属于哪一侧(小于左侧字段数为左侧),不再从连接自身的字段(semi/anti 只有左侧)按下标取、再比别名(嵌套连接没有别名)。其它来源的关联字段(如更外层查询)仍走原逻辑，行为不变 |
| `fe/fe-core/src/test/java/com/starrocks/sql/plan/SubqueryInSemiAntiJoinOnTest.java` | 新增 | 见下 |
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkJoinConditionSubqueries.java` | -140(删除，未 `git rm`,只是工作树删除) | P31-8 的方言拒绝 |
| `fe/fe-core/src/main/java/com/starrocks/sql/analyzer/QueryAnalyzer.java` | -3 | 删掉 import 与 `SparkJoinConditionSubqueries.check(...)` 调用 |
| `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkB31Fix3Test.java` | +13 -12 | `subqueryOnTheRightSideOfASemiOrAntiJoinIsRejected` 改为 `...IsPlanned`:LEFT SEMI/ANTI × EXISTS/NOT EXISTS/相关 IN 引用右侧都能出计划;结果与 Spark 的对照交给 test/sql。原用例里"NOT EXISTS 引用左侧可以执行"那条删除(`subqueriesThatStarRocksPlansCorrectlyAreKept` 和 SubqueryInSemiAntiJoinOnTest 已覆盖引用左侧);类注释标明 P31-8 被 P31-96 取代 |
| `docs/{en,zh,ja}/sql-reference/Spark_sql_dialect.md` | 各 -1 | 删除 Unsupported 里 "A subquery in the `ON` condition of a `LEFT SEMI` or `LEFT ANTI JOIN` that refers to the right side" 一条 |
| `test/sql/test_spark_b31_native_semi_anti_on_subquery/T/...` | 新增 | 默认方言 12 条:D1、D2、D3、D3b、D7、D7b、D8、D8b,嵌套连接 N1–N4 |
| `test/sql/test_spark_b31_native_semi_anti_on_subquery_spark/T/...` | 新增 | Spark 方言，回放 8 条原句;临时视图改为 `CREATE VIEW`(方言不支持临时视图);末尾 `set sql_dialect = 'starrocks';` |
| `P/plan-audit/toggle-fixes-p31.py` | +11 -9 | 新增 P31-96(条件前加 `false &&`);删掉 P31-8 的条目和常量 `JOINSUB`,文档串里 P31-8 改为"withdrawn ... no edit"。off→on 两次自检 fe diff sha 不变(SAME) |
| `P/b31/open-native.md` | +1 | Q-G(D,已修 P31-96) |

四个改动的 Java 文件 checkstyle 通过(RelationTransformer 里已有的超长行不是本次改动带来的)。

### 新测试(测试先行;撤改 P31-96 后预期红)

`SubqueryInSemiAntiJoinOnTest` 用 `getLogicalFragmentPlan` 判断语义：找到谓词同时用到"子查询列 + 外层关联列"的那个 JOIN 节点，断言它的子树里**有**被引用那一侧的 SCAN、**没有**另一侧的 SCAN(按列名区分 t0 v1–v3、t1 v4–v6、t2 v7–v9、t3 v10–v12)。也就是子查询只接在它引用的那一侧上，不只是断言不报错。

- `subqueryOfTheRightSideOfASemiOrAntiJoin`:D7 LEFT SEMI + EXISTS、D7b LEFT SEMI + NOT EXISTS、D8 LEFT ANTI + 相关 IN、D3 RIGHT SEMI + EXISTS、D1 RIGHT ANTI + EXISTS、D2 RIGHT ANTI + 相关 IN,子查询都引用 t1(右侧)。撤改后走旧逻辑，抛 `Index 3 out of bounds`,红。
- `subqueryOfANestedJoinOnTheLeft`:`t0 JOIN t1 ... LEFT SEMI JOIN t2 ON ... AND EXISTS (... v11 = v2)`(引用嵌套左侧的 t0)、inner 连接引用 t1、LEFT SEMI 引用右侧 t2。撤改后前两条抛 `Cannot find field ... in outer scope`,第三条抛越界，红。
- `subqueryOfTheLeftSideIsUnchanged`:引用左侧的原有写法(LEFT SEMI + EXISTS 引用 t0;inner + 相关 IN 引用 t0)。撤改前后都应通过。

### 实测

- 当前集群(b31n64,未修)默认方言跑原生 T 的 12 条，全部报错:D 类 8 条为 `Unknown error`,N1/N2/N3 为 `Cannot find field ... in outer scope`,N4 为 `Unknown error`。
- 同一会话里，同一条语句头几次报 `Index 3 out of bounds for length 2`,之后变成 `Unknown error`(EXPLAIN 也一样);`trace logs optimizer` 只有 `PLAN NOT AVAILABLE`。
- Spark 方言跑回放第 21 条，当前报 P31-8 的拒绝信息。`CREATE VIEW x(x1, x2) AS VALUES ...` 在 Spark 方言里可用，临时视图被拒。
- 临时库 `b31tmp_d2`、`b31tmp_sv` 已 drop,`show databases like 'b31tmp%'` 为空。
- Spark 4.2.0 今天重跑，期望行已写进两个 T 的注释:
  - 回放 8 条:e21 空、e22 (1,1)、e25 (1,1)(2,1)(3,4)、e26 (2,1)(3,4)、i17 空、i18 (1,1)、i21 (1,1)(2,1)(3,4)、i22 (2,1)(3,4);
  - RIGHT SEMI/ANTI 用 `y LEFT SEMI/ANTI JOIN x` 对照:D1/D2 (0,2)(1,4)(4,11)、D3 空、D3b (1,4);
  - 嵌套:N1 (1,1,1,1,1,4)、N2 (1,1,1,1)、N3 三行、N4 (1,1,1,1)。

### 风险

1. 修复只改变 ON 作用域里的关联字段如何判断属于哪一侧。原先能跑的情形结论相同:inner/outer 连接的字段本来就是左右拼接，左右各是单表时，按别名和按下标的结论一致;semi/anti 引用左侧时下标落在左侧。原先报错的情形改为能出计划。
2. 嵌套连接在左侧、子查询引用它时，原来所有连接类型都报 `Cannot find field`(N1 是普通 inner join),修后能出计划。这是比登记时更大的受益面，也意味着更多原先报错的语句会进入优化器的子查询改写;N3(LEFT JOIN 引用嵌套左侧、走 P31-90 的布尔路径)未在 SR 验证。
3. Spark 方言删除 P31-8 后，这 8 种写法全部交给原生规划。回放里只有这 8 条命中过 P31-8 的拒绝信息(四组扫描，只在 s42a)。
4. `SparkJoinConditionSubqueries` 删除后，若有按类清单统计 Spark 方言文件的测试或工具(我检索类名没有找到其它引用),会在 N67 的 fe-ut 暴露。
5. s42a 另有 `Index 6 out of bounds`(scalar-subquery-predicate 53/54/55)与 `Unknown error`(scalar-subquery-set-op 57/58):这些是 ON 里没有子查询、外层关联在 FROM 子查询的连接上，`isJoinLeftRelatedSubquery` 在"没有子查询"时提前返回，不经过本次改动，预计不变(推演)。

### 未在 SR 验证、需 fe-ut 红绿确认的推演

- NOT EXISTS(D7b、D3b、N4)与 EXISTS 走同一处下标越界：依据是同一语句先报 Index、后报 Unknown error 的现象(JVM OmitStackTraceInFastThrow),没有 FE 栈。若 fe-ut 撤改后 D7b 的异常不是越界，或修后 D7b 仍报错，请贴完整栈。
- 修后语义等价：子查询以 semi/anti(LEFT SEMI/ANTI、RIGHT SEMI)或布尔(RIGHT ANTI,保留侧)接到右侧，再做外层连接。期望行是按这个语义手算的，与 Spark 一致。
- 计划测试的断言形式(按列名找 JOIN 节点、按缩进取子树)是按 `LogicalPlanPrinter` 的格式写的，没有运行过;RIGHT ANTI 的布尔路径里，`v8`、`v5` 是否出现在同一个 JOIN 行上(而不是被聚合改名)也是推演。若断言因计划形态找不到 JOIN 而失败(不是越界),请贴 `getLogicalFragmentPlan` 输出，我再调整断言。
- 所有修后结果都未在 SR 验证。

### 回放预期

s42a 预计 8 条由 unsupported:docs-unsupported 转 match:
- exists-in-join-condition 21、22、25、26;
- in-subquery-in-join-condition 17、18、21、22。

其余不变;s35、s35a、s42 没有这两个文件，不受影响。classify 不需要改：这 8 条原来靠"dialect not supported"通用规则归入 unsupported,没有 P31-8 专门的规则;转 match 后自然脱离。

### N67 步骤草稿

1. sync(含删除 `SparkJoinConditionSubqueries.java`;确认同步后目标端该文件也被删除)。
2. fe-ut:`SubqueryInSemiAntiJoinOnTest`、`SubqueryInOuterJoinOnTest`、`SubqueryTest`、`JoinTest`、`SparkB31Fix3Test`、`SparkB31Fix9Test` + N24 类列表。先单跑新类，若红贴完整栈停下。全绿后 tag b31n67。
3. checkstyle。
4. `toggle-fixes-p31.py off P31-96` → `SubqueryInSemiAntiJoinOnTest` 前两个用例须红 → `on P31-96`,记 REVERT OK。P31-8 已没有条目，不要 revert;`off`/`on` 全量时脚本不再触碰已删除的文件。
5. build b31n67 → deploy → 核对 FE 启动时间。
6. 手工跑两个 T 目录(临时库用完 drop 并复查),逐条对照注释里的 Spark 期望。
7. sql-record 两个目录。
8. harness 四组 → `replay-check-all --update-expected`:核对上面 8 条转 match,并贴出方言侧撤掉 P31-8 后有无其它意外变化(预期无)。
9. 提交拆三份:
   - 原生修复:`RelationTransformer.java`、`SubqueryInSemiAntiJoinOnTest.java`、原生 test/sql 含 R;
   - 方言撤改：删除 `SparkJoinConditionSubqueries.java` 与 `QueryAnalyzer` 调用、`SparkB31Fix3Test`、文档 3 语言、Spark 方言 test/sql 含 R、toggle、open-native;
   - 记录与回放 expected。

## 项 H(B 修复,P31-97,审计代理,2026-12-21;基于 ad9541cbe0a / b31n67,未编译、未提交)

### 改动

| 文件 | 行数 | 内容 |
|---|---|---|
| `fe/fe-core/src/main/java/com/starrocks/sql/analyzer/Scope.java`(原生) | +31 | 新增标志 `ambiguityFallsBackToParent`(setter/getter)。`resolveField` 在第一层多于一个匹配时，若设了标志、parent 恰好一个同名字段，且通过 `resolvesAgainOnParent` 检查，则返回 parent 的解析结果，否则照旧报 ambiguous。`resolvesAgainOnParent` 的含义见风险 1 |
| `fe/fe-core/src/main/java/com/starrocks/sql/analyzer/SelectAnalyzer.java`(原生) | +7 -3 | `analyze` 里 `orderByFallsBack = !distinct && SparkClauseNames.orderByReadsFromOnAmbiguity(sortClause)`;`computeAndAssignOrderScope` 加一个参数，在非 DISTINCT 分支设置标志。两次调用(分析用、聚合时供计划用)都传这个值 |
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkClauseNames.java`(方言钩子) | +11 | `orderByReadsFromOnAmbiguity(List<OrderByElement>)`:任一 ORDER BY 表达式带 Spark 方言上下文(`SparkSemantics.of(expr) != null`,沿用 `SparkClauseNames#resolve` 判断方言的写法) |
| `fe/fe-core/src/main/java/com/starrocks/sql/optimizer/transformer/QueryTransformer.java`(原生) | +10 -2 | `projectForOrder`:① 作用域有标志时，同名多个的别名不再登记 `SlotRef(表, 名字)` 键(这个键与回落到的 FROM 列相等，会把排序键错指到别名项);② 非输出项(聚合时的分组键)按名字在输出层有歧义时只写 `expressionToColumns`(原先这里调用 `put` 必然抛错)。两处都只在原先必抛错或带标志时生效 |
| `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkB31OrderByFallbackTest.java` | 新增 | 见下 |
| `test/sql/test_spark_b31_native_order_by_fallback_spark/T/...` | 新增 | Spark 方言 B1、B4、B4b、B3、两个常量、分组键、HAVING+ORDER BY;反例 4 条与未覆盖形态 2 条;默认方言对照(starrocks → spark → starrocks) |
| `tools/spark-compat/sqltest/classify.py` | +1 -3 | `KNOWN_AMBIGUOUS_DUPLICATES` 去掉 order-by 13、having-recursive 26/28(加一行注释) |
| `tools/spark-compat/sqltest/test_classify.py` | +6 -5 | 原来以 order-by 13 断言 known 的用例，改用 group-by-alias 27 断言 known;order-by 13 改为断言 open:P2(万一仍报 ambiguous,就重新暴露出来)。本机 `python3 -m unittest test_classify`:29 个测试通过 |
| `docs/{en,zh,ja}/sql-reference/Spark_sql_dialect.md` | 各 1–3 行 | "重名列"已知差异条目去掉 `SELECT 1 AS col1, col1 ... ORDER BY col1` 例子，保留 GROUP BY 与 CTE 两例 |
| `P/plan-audit/toggle-fixes-p31.py` | +9 | P31-97:撤改把 `orderByFallsBack` 置为 false;off→on 两次自检 fe sha 不变 |
| `P/b31/open-native.md` | +1 | Q-H(B,已修 P31-97) |

五个 Java 文件 checkstyle 通过，新增行都不超过 120 字符。

**钩子位置**:原生文件里唯一的方言判断，是 `SelectAnalyzer#analyze` 调用 `SparkClauseNames.orderByReadsFromOnAmbiguity(sortClause)`。这与同一方法里已有的 `SparkGroupByAll.expand`、`SparkClauseNames.resolve` 调用写法相同。`Scope` 和 `QueryTransformer` 只看标志，不判断方言。

### 新测试(撤改 P31-97 后预期红)

断言方式是查 `getFragmentPlan` 里 `OUTPUT EXPRS` 与 SORT 节点 `order by: <slot n> n: 列` 的对应关系(t0 v1–v3 = 1–3)。

- `nameOfSeveralItemsReadsTheFromClause`:
  - B1 `select v2 as v1, v3 as v1 from t0 order by v1` → 按 1: v1;
  - B4 `select v2 as v1, v1 ... order by v1 desc` → 1: v1 DESC;
  - `select v1, v2 as v1 ... order by v1` → 1: v1;
  - 两个常量别名 `v2 as c, 2 as v1, 3 as v1` → 1: v1。
- `usingJoinReadsTheMergedColumn`:B3 `select a.v2 as v1, a.v3 as v1 from t0 a join t0 b using (v1) order by v1` → 1: v1(合并列)。
- `groupingKeyOfTheFromClause`:`... group by v1, v2 order by v1` → 1: v1。
- `otherNamesStayAmbiguous`(撤改前后都应通过),以下仍报 ambiguous:
  - ON 连接两侧都有 v1;
  - FROM 里没有 k;
  - DISTINCT;
  - `v2 as v1, v2 + 1 as v1`;
  - `a.v2 as v1, b.v3 as v1 ... using (v1)`。
- `nativeDialectStaysAmbiguous`:默认方言下 B1 仍报 ambiguous。

关于"FROM 层没有该名字"这条：修后仍报 `Column 'k' is ambiguous`,与修前一样;Spark 报 UNRESOLVED_COLUMN。两边都报错，属 error-class 差异，我没有改报错文字。

### 实测

- 当前集群(b31n67,未修),Spark 方言跑新 T 的 13 条全部报 ambiguous(含默认方言对照)。临时库 `b31tmp_obf` 已 drop,复查 `b31tmp%` 为空。
- Spark 4.2.0 今天重跑，期望行已写进 T 注释:
  - B1 (30,200)(20,100)(10,300);
  - B4 (30,1)(20,2)(10,3);
  - B4b (3,10)(2,20)(1,30);
  - B3(两个别名都取自左表)(30,200)(20,100)(10,300);
  - 常量 (30,2,3)(20,2,3)(10,2,3);分组键同;
  - HAVING+ORDER BY (1,2)(1,2);
  - ON 连接、FROM 无 z、DISTINCT 都报 UNRESOLVED_COLUMN;
  - 未覆盖的两种形态，Spark 能跑:(30,31)(20,21)(10,11) 和 (30,9)(20,8)(10,7)。
- 项 F 里测过,Spark 3.5 与 4.2 在这类语句上结果一致。

### 风险

1. **改动范围比项 F 估计的大(主代码约 60 行，原估 15–20 行)。原因是一个原生既有缺陷(记作 E2)。**
   - 分析后，未限定的 SlotRef 会被写入表别名(`ExpressionAnalyzer.visitSlot` 里的 `setTblName`),计划阶段再按这个限定名重新解析。
   - 而 SlotRef 型别名项(`t.a AS k`)的输出字段也带着表别名 t。所以计划阶段的 `t.k` 会解析到别名项 `a AS k`。
   - 集群实测(修前、默认方言与 Spark 方言都一样):`select t.a as k from t order by t.k` 按 a 排(10,20,30),Spark 按 t.k 排(30,20,10)。这是现有的错结果，与本次改动无关，应另行登记(Q 新项待编号)。
   - 为了不让 B 在这种形态下把排序键错指到别名项，`Scope#resolvesAgainOnParent` 只在以下情况放行回落：按"FROM 列的表别名 + 名字"在输出层匹配到 0 个或至少 2 个字段;或恰好 1 个、而它就是同名列本身。否则保持报错。
   - 因此 `a AS k, a + 1 AS k ORDER BY k`、`t.a AS k, u.c AS k ... USING (k) ORDER BY k` 仍报 ambiguous(Spark 能跑),T 和单测里都作为"未覆盖形态"保留。
   - 指示里 B3 的原写法 `select t.a as k, u.c as k ... using (k)` 属于这一类，我改用"两个别名都取自左表"的 USING 写法验证回落，原写法列为仍报错。
2. 原先能跑的语句不变：标志只在 Spark 方言、非 DISTINCT 时设置;回落只在第一层多于一个匹配(原先必抛错)时触发;`QueryTransformer` 的两处改动，一处只在带标志时生效，另一处的条件恰好就是原先抛错的条件。
   - 带标志时略过的同名别名键，按代码读，只在 ORDER BY 按该名字解析时才会被读到;ORDER BY 序号用的是输出表达式本身，不读这个键。这一点是推演。
3. 聚合查询：计划阶段的 ORDER BY 作用域第二层是匿名字段，回落不会发生;排序键靠分组键表达式在 `expressionToColumns` 里命中(分组键与回落后的 ORDER BY 列同表同名，按 equals 相等)。未在 SR 验证。
4. 回落只看紧邻的父层(FROM),不会继续解析到外层查询，避免 ORDER BY 意外引用外层相关列。

### 未在 SR 验证的推演

- 修后全部行为(没有编译部署);
- 计划里排序键列号的写法(按 PlanTestBase 的 t0 列号推的);
- B3 合并列的列号为 1: v1:inner USING 时合并字段取左侧，见 `createJoinRelationFields`;
- 聚合路径靠键命中;
- having-recursive 26/28 的 VALUES 关系别名：无论是 null 还是某个名字，按推演都能回落。

### 回放预期(s42a;s35、s35a、s42 没有这些文件)

**转 match 的 9 条**:
- name-precedence 8(open:P2)、11(open:P2)、12(unsupported)、14(open:P2)、15(unsupported);
- order-by 13(known:duplicate-column-name);
- having-recursive 26、28(known:duplicate-column-name);
- group-by-alias 28(open:P2)。

逐条过了回落条件：常量别名的字段没有表别名;`col1 AS c` 的名字是 c;同名的另一项就是 col1 本身。都放行，都不触发风险 1 的拒绝。

**name-precedence 9 单列**:`SELECT 2 AS col1, 3 AS col1 FROM v1 GROUP BY ALL ORDER BY col1`。
- Spark 4.2 报 `UNRESOLVED_COLUMN.WITH_SUGGESTION`(GROUP BY ALL 没有非常量项，col1 不在聚合里)。
- 修后 SR 回落到 v1.col1,随后的聚合检查不认它是分组键。
- 集群对照(把别名改成不重名，等价于回落后的状态):`SELECT 2 AS c1, 3 AS c2 FROM ... GROUP BY ALL ORDER BY col1` 报 `'bv.col1' must be an aggregate expression or appear in GROUP BY clause`。
- 结论：仍是两边都报错，保持 known:error-class,不会产生新的 P1。

**其余"两边都报错"的 7 条，修后仍报错的理由**(项 F 说的 8 条包括了上面的 9):
- name-precedence 20、21、41、42:歧义在 select 列表本身(`col1 AS c` 在 FROM 层 `(SELECT 1 AS col1, 2 AS col1)` 里就有两个 col1),分析 select 列表时已报错，到不了 ORDER BY;
- group-by-alias 29:FROM 层是 `t(col1)`,没有 a,回落条件不满足(parent 匹配数为 0),仍报 ambiguous;
- postgreSQL/select_implicit 21、34(s35 与 s42a):FROM 层 x、y 都有 b,parent 匹配数为 2,不回落;而且它们的输出层没有歧义。

**其它不变的条目**:
- B' 的 name-precedence 38、39、40:字面量自动列名不在 ORDER BY 作用域第一层，不经过回落;
- name-precedence 19(HAVING);
- group-by-alias 27、cte 50、union-resolution 2(known:duplicate-column-name,仍在 `KNOWN_AMBIGUOUS_DUPLICATES`)。

若回放出现清单外的变化，请单列。

### N69 步骤草稿

1. sync。
2. fe-ut:
   - 先单跑 `SparkB31OrderByFallbackTest`,若红贴完整输出;
   - 再跑 `SparkB31Fix3Test`、`SparkB31Fix9Test`、`OrderByDuplicateOutputNamesTest`、`SparkSetOperationOrderByTest`、`SparkB18SemanticsTest`、`SubqueryTest`、`JoinTest` + N24 类列表(建议加 `OrderByTest`、`SelectStmtTest`、`AnalyzeSingleTest`、`AnalyzeJoinTest`);
   - 全绿后 tag b31n69。
3. checkstyle。
4. `toggle-fixes-p31.py off P31-97` → 新类前三个用例须红 → `on P31-97`,记 REVERT OK。
5. build b31n69 → deploy → 核对 FE 启动时间。
6. 手工跑 T 目录(临时库用完 drop 并复查)。
7. sql-record。
8. harness 四组。
9. `python3 -m unittest test_classify`。
10. `replay-check-all --update-expected`:按清单核对 9 条转 match,name-precedence 9 与其余 7 条不变;多出的变化单列。
11. 提交拆三份:
    - 原生 + 方言钩子 + 方言测试:`Scope.java`、`SelectAnalyzer.java`、`QueryTransformer.java`、`SparkClauseNames.java`、`SparkB31OrderByFallbackTest.java`、T 含 R、toggle、open-native;
    - 文档 3 语言 + `classify.py` + `test_classify.py`;
    - 记录与回放 expected。

## 项 I(全量回归归因,审计代理,2026-12-22;基于 fdce262af26 / b31reg,只读集群)

临时库 `b31tmp_ju`、`b31tmp_ni` 已 drop,`show databases like 'b31tmp%'` 为空。

### (1) test_join_using_comprehensive Test 73:不是回归，是 P31-93 修好的行为，R 是上游录的旧报错

- **方向与原描述相反**。上游 R(`test/sql/test_join/R/test_join_using_comprehensive.sql`,最近一次提交是上游的 20f06c7da7e)对这条语句记录的是报错 `E: (1064, "... Column '`agg`.`id`' cannot be resolved.")`;现在 SR 出行。报告第 3 节里 "First has 1 E ... / Second has 1 '1 1 t1_1 ...'" 的 First 是 R,Second 是实际结果。
- **集群复现(b31reg)**:按 T 开头的 t1–t6 建表、插数据，原句返回 5 行:
  - (1,1,t1_1,t2_1,1,t5_1,NULL,MEDIUM)
  - (2,1,t1_2,t2_2,0,NULL,t6_2,LOW)
  - (3,1,NULL,NULL,1,t5_3,NULL,MEDIUM)
  - (5,1,NULL,NULL,1,NULL,t6_5,MEDIUM)
  - (30,1,NULL,NULL,1,NULL,NULL,MEDIUM)

  小例 `select agg.id, t5.v5, t6.v6, id from (select id, count(*) c from t1 group by id) agg left join t5 using(id) full outer join t6 using(id)` 返回 9 行，其中 `agg.id` 是 agg 自己的列(t6 独有的行为 NULL),`id` 是合并列。
- **Spark 4.2.0(本地，同样的数据与列类型)**:原句返回完全相同的 5 行，小例也返回完全相同的 9 行。Spark 里 USING 连接后两侧的限定名(`agg.id`、`t6.id`)仍指各自那一侧的列;FULL OUTER JOIN 时与合并列不同。这正是 P31-93 的语义(见项 C)。
- **原因(读 0fe3b66a45c)**:
  - 上游 FULL OUTER JOIN USING 的合并字段是 `new Field(colName, type, null, coalesce(...))`,relationAlias 为 null;两侧键列又被去掉，所以 `agg.id` 解析不到，上游 R 录下了这个报错。
  - P31-93 把两侧键列以 `usingHidden` 字段保留(FULL OUTER 两侧都保留),限定名能解析到 agg 那一侧的列，所以现在能跑。
  - "合并列保留左侧 relationAlias、`agg.id` 解析到合并列"的说法不对：上游 FULL OUTER 的合并列从来没有 relationAlias。现在 `agg.id` 解析到隐藏的 agg 键列，值是 agg 的 id 而不是 coalesce,与 Spark 一致。
- **结论**:不需要改代码，需要重录 R(上游用例的期望随 P31-93 有意改变;R 中这一段改为上面 5 行)。
- 回归用例已加在 `JoinUsingQualifiedNameTest#qualifiedNamesAreTheColumnsOfEachSide`:`select a.v1, b.v1, c.v1, v1 from t0 a left join t0 b using (v1) full outer join t0 c using (v1)`,断言 `OUTPUT EXPRS:1: v1 | 4: v1 | 7: v1 | ` 与 `coalesce(1: v1, 7: v1)`。撤改 P31-93 后 a.v1 解析不到，预期红。列号是按 PlanTestBase 推的，未运行。

### (2) test_subquery/test_not_in:现在的结果正确，上游 R 与 SQL 语义和 Spark 都不符;不是 P31 引入

- **失败的是哪一条**:不是指示里写的 `x1.v3 = x2.v3 + x1.v2`(R 本来就期望 2 行，现在也是 2 行),而是 T 第 24、25 行(同一句写了两次):`select * from t0 x1 where x1.v2 not in (select x2.v2 from t0 x2 where x1.v3 = x2.v2);`。R 期望空，现在返回 (2,2,NULL,NULL,NULL)(1,1,NULL,NULL,NULL)。
- **集群逐条复现(b31reg)**:只有第 24、25 行与 R 不同，其余 9 条与 R 一致(含 `x1.v3 = x2.v3 + x1.v2` 的 2 行和 select 列表那条的报错)。
- **三值逻辑**:x1.v3 为 NULL,相关条件 `x1.v3 = x2.v2` 对每个 x2 都是 NULL。子查询的 WHERE 把行全部滤掉，对每个 x1 行，子查询都是空集。`x1.v2 NOT IN (空集)` 为 TRUE,所以两行都应返回。"子查询结果含 NULL 时 NOT IN 为 NULL"在这里不适用：子查询结果为空，不是含 NULL。
- **对照**:
  - Spark 4.2.0 同数据返回两行;
  - 集群上等价的 `NOT EXISTS (... x1.v3 = x2.v2 AND (x1.v2 = x2.v2 OR x1.v2 IS NULL OR x2.v2 IS NULL))` 返回两行;
  - 改成非等值的 `x1.v3 > x2.v2`(走另一种 NOT IN 计划)也返回两行。
  - 所以上游 R 的"空"是错的期望。
- **计划**(EXPLAIN VERBOSE):`NULL AWARE LEFT ANTI JOIN`,`equal join conjunct: 2: v2 = 7: v2`,`other join predicates: 3: v3 = 7: v2`。第二个谓词为 NULL 时，现在不消去探测行。
- **是否 P31 引入**:逐个看了 P31-90–97 的 diff(`git show --stat`)。它们改的是 RelationTransformer 的 ON 子查询(90、91、96)、ScalarApplyNormalizeCountRule(92)、USING 字段(93)、ScalarApply2AnalyticRule(94)、ORDER BY(95、97),都不经过 WHERE 里相关 NOT IN → NULL AWARE ANTI JOIN 的路径。分支独有的提交里也没有碰 `be/src/exec/join`、hash joiner、QuantifiedApply 或 null-aware 相关代码的(`git log 959c9f70565^2..HEAD` 按路径和 `-S NULL_AWARE` 检索为空)。
- notes-b31 显示上游 test_subquery 等目录这是第一次在本项目集群上跑，没有更早的基线结果。哪个提交改变了这个行为(是上游 merge 带来的，还是上游 R 本来就与上游二进制不符)无法从源码确定，需要用旧构建二分;**未在 SR 上用旧构建验证**。
- **结论**:不修代码;重录 R(第 24、25 行改为两行)。若要定位引入点，可用合并点前的构建(如 b31n59 之前的上游基线)跑这一句。

### (3) test_spark_b31_native_order_by_duplicate_output_spark:R 过期

- 已改 T:B 段说明改为 "B (P31-97): ... resolves in the FROM clause, t.k.",两条语句各写期望:`select a as k, b as k ... order by k` (30,200)(20,100)(10,300);`select a as k, k ... order by k` (30,1)(20,2)(10,3)。删掉了 "not fixed" 的说明。
- 本地 Spark 4.2.0 重跑这两条，结果同上;集群 b31reg 的 Spark 方言也是这两组行，与 Spark 一致。
- 重录 R:`git rm test/sql/test_spark_b31_native_order_by_duplicate_output_spark/R/test_spark_b31_native_order_by_duplicate_output_spark`,然后 `sql-record sql/test_spark_b31_native_order_by_duplicate_output_spark`。
- 与 `test_spark_b31_native_order_by_fallback_spark` 的关系：那边用 obf_t/obf_u 表，这边用 VALUES;B1、B4 形态重复，但数据来源不同、期望一致，不冲突。若要去重，可删本目录这两条，保留 A 类;我没删。

### (4) 其余 5 个失败：环境限制

5 个 T 在分支上都没有改动过(`git log 959c9f70565^2..HEAD` 为 0 条),与上游合并点版本相同。它们有的表没写 `replication_num`(test_lazy_materialize 4 张、test_union_all_with_topn 2 张、test_window_functions_with_hll_bitmap 1 张全部没写;test_recursive_cte、test_window_function_with_join 只有部分表写了 1),按集群 `default_replication_num=3` 建表，而共享集群只有 1 个 BE(报错原文为 `Current available backends: [11001] ... default_replication_num=3`)。

结论：这是上游用例依赖 3 个 BE(默认副本数)的环境限制，与本分支改动无关。

### 本次工作树改动(未编译、未提交)

- `fe/fe-core/src/test/java/com/starrocks/sql/plan/JoinUsingQualifiedNameTest.java`:+5(上面的回归用例)。
- `test/sql/test_spark_b31_native_order_by_duplicate_output_spark/T/...`:B 段注释与期望。
- 没有源码改动。

### N72 步骤草稿

1. sync。
2. fe-ut:`JoinUsingQualifiedNameTest` + `SubqueryInOuterJoinOnTest`、`SubqueryTest`、`JoinTest` + N24 类列表。
3. checkstyle。
4. `toggle-fixes-p31.py off P31-93` → `JoinUsingQualifiedNameTest` 新断言须红 → `on`(REVERT OK)。
5. 不需要新构建;若要 tag,可沿用 b31reg,或按惯例 build b31n72 → deploy。
6. 复跑失败的两个目录:
   - `sql/test_join` 的 `test_join_using_comprehensive`:先确认 Test 73 现在的 5 行与项 I 一致;
   - `sql/test_subquery` 的 `test_not_in`:确认第 24、25 行为两行。
7. 重录 R:
   - `test_join_using_comprehensive`、`test_not_in`(上游用例：只接受上面两处变化，其它差异都要单列回报);
   - `test_spark_b31_native_order_by_duplicate_output_spark`(先 `git rm` 旧 R)。
8. 重跑 `sql/test_join`、`sql/test_subquery` 全目录。
9. harness 四组与 `replay-check-all`,预期无变化。
10. 提交拆两份:
    - 上游 R 重录(test_join_using_comprehensive、test_not_in),提交说明注明 P31-93 / 三值逻辑与 Spark 对照;
    - Spark 方言 T/R + JoinUsingQualifiedNameTest + 记录。

## 项 J(E2,原生修复 P31-98,方案 A,审计代理,2026-12-22;基于 c8ea31e0cbc,集群 b31reg 只读)

未编译、未部署。"修后"的行为都是读代码推演，没有在 SR 上验证。临时库 `b31tmp_e2` 已 drop,`show databases like 'b31tmp%'` 为空。

### 根因与改法

- `t.a AS k` 的输出字段带着表别名 t,所以在 ORDER BY 作用域第一层(输出)里 `t.k` 命中这一项，轮不到 FROM 的 k。
- 反方向也错，是这次新发现的：不带限定的 `k` 分析后被写成 `t.k`(`setTblName`),计划阶段按这个名字再解析，与真正的 `t.k` 分不清。
- 改法:`SelectAnalyzer#takesNameOfFromColumn`。改名的列引用，如果新名字是同一张表的另一列，它在 ORDER BY 作用域里的字段去掉表别名。这样 `k` 是别名，`t.k` 落到 FROM;分析与计划用同一个作用域，两边一致，不改 `Scope#resolveField`。
- 计划侧 `QueryTransformer#projectForOrder`:这类项按不带表名的 `k` 登记(`isNamedWithoutRelation`)。FULL OUTER USING 的合并列作分组键时也没有表名，会与别名撞键，所以别名在并入下层映射之后再登记一次;输出里本来就有同名列时不做，免得盖掉它。
- 保持现状:FROM 没有该列(`t.a AS z ORDER BY t.z`)、DISTINCT、非列引用的项(`t.a + 0 AS k`)、STRUCT 类型的项(见"没有覆盖")。

### 实测依据(修前集群;Spark 4.2.0 本地)

新 T 的全部语句在修前集群上跑过，B 段同样的语句在 Spark 上跑过，注释里的期望行取自 Spark。A.1 中除分组键一条和两条互换列名的语句外，默认方言结果都与 Spark 不同;A.3 全部相同。新发现的错例(默认方言与 Spark 方言相同):

| 语句(t 的 (k,a)=(1,3)(2,1)(3,2)) | 修前 SR | Spark |
|---|---|---|
| `a as k, k as x from t order by k limit 1` | (3,1) | (1,2) |
| `a as k, b from t group by t.k, a, b order by k` | (3,10)(1,20)(2,30) | (1,20)(2,30)(3,10) |
| `*, a as k from t order by t.k` | 按 a | 按 t.k |
| `u.c as k from t join u using(k) order by u.k` | 7 8 9 | 9 8 7 |
| `a as k, k from t order by t.k`(仅默认方言) | 报 ambiguous | (3,1)(1,2)(2,3) |

### 行为变化:原来能跑、修后报错

1. 聚合查询里 t.k 不是分组键:`select t.a as k, count(*) from t group by t.a order by t.k`,含 ROLLUP/CUBE/GROUPING SETS,也含 `order by t.k + 1` 之类。
   - 修前按别名跑;修后预期报 `must be an aggregate expression or appear in GROUP BY clause`(换成别名 x 时，集群现在就报这个错)。
   - Spark 4.2 对普通分组与 ROLLUP 都报 `UNRESOLVED_COLUMN`(实测),两边都报错。
   - `sql_mode` 去掉 ONLY_FULL_GROUP_BY 时不报错，改按 `any_value(t.k)` 排。
2. 连接两侧都有 k(ON 连接),ORDER BY 的窗口函数或聚合函数里写不带限定的 k:`t.a as k ... order by row_number() over (order by k)`、`... group by t.a order by sum(k)`。
   - 修前静默读 t.k;修后预期报 `Column 'k' is ambiguous`。单表时不变，仍读 t.k。
   - Spark 4.2 对这两句都报错(`UNSUPPORTED_EXPR_FOR_OPERATOR`、`MISSING_ATTRIBUTES`,实测)。
3. t.k 的类型不能排序而 t.a 能:`t.a as k order by t.k` 修后报类型不能排序。
4. 存量默认方言视图，见风险 1。

原来报错、修后能跑：默认方言的 `a as k, k ... order by t.k`;Spark 方言的 `a as k, a + 1 as k ... order by k`、`t.a as k, u.c as k ... using (k) order by k`。

### 与 P31-95、P31-97 的关系

- P31-95(`isAmbiguousOutputColumn`):有表别名的来源不再走到它，因为改名项已不带表名，`t.v1` 只命中一个字段。来源没有表名时(FULL OUTER USING 的合并列)仍需要。
  - 因此 `OrderByDuplicateOutputNamesTest` 原有用例在 `off P31-95` 时不会再红。我加了一条 FULL OUTER USING 用例，撤改 P31-95 靠它变红(列号 7: v1 在集群 EXPLAIN 核对过)。
- P31-97(`ambiguityFallsBackToParent`):`resolvesAgainOnParent` 原来拒绝的两种形态现在能回落。原"仍报 ambiguous"的两条断言改为按 1: v1 排;`order_by_fallback_spark` 的 T 改了注释，R 要重录。保护条件保留，只剩 STRUCT 项会触发。

### 风险

1. **存量默认方言视图(升级影响)**。视图保存的是分析后的文本(`ViewAnalyzer` 的 `AstToSQLBuilder.toSQLWithCredential`),查询时重新解析(`View#getQueryStatement`)。
   - 修前创建的 `create view v as select t.a as k from t order by k limit 2`,内部文本是 `ORDER BY t.k`。升级后会改按列 k 排;若是聚合视图且 t.k 不是分组键，查询会直接报错。`SHOW CREATE VIEW` 显示原文，看不出来。
   - 物化视图定义用同样的方式生成(`MaterializedViewAnalyzer`)。
   - 处理：升级后用原文重建这类视图。修后新建的视图文本是 `ORDER BY k`,没有这个问题(单测 `analyzedTextKeepsTheMeaning`、T 的 orc_v1/orc_v2 覆盖)。
   - Spark 方言建的视图保存 Spark 原文，不受影响。当前集群 `information_schema.views` 与 `materialized_views` 中，定义含 order by 的都是 0 个。
2. 默认方言视图 `t.a as z ... order by z` 的文本是 `ORDER BY t.z`;以后给 t 加了列 z,排序会变成按新列。修前不会。
3. **上游测试写死了旧行为**:`OrderByTest#duplicateAliasSql` 的 `select v1 v3, ... from (...) t1 order by t1.v3` 期望按别名排(来自 #50546)。已改为按 t1.v3,另加不带限定的 `order by v3` 保留原断言。提上游时要说明这是有意改变。

### 没有覆盖

- STRUCT 类型的项(`t.s as k`)仍带表别名:`order by t.k` 仍命中这一项。去掉表别名会让 `order by k.f` 解析不到。
- ORDER BY 的窗口函数里，单表时不带限定的 k 仍读 t.k(修前后相同;Spark 报错)。
- `a.v2 + 0 as v1 ... full outer join using (v1) group by a.v2, v1 order by v1`:表达式项与合并分组键撞名，仍按合并列排(集群实测现状)。不是改名的列引用，不在方案 A 内。
- `enable_strict_order_by=false`(默认 true)按名字去重，`k, a as k ... order by k` 之类的既有行为没有改。

### 预计回放变化

无。扫了 s35、s35a、s42、s42a 有 expected 的条目，找"限定名撞改名项""聚合里别名撞改名项""ORDER BY 报 ambiguous"三类。命中的要么来源没有同名列(using-join 7/21/29/37、natural-join 19、grouping_set、group-by-all-mosha 1),要么在 pipe 语法、LATERAL、两边都报错的条目里。扫描用正则，不保证无漏;出现变化请单列。

### N78 步骤草稿(只用 cycle.sh 等固定脚本)

1. sync。
2. fe-ut:先单跑 `OrderByRenamedColumnTest`;再跑 `OrderByTest`、`OrderByDuplicateOutputNamesTest`、`SparkB31OrderByFallbackTest`、`JoinUsingQualifiedNameTest`、`SparkB31Fix4Test`、`AnalyzeSingleTest`、`AnalyzeJoinTest`、`AnalyzeAggregateTest`、`AnalyzeDistinctOrderByTest`、`SelectStmtTest`、`ViewPlanTest`、`WindowTest` + N24 类列表。红的贴完整输出。
3. checkstyle。
4. 撤改，每项 off → 红 → on,记 REVERT OK:
   - `P31-98`:`OrderByRenamedColumnTest` 除 `otherOutputsAreUnchanged` 外须红;
   - `P31-95`:`OrderByDuplicateOutputNamesTest#duplicateOutputNamesAreSorted` 须红(靠新用例)。
5. build b31n78 → deploy → 核对 FE 启动时间。
6. 手工跑新 T,逐条对照注释里的行;重点看 A.1、A.2、orc_v1=1、orc_v2=3。
7. `cycle.sh sql-record sql/test_spark_b31_native_order_by_renamed_column`;先 `git rm` 旧 R,再 `cycle.sh sql-record sql/test_spark_b31_native_order_by_fallback_spark`,只接受最后两条 "still ambiguous" 变成出行。
8. 重跑 `order_by_duplicate_output`、`order_by_duplicate_output_spark`、`using_qualifier` 三个 T 目录，预期不变。
9. harness 四组、`replay-check-all`,预期无变化。
10. 提交拆三份:
    - 原生:`SelectAnalyzer.java`、`QueryTransformer.java`、`Scope.java`(只有注释)、`OrderByRenamedColumnTest.java`、`OrderByTest.java`、`OrderByDuplicateOutputNamesTest.java`;
    - 方言:`SparkB31OrderByFallbackTest.java`、两个 T/R 目录;
    - 记录:toggle、open-native、本文件。
