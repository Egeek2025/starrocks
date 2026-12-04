# BE 侧 Spark 对齐的隔离方案(方案讨论，未定)

2026-11-13 人问:BE 侵入是否过高，能否设一个 Spark 对齐的总入口，方便升级。基线 19dcb0cfb24(上游 4.1),含一期提交与二期第 3+4 批未提交改动。

## 现状分三类
- A 纯新增文件(约 1.3 万行):spark_*_functions、glbk_*、java_double_to_string、spark_sum/avg/percentile、spark_errors.h、selective_eval.h 等。升级几乎不冲突。
- B 追加进原生文件的 Spark 函数体与注册(约 1000 行):math_functions.cpp/.h +648(spark_pmod、ceil/floor 等)、string_functions +108、split_part +92、array_agg.h +131、aggregate_factory/resolver +132、aggregator.cpp 的可空名单 +3、gen_functions.py、functions.py +320、Exprs.thrift +10、CMakeLists。
- C 改原生执行语义的钩子(约 800 行):expr.h/.cpp +64(may_raise_error)、case_expr +223、compound_predicate +123、condition_expr +217(惰性求值)、array_element_expr +167/-52。

## 方案
1. 只搬 B:函数体搬进 be/src/exprs/spark/,原生文件只留注册行;functions.py 的 Spark 段拆成 spark_functions.py 由 gen_functions 引入;聚合注册收成一个 register_spark_aggregates()。机械重构、不改语义，回归靠现有 gtest 和 harness。
2. B + C 改成"一行钩子 + 外置实现":原生 CASE/AND/OR/IF/COALESCE 里只留 `if (may_raise_error()) return spark::lazy_eval_xxx(this, ctx, chunk);`,算法放进 spark/lazy_eval.cpp(需要 friend 或公开几个成员访问器);array_element 的越界检查同样外置。原生文件改动从约 1800 行降到约 100 行。
3. C 改为专用节点:FE 在含报错函数时把条件表达式改写成 spark_case/spark_if 等新表达式节点，原生条件类完全不动。代价是新增 TExprNodeType、Expr::create 分支，还要重新接 JIT 排除、常量折叠和优化器规则;thrift 枚举反而成了新冲突点，FE 侧改动更大。

倾向方案 2:收益最大，语义不变，可以单独成批，放在第 3+4 批验收之后、第 5 批之前或与第 5 批并行。可能报错属性那 17 行和 Expr 基类的钩子，任何方案都绕不开。

## 补充:守卫段失去存储层下推的解法(2026-11-13 讨论)
- 现状:`PlanFragmentBuilder.extractConjunctsForOlapScan` 把 [首个报错项前一项 .. 末个报错项] 合成一个 AND。原因是 BE `ExecNode::eval_conjuncts`(非 eager 路径)对每个合取项都在整个 chunk 上求值、最后合并 filter,单独的报错项会看到被守卫排除的行。
- 解法 A(守卫复制):合并的 AND 照留，另把段内不含报错函数的合取项(守卫)各复制一份，作为独立合取项交给扫描。不含报错函数的谓词在存储层精确过滤，只会提前去掉守卫本来就要排除的行，语义不变;守卫不能下推时由合并的 AND 兜底。代价是守卫多算一遍(便宜)。纯 FE 改动，可以放进 Spark 包。
- 解法 B(逐项过滤):BE 在有合取项 may_raise_error 时，改为逐个求值、每算完一项就过滤 chunk,不再需要合并。好处是覆盖所有扫描(含 Hive/Iceberg);代价是原生 ExecNode 多一个钩子，且文件读取器(parquet 延迟物化)有自己的谓词求值顺序，要逐个核对。
- 两种都绕不开的边界：合取项顺序由优化器决定，可能不再是用户写的顺序。可以考虑把段扩到 [0 .. 末个报错项],配合 A 不损失下推。
- 倾向 A,随隔离那批一起做。

## 评估:方案 2 + 解法 A 覆盖所有扫描 + 原生方言全量回归，放第 5 批(2026-11-13)
- 规模事实:PlanFragmentBuilder 有 19 个扫描接入点;fe-core 测试类 1923 个，BE 测试文件 734 个,test/sql 用例 1326 个(需要集群，部分依赖存算分离、外部目录等组件)。
- 倾向拆成两批:
  - 5a:隔离重构(方案 2)和解法 A。两者都改条件求值和扫描，解法 A 直接落在新的 Spark 包里。门禁：现有测试一条不改并全绿，harness 结果和重构前逐条相同，性能退化不超过 2%,外表短路和守卫下推各自有专门用例。
  - 5b:视图固化、docs/en、四组 harness 全量、原生方言全量回归(放在最终代码上只跑一次)。
- 原生回归要按差异比对：同一环境下基线(上游 19dcb0cfb24)和分支各跑一次，只看分支独有的失败;test/sql 先跑分支，失败项再回基线复核。
- 待人定：重构是否把一期的原生改动一并收进来;数组下标用改写还是钩子;test/sql 跑哪些子集;拆 5a/5b。
