# 一期 BE 参考实现:说明、取舍与实施注意(2026-11-12)

基线 `dfb652d5ecc`(分支 `feature/spark-sql-dialect-4.1`);契约 `../contract.md` C3;期望值 `../../research/evidence-p1/expected.md`。
本目录:`be.patch`(`git add -N` 后 `git diff`,17 个文件 +1033/-6,已用 `git apply --check` 验证对 `dfb652d5ecc` 干净)、`functions.py.lines.txt`(给 FE-A 核对的 400077–400087 行)、`harness/`(宿主机对拍)。

## 0. 先说结论:验证到哪一步

| 层 | 状态 |
|---|---|
| 核心算法(窄化、移位、空正则切分、collect_set 去重)对 **Spark 3.5.2 与 4.2.0 本体**逐条对拍 | 已跑,全绿(`harness/run.out`),并有故障注入(`harness/fault_injection.out`) |
| `RegexpSplit` 空正则不终止(r2 N-I9)红绿 | 已跑(`harness/red_green_regexp_split.out`):HEAD 红,修后绿 |
| collect_set 现状算法对 Spark 的红 | 已跑(`harness/red_cset.out`):现状 85/128 组与 3.5/4.2 不一致 |
| `gensrc/script/gen_functions.py` 对新增 11 行的生成 | 已跑:模块分派正确(见 §5) |
| **BE 全量编译与 gtest** | **未跑**。宿主机没有 BE 工具链,`sr-port41-*` 容器按要求不碰。新增的 5 组 gtest 与 BE 胶水代码(列处理、状态、注册)只做了人工审读,**实施人员第一件事是编译并跑 §6 的命令**;任何编译错误按 §4 的取舍表对照修 |
| FE 配合项 | 未实现(FE-A 范围),见 §7 |

## 1. 改动清单

| 文件 | 内容 |
|---|---|
| `be/src/exprs/spark_dialect_kernels.h`(新) | 无 StarRocks 依赖的纯函数:`timestamp_seconds_to_integral`、`shift_left/right/right_unsigned`、`split_empty_regex`、`mark_floating_duplicates`、`normalize_floating`。harness 直接 include 这同一个文件 |
| `spark_date_functions.{h,cpp}` | `SparkDateFunctions::timestamp_to_integral<Type>`(TINYINT/SMALLINT/INT/BIGINT 四个实例) |
| `math_functions.{h,cpp}` | `MathFunctions::spark_shift_left/right/right_unsigned<Type>`(INT/BIGINT 各一) |
| `string_functions.{h,cpp}` | `StringFunctions::spark_split` |
| `regexp_split.{h,cpp}` | 空正则 `_pos=nullptr` 后未终止的修复;`_pos/_end` 加默认初始值 |
| `agg/array_agg.h` | collect_set 的 FLOAT/DOUBLE 去重与 `dedup_nan`;状态只收集值列 |
| `agg/factory/aggregate_resolver_others.cpp` | 只加注释(通用映射按名字注册,不分参数个数,**不需要改注册代码**) |
| 测试 | `spark_date_functions_test.cpp`、`spark_math_functions_test.cpp`、`spark_string_functions_test.cpp`、`agg/aggregate_test.cpp` 追加;新文件 `regexp_split_test.cpp` + `be/test/CMakeLists.txt` 一行 |

## 2. 逐项说明

### 2.1 `spark_timestamp_to_{tinyint,smallint,int,bigint}(DATETIME, BOOLEAN null_on_overflow)`

- 秒数复用 `spark_wall_clock_epoch_seconds`(cctz `lookup(civil).pre`),与 `unix_timestamp_datetime` 同一函数。**pre 与 Spark 一致,已实证**:`harness/oracle-352.out`、`oracle-42.out` 的 `pre` 行,Spark 3.5.2 与 4.2.0 在 Asia/Shanghai 下 `cast(timestamp'1986-05-04 02:30:00' as bigint)=515529000`(间隙)、`'1986-09-14 01:30:00'=527013000`(重叠)、`'1940-06-01 00:30:00'=-933665400`,且等于 `unix_timestamp(...)`,也等于已有单测 `unixTimestampDaylightSavingFollowsJava` 的期望。不需要补测别的规则。
- 微秒向下取整:DATETIME 的小数部分恒为非负,`floorDiv(micros,1e6)` 就是整秒墙钟的 epoch 秒,所以不读微秒;期望 `23:59:59.5 → -28801`、`08:00:00.999 → 0`、`07:59:59.999 → -1` 已进单测。
- 窄化:`flag=false` 取低位(`static_cast`,C++20 为模 2^N);`flag=true` 超范围返回 NULL;BIGINT 与 flag 无关。参数 NULL 或 flag 为 NULL → NULL。
- 对拍:`harness` 的 `ts` 段 7030 个秒值(边界值 + 随机)× 四个宽度,3.5 与 4.2 全部一致。会话时区无状态时退回 UTC(单测 `SparkDateFunctionsNoStateTest`)。
- DATE 源:BE 不处理,FE 返回类型化 NULL(契约 C4)。

### 2.2 `spark_split(VARCHAR str, VARCHAR regex, INT limit, BOOLEAN legacy_truncate)`

- 放在 `StringFunctions`(`spark_upper` 先例;`gen_functions.py` 按 `fn` 字符串的子串分模块,`StringFunctions::spark_split` 归 `StringFunctions.inc`),复用 `regexp_extract_prepare` / `regexp_close`,这样常量正则只编译一次。regex 不是常量时返回 `InvalidArgument`(FE 已校验,这里兜底)。
- 空正则:不走 RE2,走 `split_empty_regex`,**按 UTF-8 字符切**(Spark `UTF8String.split` 按码点;原 `RegexpSplit` 空正则分支是按字节切,多字节字符会被切坏,所以不用它)。语义逐条取自 4.2.0 源码 `UTF8String.split` / `splitLegacyTruncate`:`""→[""]`;`limit<=0` 或 `limit>字符数` → 全部单字符;`0<limit<=字符数`:legacy 取前 `limit` 个,否则前 `limit-1` 个 + 剩余整体。末尾被截断的多字节字符按剩余字节长度钳位,不越界读。
- 非空正则:`RegexpSplit`,`limit>0 ? limit : -1`(Spark 把 0 当 -1,尾部空串保留)。
- 对拍:`split` 段 1676 组(中日韩、emoji、组合字符、`\n`、空串;limit 取 −5…2^31−1)对 3.5.2、4.2.0、4.2.0+`spark.sql.legacy.truncateForEmptyRegexSplit=true` 三份全一致;`split_re` 段 786 组非空正则对 3.5.2、4.2.0 一致(这一段的列循环是照搬 `spark_split` 的镜像,正则引擎在宿主机是 std::regex 替身,**RE2 的真实行为靠 BE 单测**)。
- **已知差异(不在本单修,实施时写进模块 agent-brief"已知坑")**:非空正则走 RE2,与 `java.util.regex` 有两处不同:语法(无环视/反向引用),以及零宽匹配不切分(`split('abc','x*')` Spark 为 `[a,b,c]`,这里为 `['abc']`)。

### 2.3 `RegexpSplit` 空正则不终止(r2 N-I9)

- 根因:`get()` 的 `!_re2` 分支在 `limit` 命中时取走剩余、置 `_pos=nullptr`,下一次 `get()` 判断 `_pos == _end` 为假(`nullptr != _end`),于是返回 `token_begin=nullptr`、`_pos+=1`,永不结束;`regexp_split('abcd','',2)` 与 `split('abcd','',2)` 都命中,报错里的 `try consume 140737488355328` 就是 `nullptr+1` 到 `_end` 的巨大"长度"。
- 修复:`if (!_pos || _pos == _end) return false;`(与 RE2 分支的 `!_pos` 判断对齐)。不改变 `regexp_split('', '')` 返回零个元素这一既有行为(spark_split 自己处理空串)。
- 红绿:`harness/run_regexp_split.sh` 用 std::regex 替身编译 HEAD 与修后的真实 `regexp_split.cpp`,同一组用例(`abcd` limit 1..5/−1、`ab`、`a`)。红:9 例中 6 例"LOOP(token_begin=nullptr)"(limit 小于字符数的都中,limit 大于等于字符数、−1 的 3 例碰巧通过);绿:9/9。BE 单测 `RegexpSplitTest.emptyPatternEndsAfterTheLimitedToken` 对应同一组用例,带 100 个 token 上限与 nullptr 检测,所以退化时是断言失败而不是撑爆内存。

### 2.4 `spark_shift_left/right/right_unsigned`(INT、BIGINT 两组)

- 放 `MathFunctions`(与 pmod 同理:`gen_functions.py` 按子串分模块,不要新建名字里含 `MathFunctions` 的类,见 r2 draft §0.1)。移位数 `& 31` / `& 63`,左移在无符号类型上做以避开有符号溢出的未定义行为,`>>` 依赖算术右移(gcc/clang 一贯,C++20 起标准),`>>>` 无符号。参数 NULL → NULL;只常量/全常量路径都有单测。
- 对拍:12690 组(INT/BIGINT × 边界值 × 移位数 0、±1、31、32、33、63、64、65、±2^31 …)对 Spark `shiftleft/shiftright/shiftrightunsigned`,3.5.2 与 4.2.0 全一致。`shiftrightunsigned(-8,1)=2147483644`(现状 124)已在单测里。
- 对拍有效性:把掩码改成 30/62 的变异,6368 行不一致(`fault_injection.out`);把 INT 掩码改成 63 不能被检出,因为 x86 的 `shl` 本身只取低 5 位,这是个无效变异,已弃用,不要再用。

### 2.5 `spark_collect_set` 的 `dedup_nan` 与 ±0.0

**FLOAT 与 DOUBLE 的"差异"查清了:没有差异。** expected.md 记的"SR 对 FLOAT ±0 已去重而 DOUBLE 没有"是字面量造成的假象:`cast(-0.0 as float)` 与 `cast(-0.0 as double)` 的 `-0.0` 都是 DECIMAL 字面量,转浮点得到 +0.0,根本没有产生负零。实测(127.0.0.1:9030):
`collect_set(x) from values (cast(0.0 as float)),(cast(-0.0 as float))` → `[0]`;`... (-cast(0.0 as float))` → `[0,-0]`;DOUBLE 同样 `[0,-0]`;`cast(-0.0 as double)` → `[0]`。去重走的 `fnv_hash` 对 FLOAT/DOUBLE 都是按字节哈希(`+0.0` 与 `-0.0` 字节不同 → 哈希不同 → 根本进不了 `equals`),两种类型行为一致。`harness/cset_old.cpp` 把现状算法建模后,FLOAT 与 DOUBLE 都与 Spark 不一致(`red_cset.out`)。

顺带发现一个潜在缺陷:`SorterComparator<float/double>` 把 NaN 当成 0 比较,所以现状下哈希碰撞的 NaN 与 0.0 会被误判相等。新路径不再用这个比较。

实现(`array_agg.h`):
1. `finalize_to_column`:IsSet 且参数类型为 FLOAT/DOUBLE 时,不用 `fnv_hash+equals`,改用 `spark_kernels::mark_floating_duplicates`(`phmap::flat_hash_set<uint64_t>`,键 = 归一化后的位型;O(n))。
2. 语义对 Spark 逐位对拍(`cset_double/cset_float` 各 313 组,3.5.2 与 4.2.0):
   - `-0.0` 与 `0.0` 是同一元素,**两个模式都去重**(契约要求)。
   - `dedup_nan=false`(3.5):NaN 与任何值包括自身都不等,**每个 NaN 都保留**(3.5 的 `mutable.HashSet[Any]` 装箱比较,`NaN != NaN`);`[NaN,NaN,0.0,-0.0]` → `[0.0,NaN,NaN]`;输出保留首次出现的原值(`[-0.0,0.0]` → `[-0.0]`)。
   - `dedup_nan=true`(4.2):按归一化位型去重,所有 NaN 一个;输出是**归一化后的值**(`-0.0`→`0.0`,NaN→规范 NaN `0x7ff8…`/`0x7fc00000`),与 4.2 `CollectSet` 源码(`DOUBLE_NORMALIZER` 后取 bits 再还原)一致。
3. `dedup_nan` 读取:`ctx->get_constant_column(1)`(参照 `percentile_approx.h`、`histogram`),缺省或 NULL 为 false。
4. **状态只收集值列**:原实现按 `ctx->get_arg_types()` 给每个参数建一列、`update` 把每个参数都收进去(给 array_agg2 的 ORDER BY 用)。第 2 个常量参数不能被收集:`create()` 与 `reset()` 里对 IsSet 调 `keep_value_column_only()`,`update` 的循环上界取状态实际的列数。中间类型仍是 `struct<array<T>>` 一个字段,序列化格式不变(契约要求)。`initialize` 的 DCHECK 从 `==` 放宽为 `>=`(array_agg2 行为不变)。
5. 注册:通用映射按名字,一参/二参同一个注册,不用改。

### 2.6 `gensrc/script/functions.py` 的 400077–400087(给 FE-A 核对)

见 `functions.py.lines.txt`(11 条;已在临时拷贝上跑过 `gen_functions.py`,`SparkDateFunctions.inc` 4 条、`StringFunctions.inc` 1 条、`MathFunctions.inc` 6 条,签名与 C3 一致)。要点:
- `spark_split` 的 `exception_safe/check_overflow` 取 `True, True`(与 `regexp_split` 一致,输出是数组),带 `regexp_extract_prepare/regexp_close`。
- 其余都 `True, False`(与 pmod、unix_timestamp 一致)。
- 无新模块名,不需要改 `gen_functions.py` 的 modules 表。

## 3. 测试清单(先写,期望值来源)

| 测试 | 来源 | 红的原因(实施前) |
|---|---|---|
| `SparkDateFunctionsTest.timestampToIntegral*`(5 个) | expected.md V1 全部行 + DST 三个点 + 小数秒 + NULL/常量/元数错 + 无状态 UTC | 函数不存在。要得到"值不对"的红而不是编译错误:先加声明、注册与一个返回 SR 现状(`yyyyMMddHHmmss` 数字)的桩,再跑测试,然后换成本稿实现(r2 draft §0.2 的做法)。本稿没有在 BE 里跑过这一步 |
| `SparkMathShiftTest.*`(3 个) | expected.md V8 + 对拍表 | 同上(桩:按 TINYINT 做无符号右移,`shiftrightunsigned(-8,1)` 现状为 124) |
| `SparkSplitTest.*`(6 个) | expected.md V9 全部 `split` 行 + UTF-8 + 非空正则 + NULL/常量 | 现状 `split('abcd','',n)` 内存超限;`spark_split` 的桩可直接返回 `regexp_split` 的结果,空正则用例会因上面的无限循环而红,所以先落 `RegexpSplitTest` 与它的修复 |
| `RegexpSplitTest.*`(3 个,新文件) | r2 N-I9 | 上面 §2.3 的真实红 |
| `AggregateTest.test_spark_collect_set_floating_point` | expected.md V9 collect_set + 3.5/4.2 Spark 实测 | DOUBLE/FLOAT 都是 `[NaN,NaN,0,-0]`(现状算法见 `red_cset.out`) |

编号登记:模块 test-suite 编号段由测试专员分配,本稿未写 test-suite.md。

## 4. 取舍与实施注意

1. **BE 单测没编译过**,关注点按出错概率排序:(a) `aggregate_test.cpp` 里 `ctx->set_constant_columns(Columns{ColumnPtr(), flag})` 的空指针元素是否被 `set_constant_columns` 接受,不行就换成 `ColumnHelper::create_const_null_column(1)`;(b) `Datum(*row)` 对 float 的构造;(c) `down_cast<ArrayColumn*>(...)->elements_column_raw_ptr()` 的名字(array_agg.h 里同名用法);(d) 日期测试里 `EXPECT_EQ(int, std::optional<int64_t>)` 的 gtest 打印;(e) `spark_split` 测试用 `create_test_context()` 不带参数类型,`regexp_extract_prepare` 只用到常量列。
2. clang-format 没在宿主机上,已手动保证 ≤120 列和缩进风格;提交前请跑一次。
3. `array_agg.h` 的 `FloatingSetMode` 等私有成员放在 `public:` 之间,为了不改动 `get_name()` 等既有布局;如果 reviewer 觉得别扭可以挪到类末尾。
4. 数组元素里的 NaN(`collect_set(array(NaN))`)两版 Spark 都去重,本稿不碰(标量 FLOAT/DOUBLE 之外的类型仍走原 `fnv_hash+equals`)。
5. `collect_set` 的 `dedup_nan=false` 把"字节相同的多个 NaN"也都保留,这是对现状(它们会被去重)的一处行为变化,依据是 expected.md V9 的 3.5 期望 `[0.0,NaN,NaN]`。如果产品上更想保留现状,改 `mark_floating_duplicates` 里那个 `if (!dedup_nan) { duplicated[i]=false; continue; }` 即可,harness 的 3.5 段会变红,提醒这是有意偏离 Spark 3.5。

## 5. 实施步骤

```bash
cd <starrocks worktree @ dfb652d5ecc>
git apply handbook/plans/active/2026-11-12-spark42-alignment/drafts-p1/be/be.patch
# FE-A 把 functions.py.lines.txt 的 11 行加到 gensrc/script/functions.py(400076 之后、列表结尾 ] 之前)
# 1. 宿主机对拍(需要 /opt/cluster/spark/oss-3.5.2、oss-4.2.0,JDK17 与 JDK21)
cd handbook/plans/active/2026-11-12-spark42-alignment/drafts-p1/be/harness
python3 -I gen_cases.py                                  # 已生成的 *.tsv 是确定性的,不必重跑
./spark.sh /opt/cluster/spark/oss-3.5.2 /usr/java/jdk-17.0.17 352
./spark.sh /opt/cluster/spark/oss-4.2.0 /usr/java/jdk-21.0.9 42
./spark.sh /opt/cluster/spark/oss-4.2.0 /usr/java/jdk-21.0.9 42legacy --conf spark.sql.legacy.truncateForEmptyRegexSplit=true
./run.sh <打过补丁的 worktree>                            # 13 行 OK 为通过
./run_regexp_split.sh <同上>                              # 红(HEAD)与绿(修后)
./run_red.sh                                             # collect_set 现状的红
# 2. BE 单测(在 BE 构建环境里)
./run-be-ut.sh --gtest_filter 'SparkDateFunctionsTest.timestampToIntegral*:SparkDateFunctionsNoStateTest.*:SparkMathShiftTest.*:SparkSplitTest.*:RegexpSplitTest.*:AggregateTest.test_spark_collect_*'
```
oracle 输出已随 harness 提交(`oracle-*.out`),所以没有 Spark 的环境也能只跑 `run.sh`。

## 6. FE 需要配合的点(BE 侧的前提)

1. **`gensrc/script/functions.py`**:见 §2.6。
2. **CAST(DATETIME→整数)**:`flag = isV42()`,常量 BOOLEAN 字面量;`spark_timestamp_to_bigint` 也要传 flag(参数个数固定为 2)。DATE 源返回类型化 NULL。
3. **`split`**:`spark_split(str, regex, limit, legacy_truncate)` 的 `limit` 允许非常量,正则必须常量非 NULL;`legacy_truncate = !isV42()` 常量字面量。BE 对非常量正则返回 InvalidArgument,不静默回退。
4. **移位**:FE 把 TINYINT/SMALLINT 左操作数先转 INT、移位数转 INT;`spark_shift_*` 只有 (INT,INT) 与 (BIGINT,INT) 两个签名。
5. **`collect_set(x[, dedup_nan])`**(最大的 FE 配合项,契约只说"新增可选第 2 个常量参数",实际要改 3 处):
   - `ExpressionAnalyzer`(`case SPARK_COLLECT_SET` 里 `start != 1` 的校验):对 `SPARK_COLLECT_SET` 允许 `start == 2`,且第 2 个子表达式必须是常量 BOOLEAN(其余两个函数保持 1)。
   - `FunctionAnalyzer.getAdjustedAnalyzedAggregateFunction`:`fn.setArgsType(...)` 保留全部参数类型(`[T, BOOLEAN]`,BE 的 `ctx->get_num_args()` 取自这里),但**中间类型必须只用第 1 个参数**:`getArrayAggGroupConcatIntermediateType(fnName, Arrays.copyOf(argumentTypes, 1), isAscOrder)` 的结果里 `second`(StructType)作为 `setIntermediateType`,不能让第 2 个参数进 struct。返回类型 `ARRAY<T>` 不变。
   - `SparkMathAggFunctions.collectResult`:V4_2 下对 DOUBLE/FLOAT 传 `fn("spark_collect_set", value, lit(true))`,其余传 `lit(false)` 或不传。
   - **必须在真实集群上验证**:两阶段聚合的 merge/final 阶段 BE 的 `ctx->get_constant_column(1)` 仍可见(`percentile_approx`、`group_concat` 都依赖同一机制,预期没问题,但请用 `SET` 强制两阶段/三阶段各跑一次)。
6. 把 `spark_split`、移位、cast 的 E2E 用例以 expected.md 的行号为准;`::` 与 `<<` 运算符由 FE-B 转成同一批函数。

## 7. 未决问题(需要拍板或核实)

1. `dedup_nan=false` 是否接受"相同位型的 NaN 也不再去重"(§4.5):依据 expected.md 的 3.5 期望,但改变了现状。
2. 3.5 模式下 `collect_set` 输出保留首次出现的原始值(含 `-0.0`),4.2 输出归一化值;这是照 Spark 源码与对拍结果做的,若产品希望两版都输出归一化值,改 `array_agg.h` 里 `normalize_floating_elements` 的触发条件(去掉 `&& dedup_nan`)。
3. 非空正则的 RE2/java.util.regex 差异(§2.2)是否需要在文档里登记为已知限制,还是一期内就要处理零宽匹配。
4. BE 单测与 `regexp_split_test.cpp` 的新文件登记到哪个 test-suite 编号段,由测试专员分配。
