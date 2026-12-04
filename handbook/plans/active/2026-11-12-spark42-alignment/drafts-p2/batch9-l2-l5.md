# 第 9 批施工说明:L5 下推守卫(9a)与 L2 舍入函数(9b)

需求负责人 2026-11-20 写，基线 HEAD `816c3ff363c`。hpdev 集群上部署的 g1fix 就是这个 HEAD 的制品。

方案调研、实测原文和复现见 `research-l2-l5/README.md`。

## 0 已定事项(人原话)

- "都用方案 A":
  - 9a:在原生聚合下推的判定里加一行钩子;
  - 9b:新增 BE 舍入内核,FE 把 bround、ceil/floor(x, s) 映射过去。
- round(DOUBLE, d) **一起改到新内核**(人在 2026-11-20 的选择题里选了"一起改")。改后和 Spark 一致，例如 `round(0.285d,2)` = 0.29。docs/en 要写明这是行为变化。
- 不 push。本批跑完后再问人。

## 1 9a:可能报错的参数不随聚合下推

### 问题

下面的现象已在 hpdev g1fix 上复现：强制下推(`cbo_push_down_aggregate_mode=1`),并关掉运行时过滤器(`runtime_join_filter_push_down_limit=0; enable_global_runtime_filter=false`)。

- `select d.k, max(cast(f.s as int)) from f join d on f.k = d.k group by d.k`:ANSI 下报 `[CAST_INVALID_INPUT]`,而 'x' 这一行本来会被 join 滤掉;真 Spark 4.2 ANSI 返回 `1, 5`。
- `min(...)`、`max(f.k + cast(f.s as int))` 同样会报错。
- 下推默认值是 0(auto),所以默认设置下也可能出现。

### 要求

- 位置:`PushDownAggregateCollector`。在决定下推的地方加**一行**钩子，调用 Spark 包里的新方法(放在 `SparkDialectHooks` 或同包的新类里，由审计代理定)。
- **判定**:要被移到 join 之下的表达式里，只要含有 `SparkRaisingFunctions.containsRaisingFunction(ScalarOperator)` 认定的函数，就不下推。要检查的表达式包括:
  - 聚合参数(投影已经由 `aggRewriteMap` 内联);
  - 分组键;
  - CASE/IF 改写时被移下去的分支和条件。
- **范围**:
  - 白名单里的全部聚合(max、min、sum、HLL、bitmap、percentile);
  - 同一个收集器的其他调用方(`SemiJoinDeduplicateRule`)也要覆盖。
- **不变**:
  - 原生语句(没有 `spark_*` 可报错函数)的计划逐字节不变;
  - Spark LEGACY 下不报错的函数不受影响，照常下推;
  - 第 6 批 sum/avg 的 P4 守卫保留，不在本批统一。
- **不改**:原生优化器文件除这一行钩子外 0 行改动。钩子要写理由注释，符合 5a 规则。

### 测试(先写，撤改后必须变红)

- **FE 计划测试**(强制下推，ANSI):
  - `max(cast(s as int))`、`min(...)`、`max(k + cast(s as int))`:可报错的投影不出现在 join 之下;
  - CASE/IF 的 then 分支里有可报错函数时，同样不下推;
  - 对照：同一查询在 LEGACY 下照常下推;原生方言照常下推;
  - 对照：参数不含可报错函数的 ANSI 查询照常下推。
- **test/sql** `test_spark_b9_agg_pushdown`:
  - 用复现里的两张表，强制下推并关掉运行时过滤器;
  - ANSI 下返回 `1, 5` 和 `1, 6`;
  - WHERE 里的 `cast(f.s as int) > 0` 照常报 `CAST_INVALID_INPUT`(真 Spark 也报，见 research 的 p3)。

## 2 9b:bround、ceil/floor(x, s)、round(DOUBLE/FLOAT, d)

期望值都是需求负责人在真 Spark 3.5.2 与 4.2.0、ANSI 开关两种模式下实测的，见 `b9/spark-expected.md`。四份输出除报错文本外逐行相同。

### R1 BE 内核(放在 Spark 文件里，例如 `spark_native_math_functions.cpp` 或 `spark_math_functions.cpp`,由审计代理定)

- 把已有的 `spark_decimal_round_one<ceiling>` 推广为四种舍入方式:HALF_UP、HALF_EVEN、CEILING、FLOOR。新函数在 `gensrc/script/spark_functions.py` 登记，取新的 ID 段。
- 新增或推广以下几种:
  - DECIMAL:`spark_decimal_round(DECIMAL128 v, INT scale, TINYINT mode)`,返回 DECIMAL128,类型由 FE 定;
  - DOUBLE/FLOAT:先取 Spark 的十进制表示(`BigDecimal(d)`,即 `Double.toString` 的最短表示;FLOAT 先转成 double),再按 mode 舍入，结果还是 double(或 float);NaN、±Infinity 原样返回;
  - 整数：已有的 `spark_round<T>` 加 mode(或新增一个名字)。溢出行为不变:LEGACY 回绕,ANSI 报 `ARITHMETIC_OVERFLOW`,TRY 返回 NULL。
- BE 单测：每种 mode × 每种输入类型的边界：恰好一半、负数、负 scale、scale 大于原 scale、精度 38、溢出。

### R2 FE 映射(只改 Spark 包)

- **bround(x[, d])**:类型规则和 round 相同(第 8 批 `castDecimalRound` 那套):
  - DECIMAL 输入走 `spark_decimal_round(mode=HALF_EVEN)`,外面包显式 CAST 固定 Spark 类型;
  - 整数保持原类型;
  - DOUBLE/FLOAT 保持原类型。
  - 从 `SparkFunctionCatalog` 的"不支持"名单里去掉 bround。
- **ceil/floor/ceiling(x, s)**:
  - 先把 x 按 Spark 隐式规则转成 DECIMAL:int 转 (10,0)、tinyint 转 (3,0)、bigint 转 (20,0)、double 和 float 转 (30,15)。double 越界时,LEGACY 返回 NULL,ANSI 报 `NUMERIC_VALUE_OUT_OF_RANGE`,即沿用现有 Spark CAST 的行为;
  - 再调 `spark_decimal_round(mode=CEILING/FLOOR)`,返回类型按 `RoundBase` 规则定，用显式 CAST 固定;
  - scale 不是可折叠的非 NULL INT 时，报 `NON_FOLDABLE_ARGUMENT`;
  - 去掉 `SparkMathAggFunctions` 第 156–158 行的显式拒绝。
- **round(DOUBLE/FLOAT, d)**:
  - 两个参数的形式改走新内核(mode=HALF_UP);
  - 一个参数的 `round(double)` 现在走原生 `round(x, 0)`,也改走新内核，保证 0.5 的十进制边界一致;
  - DECIMAL 和整数的 round 路径不变。
- **视图**:新形状在视图里的类型和值要与直接查询一致。沿用第 7、8 批的显式 CAST 或 `storedCastTo`,由审计代理选并写理由。
- **统计**:`SparkStatisticsEquivalents` 里 `SPARK_ROUND` 那一支，对新函数给出等价的统计，避免计划退化，至少不比改前差。

### R3 文档(docs/en)

- 函数表补上 bround、ceil/floor(x, s);
- 写明 round(DOUBLE, d) 改为按十进制表示舍入，这是行为变化，并给一个例子;
- 已知差异表里删掉 L2 对应的条目(如果有)。

### 测试(先写，撤改后必须变红)

- **FE**:类型断言(typeof)、非可折叠 scale 的报错、视图类型断言(LEGACY 和 ANSI)。
- **BE**:R1 的单测。
- **test/sql** `test_spark_b9_rounding`:把 `b9/spark-expected.md` 的表在 LEGACY 和 ANSI 下各跑一遍，包括报错的几条。
- **撤改脚本**:`plan-audit/toggle-fixes-h.py`。
  - 9a 和 9b 各自分项(H1、H2…),`cycle.sh revert`、`revert-be` 都要能单独撤;
  - `cycle.sh` 的 PREFIXES 和 off/on 调用要加上 `-h`,由审计代理改，参照第 6 批改 `-e` 的方式。

## 3 分工与顺序

1. **审计代理**(Opus medium,疑难代码，见人 2026-11-14 的规定):
   - 写 9a、9b 的代码、测试、文档、`toggle-fixes-h.py`,以及 `cycle.sh` 的扩展;
   - 交付 `audit-b9.md`,最后一节是实施者清单;
   - 不编译，不提交。
2. **实施者**:清单顺序同第 8 批：
   1. sync;
   2. revert / revert-be(先红);
   3. fe-ut、be-ut;
   4. wide;
   5. checkstyle;
   6. `build h1fix`;
   7. 待部署确认;
   8. deploy;
   9. test/sql(b9 两个，加上 b6、b7、b8、view_freeze 回归);
   10. harness 四组;
   11. TPC-DS:`run-all.sh` 只跑 v2 的三种模式与真 Spark 对比，看 q 级不一致仍为 0、耗时没有退化;
   12. 拆分提交(9a、9b、文档各自成提交),不 push。
3. **需求负责人**:审查，并在集群和真 Spark 上抽测。

## 4 验收

- 第 1、2 节的测试全部先红后绿;
- 原生方言计划不变(`SparkDialectHooksGateTest` 一类的门禁照常通过);
- harness 新增的不一致为 0;
- TPC-DS 对真 Spark 的不一致为 0,Spark 方言耗时与 run5(1.045 倍)相比没有退化;
- `b9/spark-expected.md` 的每一格在集群上都与 Spark 相同。

## 5 追加:L9 报错偶发丢失(2026-11-20 人定"改原生两处")

- **根因**:诊断见 `notes-b9.md` 的 N15、N16。上游原生代码有数据竞争：查询报错后，`StmtExecutor` 在错误分支里调 `Tracers.toRuntimeProfile`,读 `TimeWatcher`;这个读取没加锁，而 `query-deploy` 线程上的 `DeployScanRangesTask` 正在 `mergeFrom` 同一个 TimeWatcher。读取抛出的异常盖住了原来的报错，客户端看到的是 `Unknown error` 或 `Index N out of bounds`。
- **修复**(人在选择题里选了"改原生两处",放在单独的 [BugFix] 提交里):
  - A:`TimeWatcher.getAllTimerWithOrder()`、`getTimer()` 加 `synchronized`;
  - B:`StmtExecutor` 错误分支里生成 planner profile 的那一段用 try/catch 包住，异常只记日志，不再盖住原报错。
- **测试**(先红后绿):
  - `TimeWatcherTest`:并发 merge 和读取，撤掉 A 后要能变红;
  - `StmtExecutor` 层：让 `toRuntimeProfile` 抛异常，断言客户端拿到的仍是原报错，撤掉 B 后变红;
  - 修好以后，test/sql 和 harness 不再出现 `Unknown error`。
