# audit-b3-r7:性能门禁超标格的 BE 根因与改法

分支 `feature/spark-sql-dialect-4.1`,工作树 `port41`,基于 HEAD `175e85bb335`。数据取自 `progress-b3.md` 末尾两条(09:14 N44 重测)。

本轮做了的事：读代码；对 `be/build_Release` 里现有的 `spark_math_functions.cpp.o`(03:00 构建，晚于源码)做 `objdump` 反汇编；用只读 SQL 跑了 `EXPLAIN`。本轮没做的事：没有编译、没有跑测试、没有部署、没有 commit。

改动只落在 Spark 专属文件:`be/src/exprs/spark_math_functions.{h,cpp}`、`be/src/exprs/agg/spark_integer_sum.h`、`be/test/exprs/spark_ansi_functions_test.cpp`。原生文件一个字都没动。

## 0. 计划形状(EXPLAIN,只读)

ANSI 下四格整数查询的计划，和 LEGACY、原生有两处不同:

1. **整数 sum 换成 `spark_sum(x, 1)`**:LEGACY 的整数 sum 保留原生 `sum`,ANSI 换成 `spark_sum(x, 1)`,中间状态是 VARBINARY,累加器是 int128。
2. **参数表达式落在独立的 `1:Project` 节点**:
   - ANSI 计划是 `1:Project` 里 `3 <-> spark_add(a, b, 1)`,`2:AGGREGATE` 里 `spark_sum([3], 1)`;
   - LEGACY 和原生计划里，参数表达式内联在聚合里，形如 `sum(spark_add(a,b,0))`。
   - 原因在 FE:`fe-core/.../rule/tree/ExtractAggregateColumn.java` 的 `hasNonColumnRefParameter` 遇到任何非列引用的聚合参数都会放弃内联,`spark_sum` 的第二个参数是字面量 `1`,于是命中。
   - 这是原生 FE 文件，本轮不改，见第 8 节 D1。表达式本身的开销与它在 PROJECT 还是 AGG 里求值无关;独立节点只多一次按 chunk 的列转交，按经验在 1–3% 以内。

## 1. 各格根因与证据

### 1.1 `ansi:sum_ab`(1.116)、`ansi:case_ab`(1.432):ANSI 整数加减的检查循环没有向量化(P1)

- **反汇编证据**:`binary_integral_arithmetic<TYPE_INT>` 里 LEGACY 循环是 `vpaddd`/`vpsubd`/`vpmulld`,各 12 处。ANSI/TRY 的 phase 1 检查循环是标量的，一次迭代只算一行，大约 11 条指令:`movslq`、`imul`/`add`、两次 `cmp`、`setle`/`setge`、两次 `or`、`mov`,整段没有一条 `vpmovsxdq`/`vpcmpgtq`。`seto` 也没有出现，说明 `__builtin_add_overflow` 已经被常量折叠，阻止向量化的是"int64 加宽 + bool 归约"这种写法。
- **sum_ab**:PROJECT 45.4ms,里面只有 `spark_add(a,b,1)`;原生 PROJECT 只有 5.8ms,因为加法内联进了 AGG。LEGACY 的 `spark_add` 已经向量化，整格比值 0.853。
- **case_ab**:PROJECT 53.6ms,里面是 `a>0`、两次 `spark_add`/`spark_subtract`(ANSI) 和 SelectIf。
  - IF 走的是 eager-first:`evaluate_eager_or_lazy` 先整块求两支，只有出错才退回 lazy;本查询不会溢出，所以不会退回。
  - 每个 chunk 的固定开销包括 `subtree_is_nondeterministic`、`conditional_has_slot_free_raising_branch` 和一次 `FunctionContextErrorSuppression`,合计约几百 ns;每个 driver 约 760 个 chunk,加起来不到 1ms,不是主因。
  - 主因是两支各跑一次上面那个标量检查循环。
- **结论**:两格的 PROJECT 差值，主体是 P1。

### 1.2 `ansi:sum_a`(1.127),以及 sum_ab/case_ab 的 AGG 部分:`spark_sum` 整数单状态循环逐行做 int128 加法(P5)

- `SparkIntegerSumAggregateFunction::update_batch_single_state` 写的是 `sum += (int128)data[i]`。int128 加法不能向量化，每行一对 `add`/`adc`。原生 sum 是向量化的 int64 累加。
- profile 上 AGG 多出的部分:sum_a 约 +11ms;case_ab 约 +10ms(原生 AGG 里还包含内联的 IF,也只有 22.8ms)。

### 1.3 `ansi:gsum`(1.289):`spark_sum` 分组路径的每行开销与状态体积(P6;P7 留待决定)

- `spark_remainder(a, 1000, 1)` 的除数是非零常量，走的路径与模式无关,LEGACY 下也是同一条路径;LEGACY gsum 的比值是 0.994,所以 PROJECT 不是差异来源。
- 差异在 AGG,约 +60ms:
  - **每行重复的固定动作**:包装器 `update_batch` 收集状态指针后，调用嵌套函数的 `AggregateFunctionBatchHelper::update_batch`,后者逐行调 `do_update`。每行都要判断 `mode<0`、调 `ctx->get_num_args()` 分支、做 `down_cast`,再做 int128 加法和 `count++`。
  - **状态体积**:每组的状态是包装器 `{bool is_null}` 加嵌套的 `{int128 sum; int64 count; int8 mode}`。int128 要求 16 字节对齐，合计 48B;原生是 16B。1000 组时,Spark 状态约 48KB,超过 L1d(32KB),原生约 16KB,放得下。
  - **包装器多一遍状态访问**:包装器在交给嵌套函数之前，先对每行的状态写一次 `is_null` 并收集指针，等于多扫一遍状态。

### 1.4 `dec_div`(LEGACY 3.445、ANSI 3.535)

结合 V0–V3 分摊:

- **C:`spark_cast_decimal<BIGINT>`(P2)**:V1 单个 cast 就是 960ms,原生 4ms。V0 有两个 cast,共约 1900ms,所以 V0−V1 的 2100ms 大约是"一个 cast 950ms + 除法约 1100ms"。逐行开销来自四处:
  - `rescale_spark_decimal_int128` 每行都算一次 `INT128_MAX / factor`,负数行还要再算一次 `MIN / factor`。这是 128 位除以运行期变量，每次是一次 `__divti3`,内部两条 `divq`,也就是每行两到四条硬件除法;
  - `ColumnViewer` 每行两次判断;
  - `SparkDecimalColumnBuilder::append` 每行一次 `switch` 和两次 `push_back`;
  - 构建器结尾的 `build`。
- **B:`spark_decimal_divide`(P3)**:快路径里 `dividend / right` 和 `dividend % right` 是两次 libgcc 调用(`__divti3`、`__modti3`)。被除数约为 1e10×1e20 = 1e30,高 64 位约 5.4e10,大于除数(约 1e7),所以每次调用都走两步长除，即每行 4 条 `divq`。此外还有 `ColumnViewer`、构建器逐行 `append`,以及每行一次 `get_scale_factor(result_precision)` 查表。
  - 原生 scale 10 的被除数约 1e20,高位约 5,小于除数，每次调用 1 条 `divq`,两次调用共 2 条。
- **A:nullable 聚合遇 NULL 逐行(已排除)**:与实测一致,V2 去掉 NULL 以后并没有变快，不再处理。

## 2. 改法(文件:行均为改后行号)

### P1 检查循环可向量化

位置:`be/src/exprs/spark_math_functions.cpp:261-334`(`CheckedBinaryKernel`、`binary_integral_loop_checked`)。

做法:phase 1 不再写成 int64 加宽加 bool 归约，改成按通道宽度累计一个溢出字，归约只剩按位 OR:

- **TINYINT/SMALLINT**:在 int32 里算出精确值(16 位乘 16 位也放得下),溢出字是 `v ^ sign_extend(narrow(v))`。
- **INT/BIGINT 的加减**:先按补码回绕算出结果，溢出字是 `(a^r)&(b^r)`(加法)或 `(a^b)&(a^r)`(减法),溢出看符号位。
- **INT 乘**:用 int64 精确乘积，溢出字是 `v ^ sign_extend(int32(v))`。
- **BIGINT 乘**:保留 `__builtin_mul_overflow`,不在门禁路径上。

写入的值仍然是回绕结果，与原来 `static_cast<T>(int64 value)` 逐位相同。phase 2(`binary_integral_handle_overflow`,仍用 `integral_op_overflowed` 精确判定行)不变，因此以下行为不变:

- ANSI 报第一行溢出、错误类和文本不变;
- TRY 把溢出行置 NULL;
- NULL 行背后的溢出值不报错。

另外，在局部指针上加了 `__restrict` 并把常量提到循环外，省掉向量循环前的别名检查。

### P2 `spark_cast_decimal` 整列化

位置:`spark_math_functions.cpp:987-1048`(`SparkRescalePlan` 与内联 `rescale_spark_decimal_int128`)、`:1510-1590`(`cast_bigint_to_decimal_batch`)、`:2000`、`:2017-2048`(分派)。

- **BIGINT 源走整列路径**:列不是常量时，按目标族(DECIMAL32/64/128)整列处理。
  - 范围判定改写成 `|v| < 10^(p-s)`,与原来"先放大再比 `10^p`"严格等价，因为 v 是整数;这样判定时既不用乘法，也不用 int128 除法。
  - 精度在 18 位以内用 int64 计算，以上用 int128。
  - 越界行的乘积用无符号回绕计算，避免有符号溢出 UB。
  - 分两段:phase 1 写出全部行并 OR 一个标志;phase 2 只在标志被置位时进入。LEGACY/TRY 把越界行置 NULL;ANSI 跳过 NULL 行，对第一行非 NULL 越界值报错，文本与逐行路径完全相同。
- **常量参数保留逐行路径**:逐行路径和 DECIMAL128 源一样改用 `SparkRescalePlan`:`INT128_MAX/factor`、`MIN/factor` 和 `half` 每次调用只算一次。
- **人提出的 4 条要求，逐条落实**:
  - 溢出界限挪到循环外：已做;
  - 函数内联：已做(`ALWAYS_INLINE`);
  - 按目标精度在 int64 和 int128 之间选：已做;
  - 整列处理，不再每行 append:已做(BIGINT 源)。
- **为什么不直接复用原生 `DecimalV3Cast`**:
  - 带检查的 `from_integer`/`scale_up` 只检查族类型本身(int32/int64/int128)是否溢出，不检查精度。例如 `10^14` 转 `DECIMAL(18,4)` 得 `10^18`,原生能放进 int64,Spark 判为越界;
  - 不带检查的形式对越界行做有符号乘法，有 UB;
  - 原生的报错形式也不同:`std::overflow_error` 或置 NULL,而不是 `[NUMERIC_VALUE_OUT_OF_RANGE]`。
  - 所以只复用了它的计算方式(整列、按族宽度计算),没有复用函数本身。

### P3 除法：商与余数一次算出，整列化

位置:`spark_math_functions.cpp:1193-1245`(`spark_udiv128by64`、`spark_divmod_int128`)、`:1265-1279`(快路径)、`:1308-1376`(`decimal_arithmetic_batch`)、`:1399-1423`(分派)。

- **`spark_divmod_int128`**:先取两数的 uint128 绝对值:
  - |b| 在 64 位以内时:
    - |a| 的高位为 0:做一次 64/64 除法;
    - 高位小于 |b|,即商能放进 64 位：做一条 `divq`;
    - 否则做一次 64/64 除法求高位商，再做一条 `divq` 求低位商;
  - |b| 超过 64 位：交给编译器做 128 位除法，余数用 `a − q·b` 求出，不再调一次 `%`。
  - 商和余数的取负在 uint128 里做,`INT128_MIN/1` 也不会溢出。
  - 前置条件:`b≠0`,且不是 `MIN/−1`。快路径本来就排除了 MIN 操作数，并且 |dividend| ≤ INT128_MAX,两条都满足。
  - x86-64 用内联 `divq`(做法同 libdivide 的 `128_div_64_to_64`,即 Knuth D 的单步);其他平台回退到编译器的 128 位除法，结果相同，只是慢一些。
- **`decimal_divide_row` 快路径改用它**:`10^result_precision` 预先放进 plan 的 `result_limit`,不再每行查表。
- **`spark_decimal_add/subtract/multiply/divide` 结果族为 DECIMAL128 时走整列循环**:直接读写原始数组，不再用 `ColumnViewer`/构建器;错误的类别、文本和行序都与逐行循环相同。
  - DECIMAL32/64 结果族(如 `decimal(8,6)`)仍走原循环;
  - 原来在 only-null 判断之前就构造的构建器，挪进了各自的分支，不再白分配。
- **人的第 2 条(用 `q = a/b`、`r = a − q·b`)**:已采用。
- **人的第 3 条(divq)**:已采用，但只覆盖"商放得进 64 位"这一档。dec_div 的商约 1e23,放不进 64 位，走的是"64/64 + divq"两步，硬件除法 2 次;原来是 4 次，原生也是 2 次。

### P4 int256 路径只在真溢出时进入(核对结论)

- 快路径的条件是 `shift ≤ 38`、`left,right ≠ MIN`、`|left| ≤ INT128_MAX/10^shift`。不满足这些条件，就是被除数放大后真的超出 int128,或 shift 超过 38,这时才进 int256。
- 例外:`shift < 0`(结果 scale 小于 `left_scale − right_scale`)时一律走 int256,哪怕用 128 位也算得下。按 `make_decimal_arithmetic_plan` 的注释,Spark 的结果类型不会出现这种情况，门禁也不经过这里，所以本轮不改。
- add/subtract/multiply 一律在 int256 里算(`decimal_add_subtract_multiply`),但 FE 只在结果超过 38 位时才路由到这里，不在门禁路径上。

### P5 `spark_sum` 整数单状态与窗口帧：在 int64 通道里累加

位置:`be/src/exprs/agg/spark_integer_sum.h:121-211`(`sum_range`、`update_batch_single_state`、`update_batch_single_state_with_frame`)。

- 窄类型(TINYINT/SMALLINT/INT)每 2^31 行一块，在 int64 里累加，每块结果加进 int128。
- BIGINT 拆成算术高半(int32)和低半(uint32)分别累加，按 `high·2^32 + low` 在 int128 里合并;在 2^31 行一块的前提下，两个通道都不会溢出。
- 结果与逐行 int128 累加逐位相同，因此最终溢出的判定(LEGACY 回绕、ANSI 报错、TRY 置 NULL)和"中途越界但最终落回范围"的行为都不变。

### P6 `spark_sum` 整数分组路径：每批只读一次模式

位置:`spark_integer_sum.h:172-192`(新增 `update_batch` override)。

- 每批只读一次模式;循环里只剩"首次写入 mode、`count++`、int128 加法"三件事。
- 不再逐行判断 `get_num_args`、做 `down_cast` 和取 `immutable_data()`。

### P7(未做，列为决定项 D2):压缩分组状态，去掉包装器多出的一遍

- 状态改为 `{uint64 lo; int64 hi; int64 count; int8 mode}`,对齐到 8,包装后 40B;现在是 48B。
- 包装器 `update_batch` 不再用指针缓冲，改成把 `state_offset + 嵌套偏移` 直接交给嵌套函数的 `update_batch`。
- 这样会改动序列化以外的所有状态访问点，还会推翻 `SparkSumAggregateTest.groupedBatchReusesItsStateBuffer` 锁住的缓冲行为，风险和改动面都比 P1–P6 大。建议先测 P6 的效果，再决定。

### 不采用:降低结果小数位(人的第 5 条)

降低结果小数位违反 Spark 的 `DecimalType.adjustPrecisionScale`(结果是 `decimal(38,20)`),会改变结果值，不采用。

## 3. 新增 gtest 与取红方法

全部放在 `be/test/exprs/spark_ansi_functions_test.cpp` 末尾，套件名 `SparkAnsiPerfPathTest`,会被现有过滤器 `SparkAnsi*` 选中。

整列路径加了两个只在 BE_TEST 下存在的计数器:`spark_cast_decimal_batch_count()` 和 `spark_decimal_arithmetic_batch_count()`,定义在 `spark_math_functions.h`。

| 用例 | 锁住什么 | 取红 |
|---|---|---|
| `checkedIntegralKernelMatchesTheExactResult` | TINYINT 的 65536 对全量；SMALLINT/INT/BIGINT 的溢出边界(MIN、MIN+1、MAX、MAX−1、两个 1/2 点、√MAX 附近);每种都覆盖 + − ×、LEGACY 回绕、TRY 置 NULL、ANSI 的合法行和错误类(窄类型 `BINARY_ARITHMETIC_OVERFLOW`),以及右操作数为常量的形状 | 这是等价重写的特征测试，改前改后都绿;用变异取红：把减法字换成加法字，或去掉窄类型字里的 `^ static_cast<int32_t>(r)`,`MIN−1`、`127+1`、`0−MIN` 这几行会失败 |
| `checkedIntegralKernelIgnoresTheOverflowBehindANull` | NULL 行背后藏着 `INT_MAX+1`:ANSI 不报错,TRY 不多出 NULL | 变异：把 phase 2 的 NULL 跳过去掉 |
| `castBigintToDecimalBatchMatchesTheRowWisePath` | 9 组 (p,s),从 (4,4)、(38,38) 到 (38,19);检查:`±(10^(p−s)−1)`、`±10^(p−s)`、INT64_MIN/MAX、NULL 背后藏越界值;与常量参数走的逐行路径逐行相等;结果族的宽度(4/8/16 字节);ANSI 第一行非 NULL 越界值的报错文本与逐行路径完全相同;文本本身 `100000000000000 cannot be represented as Decimal(18, 4)` | **红(未实现)**:先落计数器和用例，把分派块跳过，计数器为 0,`EXPECT_EQ(1, ...)` 失败;接上分派后变绿。另有变异:`v <= -bound` 改成 `<`,`−10^(p−s)` 那行失败 |
| `decimalDivideFusedDivmodMatchesTheExactQuotient` | 以 int256 精确算出再 HALF_UP 的结果作参照，覆盖:商为 `2^64−1`/`2^64`(高位等于除数)、负除数与负被除数、128 位除数、`INT128_MIN+1`(快路径)、`INT128_MIN`(int256 路径)、HALF_UP 平局、`10^38−1`/`10^38` 的精度边界;ANSI 先遇到越界、后遇到除零时报 `NUMERIC_VALUE_OUT_OF_RANGE`,反过来报 `DIVIDE_BY_ZERO`;dec_div 形状(18,4)/(18,4)→(38,20) 的全部值对，以及 2/3 得 `0.66666666666666666667` | **红(未实现)**:分派跳过时计数器为 0。变异:`spark_divmod_int128` 漏掉低位 divq,或余数取除数的符号，`2^64` 和负数行会失败 |
| `decimalAddSubtractMultiplyBatchMatchesTheRowWisePath` | + − × 的整列路径与 DECIMAL64 族逐行路径的值、NULL 一致 | **红(未实现)**:计数器为 0 |
| `integerSumInt64LanesKeepTheExactSum` | BIGINT/INT/SMALLINT/TINYINT 的单状态和窗口帧;覆盖:中途越界但最终回到范围、最终越界(LEGACY 回绕、ANSI `ARITHMETIC_OVERFLOW`、TRY 置 NULL)、负数高半、4096×INT32_MIN | 变异：高半写成 `x >> 31`,或合并时漏乘 `2^32`,或窄类型在 int32 里累加 |
| `integerSumGroupedBatchReadsTheModeOnce` | 4 组(含 1 个溢出组和 1 个空组)的分组 `update_batch`:各组精确和、空组为 NULL、溢出组按模式处理 | 变异：删掉 `count++`(所有组都变成 NULL),或不写 mode(ANSI 溢出按 LEGACY 回绕) |

性能不写单测。验证 P1 向量化的办法见 4.3 节(反汇编),不依赖墙钟时间。

## 4. 给实施者的指令

### 4.1 编译与 L0

- 用 BE 的 UT 构建，过滤器用 `audit-b3-r3-flaky.md` 第 77 行那份扩充版。`SparkAnsi*` 已经覆盖新用例，再加上 `SparkSumAggregateTest.*`,P6 会经过包装器的分组路径:

```
./run-be-ut.sh -j 32 --gtest_filter='SparkAnsi*:SparkSplitPartTest.*:SparkSelectiveEvalTest.*:SparkSumAggregateTest.*:SparkAvg*:SparkStringFunctionsTest.*:SparkSplitTest.*:SparkDateFunctionsTest.*:SparkDateFunctionsNoStateTest.*:SparkPmodTest.*:SparkDecimalToIntegralTest.*:SparkMathShiftTest.*:SparkCeilFloorTest.*:SparkNumberFormatTest.*:AggregateTest.*:VectorizedCaseExprTest.*:VectorizedConditionExprTest.*:VectorizedCompoundPredicateTest.*:ArrayElementExprTest.*:VecMathFunctionsTest.*'
```

- 稳定性：按 r3 的做法，在 `starrocks_test` 上加 `--gtest_repeat=20 --gtest_shuffle`,贴出 seed,失败数必须为 0。
- 取红：按第 3 节的表做。计数器类的三条：先把分派块临时改成 `if (false && ...)`,贴出失败输出，再恢复;变异类的各做一条，贴出失败输出后撤回。

### 4.2 Release 构建与部署

- BE Release 构建只编译受影响的目标。
- 拷贝 `starrocks_be`,核对 sha256,确认 BE 进程的启动时间晚于制品时间。

### 4.3 向量化核对(不靠墙钟)

```
cd be/build_Release/src/exprs/CMakeFiles/Exprs.dir
S=$(nm spark_math_functions.cpp.o | grep -E "binary_integral_arithmeticILNS_11LogicalTypeE5E" | awk '{print $3}' | head -1)
objdump -d --no-show-raw-insn --disassemble=$S spark_math_functions.cpp.o | awk -F'\t' 'NF>=2{split($2,a," ");print a[1]}' | sort | uniq -c | sort -rn | grep -E "vpxor|vpand|vpor|vpaddd|vpsubd|vpmovsxdq|setle|setge"
```

- 期望:`vpxor`/`vpand`/`vpor` 出现;`setle`/`setge` 从 18 降到 0,或只剩 phase 2 里的少数。
- 如果检查循环仍然是标量，先停下来回报，不要去测性能。

### 4.4 性能测量

- 按 N44 的方法：空闲窗口,`vmstat` 空闲 ≥97%,期间无构建和测试。
- 运行 `/home/app/.claude/jobs/07b0d41c/tmp/b3-gate21b.py`:先跑 `b3-v-split.py` 的 V0–V3,再跑 14 格 × 21 轮交替，取 profile `ExecutionTime` 的中位数。
- 同时记录超标格的 `ANALYZE PROFILE` 里 PROJECT 和 AGGREGATION 的耗时。
- 核对每格的 `sql_dialect` 和 `spark_` 函数出现次数。

## 5. 预估比值(改后)

| 格 | 现值 | 预估 | 依据 |
|---|---|---|---|
| ansi:sum_ab | 1.116 | 0.95–1.02 | P1 让 PROJECT 从约 45ms 降到 LEGACY 循环的量级(约 8–12ms),P5 让 AGG 降到约 30ms;独立 Project 节点的残余小于 3% |
| ansi:sum_a | 1.127 | 0.99–1.02 | P5 消除 AGG 多出的约 11ms |
| ansi:case_ab | 1.432 | 1.00–1.08 | 两个分支都走向量化检查(P1),AGG 用 P5;残余是 eager 包装的每 chunk 开销和独立 Project 节点 |
| ansi:gsum | 1.289 | 1.12–1.22 | P6 只去掉每行的分支和重复派生;48B 状态和包装器多出的一遍还在，要到 1.05 需要 P7 |
| legacy/ansi:dec_div | 3.45/3.54 | 0.95–1.15 | 两个 cast 从约 1900ms 降到约 10ms(P2);除法的硬件除法从 4 次降到 2 次，并且不再逐行 append(P3),约 1100ms 降到约 600–750ms;原生 V0 为 904ms |
| 其余 9 格 | ≤1.007 | 不变或略降 | LEGACY 整数 sum 走原生，不受影响 |

dec_div 的**固有成本**是 R1 带来的:结果 scale 20,被除数要乘 10^20,商约 1e23,超过 2^64,每行至少需要两次硬件除法(一次 64/64、一次 128/64)。

- 原生 scale 10 的商约 1e13,只需一条 `divq`,但它调了 `/` 和 `%` 两次，合计也是两条。
- 所以去不掉的那部分，只剩"128/64 商取满 64 位比商只有 44 位时慢"这一点。在本机 Skylake-SP(Xeon 4110)上 `div r64` 的延迟是 35–88 周期，按估计每行多 10–25 周期，折合整格 +0–10%。
- 如果实测在 1.05–1.15 之间，就是这一项,R1 的语义不变它就去不掉。不能靠降 scale 来消除，见第 5 条"不采用"。
- 这里没有走 int256:快路径只在被除数放大后真的超出 int128 时才进 int256。

## 6. 语义保证清单

全部改动都保持以下几点不变:

- 结果类型、族宽度、数值(含回绕值、HALF_UP);
- 哪些行为 NULL;
- ANSI 的错误类、错误文本，以及报错的行序(第一行非 NULL 的违规行);
- TRY 返回 NULL;
- LEGACY 的回绕和置 NULL;
- 原生函数和原生文件(第 0 节的 FE 规则没动)。

## 7. 改动文件

- `be/src/exprs/spark_math_functions.cpp`:P1、P2、P3、P4 核对
- `be/src/exprs/spark_math_functions.h`:两个 BE_TEST 计数器，补了 `<cstdint>`
- `be/src/exprs/agg/spark_integer_sum.h`:P5、P6
- `be/test/exprs/spark_ansi_functions_test.cpp`:7 条 `SparkAnsiPerfPathTest`,补了 `types/int256.h`

## 8. 需要决定的事

1. **D1(FE,原生文件)**:`ExtractAggregateColumn.hasNonColumnRefParameter` 是否给常量参数(Spark 的 eval_mode 字面量)放行，让 ANSI 的 `spark_sum(expr, 1)` 也像原生那样把参数表达式内联进聚合?
   - 改了会影响所有带字面量参数的原生聚合的计划，例如 `percentile_approx(x, 0.5)`,违反"原生文件只允许已有钩子"的边界。
   - 建议先不改，测完 P1–P6 再看 sum_ab、case_ab 的残差。
2. **D2(BE)**:gsum 如果仍然高于 1.05,是否做 P7(压缩 `spark_sum` 整数状态，包装器去掉指针缓冲)?
   - 要改状态布局，还要改写 `SparkSumAggregateTest.groupedBatchReusesItsStateBuffer` 的断言。
   - 也可以接受 gsum 的残差，记入已知边界。
3. **D3**:dec_div 如果实测落在 1.05–1.15,是否接受为 R1 的固有成本(第 5 节),门禁对该格放宽，或单独标注?
