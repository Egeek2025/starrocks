# 第 31 批 fix9:fix8 残余两簇、listagg、transform、小项(审计代理,2026-12-20)

**工作环境**:
- 独立 worktree `port41-b31fix9`,分支 `feature/spark-sql-dialect-4.1-b31fix9`,从 port41 HEAD `19604e82747` 开出;
- 起点：拷入了 port41 里 fix8 的未提交改动，只拷本批文件，不含 notes/progress/tools;
- 未编译、未提交;构建名 b31fix9,撤改项 P31-70..75;
- 合并方式：等 fix8 提交后，由需求负责人安排三方合并。

**实测与集群核对**:
- 本机 Spark 3.5.2/4.2.0 实测，ANSI 开/关;
- 集群(b31fix8)上用原生等价写法先跑过;没有建临时库(T 用的是 VALUES 视图)。

## 1. 结论一览

| 项 | 簇 | 处理 |
|---|---|---|
| P31-70 | `map_contains_key(map<int>, decimal)`(map:4,5,四模式) | 缺陷，已修 |
| P31-71 | 4.2 的 `get(NULL, …)`(array:43-45),以及 `element_at(NULL, 1)` | 缺陷，已修 |
| P31-72 | transform 的 "Vectorized engine does not support the operator"(16 条) | 根因在原生代码(open-native),在方言侧做了规避，见第 3 节 |
| P31-73 | listagg/string_agg [WITHIN GROUP](listagg 约 30 条)、mode() WITHIN GROUP(11 条) | listagg 已实现;mode 仍为 unsupported(StarRocks 没有 mode) |
| P31-74 | map_filter 的第二个参数不是 lambda | 已修 |
| P31-75 | `elt(NULL, …)`、`get(arr, NULL)`、`arr[NULL]`(array:18,19,37,四模式) | 已修 |
| — | percentiles 的 Unknown table(12 条) | unsupported:setup 视图 `intervals` 的列是 INTERVAL 值，文档 Unsupported 一节已有 |

## 2. 两簇 fix8 残余

**① map_contains_key(P31-70)**
- 根因:Spark 用的规则是 `TypeCoercion.findWiderTypeWithoutStringPromotionForTwo`(4.2 的 collectionOperations.scala:240),不是 findTightestCommonType。
- 修法：改用 `SparkTypeCoercion.widerWithoutStringPromotion(…, ansi=false)`,任何 ANSI 设置下都用这条规则;fix8 加的 `tightestCommonType` 公共包装随之删掉。
- 实测：两个版本都是 false/true/false/true(`5.0`、`1.0`、`map(1.0,..)` 配 5 和 1);`map('1')` 配 1 仍报 MAP_FUNCTION_DIFF_TYPES。

**② NULL 值的下标(P31-67 收窄,P31-71 新增)**
- 实测(4.2,ANSI 开/关):`col[0]`、`NULL[0]` 为 NULL;`get(NULL, 0/-1/NULL)` 报 UNEXPECTED_INPUT_TYPE("The first parameter requires the "ARRAY" type ... "VOID"");`element_at(NULL, 1)` 在两个版本中都报 UNEXPECTED_INPUT_TYPE(要求 ("ARRAY" or "MAP"))。
- 3.5 下 `get(NULL, 0)` 是 ClassCastException,方言保留 StarRocks 自己的报错。
- 修法(`SparkDialectHooks#nullBaseAccess`):
  - P31-67 只对下标运算符生效(`isSparkSubscript`,即解析器打了 SUBSCRIPT 标记的 `[]`);
  - get 和 element_at 改为报 Spark 的类型错误。

## 3. transform 的类型问题(P31-72)

**定位**:在集群上逐步试出来的。
- `transform(array(1, 2), y -> y + 1)` 失败，计划里是 `array_map[... args: FUNCTION,INVALID_TYPE; result: ARRAY<INVALID_TYPE>]`;
- 下面这些都正常:`y -> y + 1D`、`y -> abs(y)`、`y -> y`、`filter(..., y -> y + 1 > 2)`(算术不在根上)、`y -> coalesce(y + 1)`。

**根因(open-native)**:
- 原生 `ExpressionAnalyzer.Visitor#visitLambdaFunctionExpr` 用 `ExpressionAnalyzer.analyzeExpression(node.getChild(0), …)` 分析 lambda 体，但丢掉了返回值，没有执行 `node.setChild(0, …)`。
- 方言的 beforeVisit 把整数的 `y + 1` 整个换成了 spark_add,新节点因此丢失，原来的体没被分析。
- 这是原生代码的问题，按要求不改原生。原生侧一行就能修好:`node.setChild(0, analyzeExpression(...))`,是否修由需求负责人决定。

**方言侧规避**(`SparkExprBuilder#lambdaBody`):
- 解析时把 lambda 体包一层恒等的 `coalesce(body)`。分析器会替换子节点，所以根上的改写能保留下来。
- 集群上用 `coalesce(y + 1)` 验证过，结果正确。
- 副作用：报错文本里的 lambda 体会多一层 coalesce;NULL 体的类型可能从 NULL 变成 BOOLEAN(值不变)。
- 如果原生侧修了，可以撤掉 P31-72。

## 4. listagg / string_agg(P31-73)

**语法**:
- `fe-grammar-spark` 的 `functionCall` 加上 4.2 的 `WITHIN GROUP (ORDER BY sortItem, …)`(标签 `withinGroup`)。
- `#percentile` 移到 `#functionCall` 前面，否则 percentile_cont 会被 functionCall 抢走。
- 用 antlr 4.13.1 在 scratch 里生成并编译，确认解析正确:percentile_cont/disc 仍走 percentile;listagg、带 DISTINCT/多键/OVER 的写法、mode() 都走 functionCall;普通函数不受影响。

**实现**:`SparkExprBuilder#listaggCall`,改写成 `group_concat(CAST(expr AS STRING), delimiter ORDER BY …)`,DISTINCT 也支持。
- 分隔符默认 `''`,NULL 时也是 `''`;不是常量时报 NON_FOLDABLE_INPUT;
- DISTINCT 加 ORDER BY 时，排序键必须是参数本身，否则报 MISMATCH_WITH_DISTINCT_INPUT;
- 常量排序键丢弃(ORDER BY 1 在这里不是位置);
- 参数个数不是 1 或 2 时报 WRONG_NUM_ARGS;
- 其他函数带 WITHIN GROUP 报 INVALID_SQL_SYNTAX.FUNCTION_WITH_UNSUPPORTED_SYNTAX;
- 3.5 下 WITHIN GROUP 报 PARSE_SYNTAX_ERROR,与 Spark 3.5 一致。

**集群核对**(原生 group_concat):
- ORDER BY、DISTINCT、跳过 NULL、全为 NULL 或没有行时返回 NULL、分隔符为 NULL 当作 '' 都符合;
- 不支持 OVER(group_concat 不能做窗口函数)。

**实测**(4.2.0):aabb / bbaa / b|a|b|a / ab / 1,2,3 / true,false / NULL / ba;DOUBLE 转成字符串是 1.0E10。

**不做，写入文档**:
- OVER、FILTER、mode() WITHIN GROUP 归 unsupported;
- 保持 BINARY 类型的 BINARY 值或分隔符(值按字符串拼接);
- 排序键相同的行，顺序可能与 Spark 不同;
- DISTINCT 加 DOUBLE/FLOAT/TIMESTAMP 时 Spark 报 MISMATCH_WITH_DISTINCT_INPUT_UNSAFE_CAST,方言照常执行(类型要到分析期才知道)。

## 5. 小项

**P31-74 map_filter 的第二个参数不是 lambda**:
- 实测:`map_filter(m, true)` 为 m,`false` 为 {},`null` 为 {},`1 > 0` 为 m;两个版本、两种 ANSI 设置结果相同。
- 修法：解析时改写成 `map_filter(m, array_repeat(b, map_size(m)))`(Spark 标记)。集群上原生等价写法结果一致。
- 分析期检查从 `array_repeat(b, map_size(m))` 中取 b 判定类型，所以 `array(true)` 仍报 UNEXPECTED_INPUT_TYPE。
- map_filter 从 PROVEN_EQUIVALENT 里移除。

**P31-75 ARRAY 的 NULL 下标**:
- `elt(NULL, …)`、`get(arr, NULL)`、`arr[NULL]` 返回元素类型的 NULL;
- `element_at` 和 `try_element_at` 配 NULL 下标时报 UNEXPECTED_INPUT_TYPE("Parameter 2 requires the "INT" type"),这是实测结果。

## 6. 测试与检查

- **单元测试**:`SparkB31Fix9Test`,6 个用例，都在分析期断言，对应 P31-70..75。
- **T 文件**:`test/sql/test_spark_b31_fix9/T`。
  - 注释里的期望，4.2 段在 ANSI 开/关下、3.5 段在两种 ANSI 设置下都实测过;
  - listagg 有平局的那一条改成 `ORDER BY col2 DESC, col1`,保证结果确定;
  - 末尾切回 `starrocks`。
- **文档**(en/zh/ja):在"4.2 模式的差异"一节新增 listagg/string_agg 条目。
- **撤改项**:P31-67 的 on 串换成收窄后的那一行;新增 P31-70..75。
- **checkstyle**:用仓库 `fe/checkstyle.xml` 跑过，无违规;新增行都不超过 120 字符。
- **撤改检查**:P31-1..75 整体与逐项 off→on 后 sha 不变，所有 off 串唯一，互不为子串。

## 7. 留给 R6

- 原生 `visitLambdaFunctionExpr` 丢掉返回值的问题(open-native,一行修复);
- mode()(含 WITHIN GROUP):StarRocks 没有 mode 聚合;
- listagg 的 OVER / FILTER / BINARY 形态;
- R4 P2 的其余各簇:max_by/min_by 的三参数形式、inline/inline_outer、ilike、transform_values 的各种签名、`!` 的停用等。
