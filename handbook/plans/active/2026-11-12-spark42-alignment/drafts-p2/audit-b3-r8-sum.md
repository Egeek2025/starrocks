# audit-b3-r8:`spark_sum` 整数分组状态按输入类型拆分(方案 C)

分支 `feature/spark-sql-dialect-4.1`,工作树 `port41`。开工时 HEAD 是 `175e85bb335`,r7 还没提交(工作树里 `spark_integer_sum.h`、`spark_ansi_functions_test.cpp` 等带着 r7 的改动)。所以本轮没碰工作树源码，改动做在临时副本上，交付的是补丁:

- 补丁:`drafts-p2/patch-b3-r8-sum.diff`(sha256 `c46d12fa…`,5 个文件)。
- 已用 `git apply --check` 在 r7 工作树状态上验证可以干净应用。r7 提交以后，这 5 个文件的内容不变，同一个补丁照样能应用。
- 本轮没有编译、没有跑测试、没有部署、没有 commit。唯一跑过的是一段 Python 模型(见 §1.4),对进位算法做随机核对：在 int128 参照下做了 2 万次随机游走，每次 50 步，全部一致。

## 1. 设计和等价性论证

### 1.1 状态按输入类型分开

- **BIGINT 输入**:`SparkIntegerSumAggregateState {int128 sum; int64 count; int8 mode}` 一个字节都没改。
- **TINYINT/SMALLINT/INT 输入**:新增 `SparkNarrowIntegerSumAggregateState {int64 lo; int64 count; int32 hi; int8 mode}`。精确和定义为 **S = hi·2^64 + lo**,lo 按有符号 int64 解释。
- **选型**:`SparkIntegerSumState<LT> = conditional_t<LT == BIGINT, 旧状态, 窄状态>`。
- **统一接口**:函数里所有读写状态的地方都改成调用 6 个按状态类型重载的函数，两种状态各有一套:
  - `exact`:取精确和;
  - `assign`:赋值;
  - `add` / `subtract`:逐行加减;
  - `overflowed`:是否超出 long;
  - `wrapped`:按 2^64 取模后的 long。

  BIGINT 的那套重载就是原来的 int128 运算，逐字等价。

### 1.2 窄状态与 int128 精确和完全一致

这里的精确兜底没有用"行数少于 2^32"那条路。原因是那条路要靠 count 推出界，而 merge、构造状态、撤回都会让这个推理变复杂。改用**逐行带进位的 int64 加法**,不论行数多少都精确。人允许用"其他精确的兜底"替代，下面给出证明。

1. **表示是唯一的**:lo 是 S 对 2^64 取模后落在 [−2^63, 2^63) 的余数,hi = (S − lo)/2^64。同一个 S 只有一种 (lo, hi),和它是经过什么运算得到的无关。所以只要每个操作都把 S 算对，状态就和 int128 状态一一对应。
2. **逐行加法**:`__builtin_add_overflow(lo, x, &r)`。lo + x 的真值落在 (−2^64, 2^64) 内:
   - 向上越界时，只可能是 x>0,存下的 r 等于真值 − 2^64,于是 hi+1;
   - 向下越界时，只可能是 x<0,r 等于真值 + 2^64,于是 hi−1;
   - 两种情况下 S 都恰好增加 x。
3. **逐行减法**(窗口撤回):`__builtin_sub_overflow`。只有 x<0 会向上越界(hi+1),只有 x>0 会向下越界(hi−1)。
4. **整块加法**:单状态路径和窗口帧路径沿用 r7 P5 的 `sum_range`。它每 2^31 行分一块，在 int64 里累加，再在 int128 里合并块结果(r7 已证)。合并完的结果用 `assign(exact(state) + 块和)` 写回，全程在 int128 里算，没有截断。
5. **merge**:`assign(exact(state) + other_sum)`。两个部分和本身都精确，在 int128 里相加也精确，不经过 int64(人要求的第 3 点)。
6. **溢出判定**:S 超出 long 当且仅当 hi ≠ 0。
   - hi=0 时 S=lo,在范围内;
   - hi≥1 时 S ≥ 2^64 − 2^63 = 2^63,超过 INT64_MAX;
   - hi≤−1 时 S ≤ −2^64 + 2^63 − 1,小于 INT64_MIN。
7. **LEGACY 回绕值**:S mod 2^64 = lo,和原来的 `(int64)(uint64)sum` 相同。
8. **hi 能放进 int32**:每行 |x| ≤ 2^31,所以 |S| ≤ 2^31·n,n 是在途行数。要让 |hi| ≥ 2^31,需要 n ≥ 2^64 − 2^32 行，超过 int64 的 count 所能表示的上限。`assign` 里有 `DCHECK` 检查这一点。合法的部分状态都满足 |sum| ≤ 2^31·count,只有被篡改的中间数据才可能违反。
9. **行数跨过 2^32**:不需要专门的路径。lo 一旦越过 int64 的边界，就进位到 hi(第 2 点),和行数无关。测试里用构造出的部分状态(count = 2^32,sum = 2^63 − 2^32)模拟这种情况，见 §4。

### 1.3 语义保持清单

下面几点和 r7 完全相同:

- **LEGACY 回绕**:finalize 和 get_values 都写 `wrapped`,也就是 lo。
- **ANSI 溢出**:finalize 和 get_values 在 `overflowed` 时报 `[ARITHMETIC_OVERFLOW] overflow`,文本和原来一样。
- **TRY 溢出返回 NULL**:`SparkIntegerSumNullPred` 改成模板 `operator()`,按状态类型调用对应的 `overflowed`。
- **空组返回 NULL**:仍然由 `count <= 0` 判定。
- **窗口撤回**:`do_update<false>` 先 `count--`,再调用 `subtract`。
- **mode 规则**:mode = −1 的空部分状态不会锁定 mode;mode 在第一次见到数据时确定;合并时 −1 让位给 ≥ 0 的值。

### 1.4 序列化格式：两种输入类型都不变

窄状态在序列化时把 `exact(state)` 写成 int128,所以中间格式仍然是 25 字节的 `{int128 S, int64 count, int8 mode}`,和 BIGINT、和 r7 逐字节相同。`convert_to_serialize_format` 没动。

- **没有跨版本兼容问题**:滚动升级时，新旧 BE 混跑，交换的字节是一样的。
- **没选的方案**:窄状态也可以改用 17 字节的格式，但收益只在网络和 merge 那一侧，门禁这一格没有收益，还会多出跨版本的顾虑，所以不采用。

## 2. 状态布局，改前和改后(字节)

| 输入 | 嵌套状态 | 包装后(`{bool is_null; T}`) | 对齐 | 1000 组 |
|---|---|---|---|---|
| r7 全部整数 | 32(int128 16 + 8 + 1,补齐到 16 的倍数) | **48** | 16 | 48 KB |
| r8 TINYINT/SMALLINT/INT | **24**(8 + 8 + 4 + 1,补齐到 8 的倍数) | **32** | 8 | 32 KB |
| r8 BIGINT | 32(不变) | 48(不变) | 16 | 48 KB |
| 原生 sum(参照) | 8 | 16 | 8 | 16 KB |

- 包装后 32B,落在人给的 24–32B 目标内。
- 要压到 24B,嵌套状态就只能有 16B,count 和 hi 必须挤进同一个字。这样 count 只剩 40 位左右，单组行数超过约 1.1e12 时就不精确，与"精确"的要求冲突，所以不做。见 §7 D3。

## 3. 改法(文件:行，按补丁应用后的行号)

### `be/src/exprs/agg/spark_integer_sum.h`

| 行 | 内容 |
|---|---|
| :17-28 | 新增 `<type_traits>`、`common/compiler_util.h` |
| :40-47 | 注释：状态按输入类型拆分，序列化格式不变 |
| :48-53 | BIGINT 状态，不变 |
| :55-79 | 窄状态，含 §1.2 的证明要点和两个 `static_assert`(24B、对齐 8);`SparkIntegerSumState<LT>` |
| :81-141 | 6 组重载:`exact`、`assign`(含 hi 范围的 DCHECK)、`add`/`subtract`(用 `UNLIKELY` 标注进位分支)、`overflowed`、`wrapped` |
| :149 | `SparkIntegerSumNullPred` 改成模板 |
| :164 | 基类改为 `AggregateFunctionBatchHelper<SparkIntegerSumState<LT>, …>`,并加 `using State` |
| :184 | `do_update` 改走 `add`/`subtract` |
| :259 | 单状态路径改走 `assign(exact + sum_range)` |
| :277 | 分组路径(r7 P6)的逐行累加改走 `add` |
| :296 | 窗口帧路径同单状态路径 |
| :333 | merge 改走 `assign(exact + other)` |
| :354 | serialize 写入 `exact` |
| :396、:421 | finalize、get_values 改用 `overflowed`/`wrapped` |

### `be/src/exprs/agg/factory/aggregate_resolver_others.cpp:88`

只改一处模板实参:`SparkIntegerSumAggregateState` 改为 `SparkIntegerSumState<lt>`。这是 Spark 已有的分派钩子(`SparkIntegerSumDispatcher`,由本分支加入),没有改原生逻辑。但它所在的文件是原生文件，见 §7 D1。

### `be/src/exprs/agg/spark_nullable_aggregate.h`:P7 中"包装层不再收集指针"那部分

- **:98 起 `update_batch`**:不再把每行嵌套状态的指针拷进栈缓冲(256)或线程缓冲。现在先做一遍 `is_null = false`,然后把聚合器自己的 `states` 数组和 `state_offset + 嵌套偏移` 直接交给嵌套函数的 `update_batch`。嵌套偏移从 `states[0]` 算一次，每个包装状态都相同。
  - 批处理接口的约定本来就是 `states[i] + state_offset`(见 `aggregate.h` 的 `AggregateFunctionBatchHelper::update_batch`),所以这样传参对所有嵌套函数都成立。r7 P6 的整数 sum 覆写也是按 `states[i] + state_offset` 取状态。
  - 收益：一个 4096 行的 chunk 少写、少读 32 KB 指针，这块缓冲原来和状态争用 L1d。
  - 新增 `chunk_size == 0` 时提前返回(要读 `states[0]`),原来这时什么也不做，行为相同。
- **删除的部分**:`grouped_state_scratch`、`spark_grouped_state_buffer_allocation_count`、`spark_grouped_state_force_heap_allocation`(都只为那块缓冲服务)。保留 `spark_grouped_state_batch_path_count`。
- **影响面**:spark_avg(DECIMAL)和 spark_sum(DECIMAL)的分组路径也经过这里。它们的嵌套函数用的是默认的 `AggregateFunctionBatchHelper::update_batch`,带偏移时行为完全相同;`gavg` 这一格需要一起复测。
- **NULL 块**:块里有 NULL 时仍然走逐行回退，没变。

## 4. 测试和取红方法

### 4.1 `be/test/exprs/spark_ansi_functions_test.cpp`,套件 `SparkAnsiPerfPathTest`(已被 `SparkAnsi*` 选中)

| 用例(行) | 覆盖 | 取红 |
|---|---|---|
| `integerSumNarrowStateIsCompact`(:2939) | 包装后的大小:TINYINT/SMALLINT/INT 为 32、对齐 8;BIGINT 为 48、对齐 16 | **未实现红**:把 `SparkIntegerSumState` 临时改成 `conditional_t<true, SparkIntegerSumAggregateState, …>`(所有类型都用 int128 状态),三条窄类型断言得 48,失败。其他用例照常编译、照常通过 |
| `integerSumNarrowStateMatchesAnInt128Reference`(:2954) | 直接测状态函数:18 个值做 `assign`/`exact` 往返(±2^63 两侧、±2^64、±2^94、`3·2^64+5` 等);5 个起点(INT64_MAX−3、INT64_MIN+3、hi=±1、0)做 26 步 add/subtract 游走，越过两端并返回，每步和 int128 参照对比 exact、overflowed、wrapped,还要和直接 `assign` 得到的 (lo, hi) 逐字段相等(唯一性);并断言越界次数 ≥ 2 | 变异：① add 的进位符号取反;② subtract 的进位符号取反;③ `overflowed` 写成 `lo < 0`;④ `assign` 里 hi 写成 `value >> 64`(补码拆分)。每一种都会让越界那几步失败 |
| `integerSumNarrowCrossesTheLongRangeAfter2To32Rows`(:3041) | **模拟行数跨过 2^32**:先 merge 一个构造的部分状态(count = 2^32,sum = 2^63 − 2^32,或 −2^63 + 5),再喂入 INT32_MAX/INT32_MIN 等行，越出 long 再回来;另有自身已越界(hi=1)的部分状态。覆盖 INT、SMALLINT、TINYINT × 单状态 / 分组 / 逐行 / 窗口帧四条更新路径 × finalize / get_values 两条读取路径 × 三种模式:LEGACY 回绕、ANSI 报 `ARITHMETIC_OVERFLOW`、TRY 返回 NULL | 变异：⑤ 去掉 `add` 里向 hi 的进位(越界行被当成回绕后的值，ANSI 不报错);⑥ 单状态路径只写 lo |
| `integerSumNarrowMergeOfTwoPartialsIsExact`(:3071) | 两个部分和合并后，恰好不溢出或恰好溢出的 10 对(2^62+2^62、2^62+(2^62−1)、−2^62−2^62、MIN+(−1)、MAX+1、自身已越界的部分状态 ±7/8 等);两种合并顺序;中间夹着 mode=−1 的空部分状态;三种模式;**INT 与 BIGINT 的结果必须相同**(BIGINT 是不变的参照) | 变异：⑦ merge 时在 int64 里相加 |
| `integerSumNarrowSerializeRoundTrip`(:3119) | 序列化恰为 25 字节，内容是 int128 的 S、count、mode,含 hi≠0 和 2^70 的情况;serialize → merge → serialize 结果逐字节不变;INT 状态 merge 进 BIGINT 状态后再序列化，逐字节相同;空状态写成 (0, 0, −1);`convert_to_serialize_format` 对 INT 行和 BIGINT 行逐字节相同 | 变异：⑧ serialize 写 lo 而不是 exact;⑨ 漏写 mode 字节 |
| `integerSumNarrowWindowRetractKeepsTheExactSum`(:3208) | 窗口撤回(包装器的 `update`/`retract`,即 `count--`):从构造状态出发，加法越出 INT64_MAX 后撤回同一批行回来;撤回正数时向下越出 INT64_MIN,撤回负数时向上返回;撤回负数时向上越界;帧内的行全部撤回后，三种模式都返回 NULL。读取走 get_values | 变异：⑩ subtract 的进位取反，或者每次越界都对 hi 减 1 |
| `integerSumNarrowGroupedBatchKeepsEveryGroupExact`(:3285) | gsum 的形状:INT 分组，4 组，其中第 0 组从构造的 2^63 − 2^32 出发，被本块推过 INT64_MAX;另有一个未被访问的组(NULL);三种模式 | 变异 ⑤ |

### 4.2 `be/test/exprs/agg/spark_sum_test.cpp`

- **删除 `groupedBatchReusesItsStateBuffer`(必须改写，原因如下)**:它锁住的是 N26 第 4 项"指针缓冲每线程只增长一次"。r8 把这块缓冲整个删了，它用到的分配计数器和 `SPARK_TEST_FORCE_HEAP_GROUPED` 强制开关也随之删除，这条断言就没有对象了。仓库里没有脚本引用这个环境变量，只有 r7 报告和 progress 里提到过。
- **新增 `groupedBatchHandsTheAggregatorStatesToTheNestedBatch`(:440)**:
  - 用一个记录型嵌套函数 `RecordingBatchFunction`(:402)直接包进 `SparkNullableAggregateFunctionVariadic`,状态放在非零偏移 16 处，跑 5000 行。
  - 断言嵌套函数的 `update_batch` 只被调用一次;它收到的数组**就是**聚合器的 `states.data()`,偏移等于 16 + 包装内的嵌套偏移;每行的 `is_null=false`,`rows=1`。
  - 带 NULL 的块走逐行回退，不调用批处理接口,NULL 行仍是 NULL;空块什么都不碰。
  - **取红**:只撤回补丁里 `spark_nullable_aggregate.h` 这一段，即 r7 的包装器:`git apply -R --include='be/src/exprs/agg/spark_nullable_aggregate.h' drafts-p2/patch-b3-r8-sum.diff`。这时嵌套函数收到的是拷贝出来的指针缓冲，偏移为 0,两条指针/偏移断言失败，行数断言仍然通过。用例只用到两边都有的符号，所以红的原因是行为不符，不是编译错误。贴出输出后再正向应用回来。
- **`groupedBatchChunkSizesMatchRowWise`**:只改了注释(栈缓冲已不存在)。这条用例用的是 spark_sum(INT),现在会经过窄状态和新包装器，作为回归保留。

### 4.3 因状态布局改变而改写的断言

只有上面那一条 `groupedBatchReusesItsStateBuffer`。r7 已有的整数 sum 用例(`integerSum`、`windowFrameOverflowRaisesInAnsi`、`emptyPartialStateDoesNotPinTheEvalMode`、`integerSumInt64LanesKeepTheExactSum`、`integerSumGroupedBatchReadsTheModeOnce`)没有一条依赖状态字节，原样保留。其中 r7 lanes 用例的 INT/SMALLINT/TINYINT 部分现在跑的是窄状态。

## 5. 给实施者的指令

1. **应用补丁**(r7 提交之后):`git apply handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/patch-b3-r8-sum.diff`,然后对 5 个文件跑 `clang-format --dry-run -Werror`。`aggregate_resolver_others.cpp:88-90` 的续行对齐可能要重排。
2. **编译并跑 L0**:BE UT 构建，过滤器用 r7 §4.1 那份，再加 `SparkSumAggregateTest.*`(r7 的那份已包含)。补丁新增的用例都在 `SparkAnsiPerfPathTest.*` 和 `SparkSumAggregateTest.*` 里:
   ```
   ./run-be-ut.sh -j 32 --gtest_filter='SparkAnsi*:SparkSplitPartTest.*:SparkSelectiveEvalTest.*:SparkSumAggregateTest.*:SparkAvg*:SparkStringFunctionsTest.*:SparkSplitTest.*:SparkDateFunctionsTest.*:SparkDateFunctionsNoStateTest.*:SparkPmodTest.*:SparkDecimalToIntegralTest.*:SparkMathShiftTest.*:SparkCeilFloorTest.*:SparkNumberFormatTest.*:AggregateTest.*:VectorizedCaseExprTest.*:VectorizedConditionExprTest.*:VectorizedCompoundPredicateTest.*:ArrayElementExprTest.*:VecMathFunctionsTest.*'
   ```
   然后在 `starrocks_test` 上用同一过滤器加 `--gtest_repeat=20 --gtest_shuffle` 跑 20 轮乱序重复，贴出 seed,失败数必须为 0。
3. **取红**:按 §4 执行。
   - 两条行为红:`IsCompact` 用 `conditional_t<true,…>` 开关;`HandsTheAggregatorStates` 撤回包装器那一段。
   - 变异红：变异 ①–⑩ 里至少做 ①⑤⑦⑧⑩ 五条，各贴出失败输出后撤回，最后用 `cmp` 或 `git diff` 核对源码已恢复。
   - 吸取 N53 的教训：变异期间不要启动 Release 构建;恢复源码后，确认 `.o` 的时间晚于源码恢复的时间，再出制品。
4. **Release 构建与部署**:只增量编译受影响的目标。
   - 本机：换 BE 制品，核对 sha256,确认进程启动时间晚于制品时间。
   - c6-wn0:`drafts-p2/deploy-c6wn0.sh`,核对本机 `strip -o` 复算的 sha 与远端一致，确认 FE/BE 启动时间、Backend `Alive=true`。
5. **harness 四组**:与上次完全一致：本机集群,950/952 探针 × 32 组,Spark 3.5 ansi=false/true 和 Spark 4.2 ansi=false/true,全部 `RESULT: PASS`,不改 allowlist。
6. **14 格重测**:在 c6-wn0 上按 N44 的方法:
   - 空闲窗口,`vmstat` 空闲 ≥ 97%;
   - 运行 `b3-gate21b.py`,每格 21 轮交替，取 profile `ExecutionTime` 的中位数;
   - 核对每格的 `sql_dialect` 和 `spark_` 函数出现次数。
   - 另外对 `ansi:gsum` 做 3 次 `EXPLAIN ANALYZE`,记录 `AGGREGATION` 和 `PROJECT` 的耗时，与 r7 的数据对比(原生 AGG 164–189、ANSI 232–240;PROJECT 原生 80–89、ANSI 91–101)。`gavg` 也经过新包装器，要单独看一眼。

## 6. gsum 预估比值

- **r7 的数据(c6-wn0)**:1.192–1.207,差约 +43ms。按 EXPLAIN ANALYZE 拆分:
  - AGG 约 +50ms(各算子时间有重叠，不能直接相加);
  - PROJECT 约 +10ms。PROJECT 这部分来自 ANSI 下被拆出来的独立 `Project` 节点(r7 D1),本轮不涉及。
- **r8 去掉的 AGG 开销**:
  - 状态从 48B 降到 32B,1000 组的工作集从 48KB 降到 32KB;
  - 每个 chunk 少 32KB 指针缓冲的写和读;
  - 每行的 int128 加法换成 int64 加法加一个不会走到的分支。
- **预估**:`ansi:gsum` 约 **1.06–1.12**,中心 1.08 左右。
  - 能否进 1.05,取决于指针缓冲在 AGG 差值里占多大。
  - 剩下的差距主要是两部分：独立 Project 节点的约 3–5%,以及包装器 `is_null` 那一遍。LEGACY gsum 用的是同一个表达式，但内联在聚合里，比值是 1.00,可以佐证 Project 节点这部分。
- **其他格**:`gavg` 预计不变或略降;其余 12 格不涉及。

## 7. 需要决定的事

1. **D1(边界确认)**:`aggregate_resolver_others.cpp:88` 是原生文件里的 Spark 分派钩子(`SparkIntegerSumDispatcher`,本分支加入)。r8 只把其中的状态模板实参从 `SparkIntegerSumAggregateState` 改成 `SparkIntegerSumState<lt>`,不改分派逻辑，也不改原生函数。不改这一行，状态就没法按类型区分。请确认这属于"已有钩子"范围内的改动。
2. **D2(若 gsum 仍高于 1.05)**:接下来二选一:
   - (a) 回到 r7 的 D1:改 FE 的 `ExtractAggregateColumn.hasNonColumnRefParameter`,让 `spark_sum(expr, 1)` 的参数内联进聚合，去掉独立的 Project 节点。这是原生 FE 文件，会影响所有带字面量参数的原生聚合;
   - (b) 把剩余差值记为已知边界。

   建议先看 r8 实测时 `EXPLAIN ANALYZE` 的 AGG 差值：如果 AGG 已经接近原生，剩下的就是 Project 节点。
3. **D3(不建议做)**:把包装后的状态压到 24B,需要 count 和 hi 共用一个字，单组行数超过约 2^40 时就不精确，与"语义完全一致"冲突。列在这里只是为了说明，不建议采用。
4. **D4(知会)**:删掉 `groupedBatchReusesItsStateBuffer` 和 `SPARK_TEST_FORCE_HEAP_GROUPED` 开关，等于收回 N26 第 4 项"缓冲只增长一次"的设计，改成"根本不用缓冲"。由新用例 `groupedBatchHandsTheAggregatorStatesToTheNestedBatch` 锁住。
