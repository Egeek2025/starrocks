# 二期第 4 批:T4(惰性求值),**与第 3 批合并实施**

人在 2026-11-13 定："让当前实施者先把第 4 批的内容也实现了，然后合在一起编译、测试"。所以本批不单独派发，而是并进第 3 批：第 3 批"统一写测试"和"统一实现"两段的范围都扩大到 T3+T4,编译、部署、harness 各只做一次。门禁按 §5,完成汇报合并成一份。

`$PLAN = handbook/plans/active/2026-11-12-spark42-alignment/`。规格是 `spec-phase2-ansi.md` §4、§7 T4。

**期望值**(都是实测原文，在 `$PLAN/research/evidence-p2/`):
- `t4.sql` 共 22 条，前 8 条就是 `ansi-probe/sc.sql`;
- 输出 `out-t4-{35,42}-{true,false}.txt`;
- **3.5 与 4.2 在两种 ANSI 设置下结果都相同**。

## 1. 要达到的行为(ANSI=true,两版 Spark 实测)

**不应报错的**(条件把非法行排除掉了):

| # | SQL 要点 | Spark 结果 |
|---|---|---|
| 1 | `where x <> 0 and 10 div x > 1` | `[5]` |
| 2 | `x <> 0 and 10 div x > 1` | `(0,false),(5,true)` |
| 3 | `x = 0 or 10 div x > 1` | `(0,true),(5,true)` |
| 4 | `case when x=0 then -1 when 10 div x > 1 then 1 else 0 end` | 后面的 WHEN 只在前面没命中的行上求值:`(0,-1),(5,1)` |
| 5、6 | `case`/`if(s rlike '^[0-9]+$', cast(s as int), -1)` | `('12',12),('abc',-1)` |
| 7、8 | `coalesce/nvl(if(s='abc',1,null), cast(s as int))` | `('abc',1)`,右边只在左边为 NULL 的行上求值 |
| 11 | 第二个 WHEN 里有 `cast(s as int)` | `('12',1),('abc',-1)` |
| 13 | 简单 CASE `case s when 'abc' then -1 else cast(s as int) end` | `('abc',-1)` |
| 18 | `if(x = 0, null, 10 div x)` | `(0,null),(5,2)` |
| 19 | `nvl2(nullif(x,0), 10 div x, -1)` | `(0,-1),(5,2)` |
| 20 | 聚合里的 `sum(case when x <> 0 then 10 div x else 0 end)` | `2` |
| 21 | WHERE 里的 CASE | `[5]` |

**必须报错的**(选中的行里有非法值。这些是反例：惰性求值不能把错误吞掉):

| # | SQL 要点 | Spark 结果 |
|---|---|---|
| 9 | `x = 0 and 10 div x > 1`(x=0 时左边为 true,要算右边) | `DIVIDE_BY_ZERO` |
| 10 | `x <> 0 or 10 div x > 1`(x=0 时左边为 false) | `DIVIDE_BY_ZERO` |
| 12 | `case when s='abc' then cast(s as int)` | `CAST_INVALID_INPUT` |
| 14 | `if(rlike, -1, cast(s as int))`,ELSE 落在非法行上 | `CAST_INVALID_INPUT` |
| 15 | `coalesce(cast(s as int), 0)`,第一个参数总要求值 | `CAST_INVALID_INPUT` |
| 16 | `case when x is null then 0 when 10 div x > 1 …`,x=0 进入第二个 WHEN | `DIVIDE_BY_ZERO` |
| 17 | `null and 10 div x > 1`(左边为 NULL 时要算右边) | `DIVIDE_BY_ZERO` |
| 22 | 两个分支都有 cast | `CAST_INVALID_INPUT` |

ANSI=false 时 22 条都不报错，值见 `out-t4-*-false.txt`,SR 也要一致。

**只承诺条件表达式内的短路**,跨算子的求值顺序不承诺(规格 §6)。例如谓词下推之后，多个合取项谁先执行不保证;第 1 条 `where x <> 0 and …` 能成立，是因为两个合取项在同一个 AND 表达式里。如果优化器把一个 AND 拆成两个独立的谓词分别下推，这个承诺就会被破坏，要检查优化器会不会这样拆(见 §3.4)。

## 2. 代码事实(HEAD `216ff3f5205`,施工前请复核行号)

- `be/src/exprs/case_expr.cpp`(903 行):`_evaluate_on_owned_rows` 在约 784 行，目前只有集合类型的结果才走选择求值，约 538 行调用。JIT 判定在第 85–90 行(`is_compilable`)。
- `be/src/exprs/compound_predicate.cpp`(274 行):AND/OR;它自己也有 `is_compilable`。
- `be/src/exprs/condition_expr.cpp`(569 行):IF、IFNULL、COALESCE。
- 其他实现了 `is_compilable` 的:`arithmetic_expr.cpp`、`cast_expr.cpp`、`binary_predicate.cpp`。
- FE 公共子表达式复用:`sql/optimizer/rule/tree/exprreuse/ScalarOperatorsReuse.java:68`、`ScalarOperatorsReuseRule.java:36`。
- "会报错的函数名单"由第 3 批的 `be/src/exprs/spark_errors.h` 提供(`kSparkRaisingFunctions`),T3 和 T4 在同一次实施里一起定下来。

## 3. 做法(规格 §7 T4,补充说明)

### 3.1 可能报错属性

在 `Expr` 上加 `bool may_raise_error() const`,在 prepare 末尾算一次。满足下面任一条就为 true:
- 自身是函数调用，函数名在名单里，且 `eval_mode` 常量为 1(ANSI)。没有 `eval_mode` 参数、但本身总会报错的函数也算，例如 `spark_string_to_*_ansi`、`raise_error`、`assert_true`。
- 数组下标表达式的越界检查开着。
- 任一子节点 `may_raise_error()`。

名单和 `functions.py` 要用 UT 比对，保证一致:`eval_mode` 函数全部列出。

### 3.2 公共的按行求值

把 `_evaluate_on_owned_rows` 提出来，放到 `be/src/exprs/selective_eval.h`:

```cpp
StatusOr<ColumnPtr> evaluate_on_rows(ExprContext*, Expr*, Chunk*, const std::vector<uint32_t>& rows);   // rows 升序
void scatter_into(Column* dst, const Column& compact, const std::vector<uint32_t>& rows);
```

保留三条快速路径：常量列、全选、空选。

### 3.3 逐个构造改造

只有当惰性的那棵子树 `may_raise_error()` 为 true 时才走新路径，否则保持原来的整块求值。这样不含报错函数的查询性能不变。
- **AND**:右边只在左边为 TRUE 或 NULL 的行上求值;**OR**:右边只在左边为 FALSE 或 NULL 的行上求值。两者都按三值逻辑合并。
- **IF**:THEN 只在条件为 TRUE 的行上求值，ELSE 在其余行上求值，条件为 NULL 的行归 ELSE。
- **IFNULL / NVL**:右边只在左边为 NULL 的行上求值。
- **COALESCE**:第 k 个参数只在前面的参数全为 NULL 的行上求值。
- **NVL2** 会被改写成 `if`,**NULLIF** 不涉及，这两个先核对改写后的形状。
- **搜索式 CASE**(标量结果也走):WHEN_i 在"还没命中"的行上求值;THEN_i 在 WHEN_i 命中的行上求值;ELSE 在剩下的行上求值。
- **简单 CASE**(`evaluate_case`):同理，WHEN 的比较值在还没命中的行上求值。
- **JIT**:含 `may_raise_error()` 子树的表达式不进 JIT。在各 `is_compilable` 判定里加这个条件，或者统一在 JIT 入口判断。

### 3.4 FE 侧

1. **公共子表达式复用**(`ScalarOperatorsReuse`):语句是 Spark 方言且快照为 ANSI 时，不把条件分支里的子表达式提出来。具体是 CASE/IF/COALESCE/AND/OR 中**非首个子节点**里，含报错变体函数的子表达式。判断用 FE 侧的同一份名单，放在 `SparkFunctionCatalog` 或 `SparkTypeCoercion` 旁边，做成常量，并用 UT 和 BE 名单比对。
2. **谓词拆分与重排**:检查优化器会不会把同一个 AND 的各合取项拆开，分别下推或重新排序，再在不同算子里求值。会的话，Spark 方言 ANSI 下含报错变体的合取项要么不拆，要么在汇报里写清不承诺的边界。规格 §6 只承诺"条件表达式内"的短路。第 1、21 条是 WHERE 里的写法，必须和 Spark 一致。
3. **常量折叠**:FE 不能把条件分支里的报错函数先折叠掉、在 FE 侧报错。例如 `case when false then 1/0 end` 应当得 NULL,不报错。补一条测试。

## 4. 测试(并入第 3 批统一的红绿)

- **BE gtest**:AND/OR/IF/IFNULL/COALESCE/搜索式 CASE/简单 CASE 各至少一组，每组都要覆盖下面几种情况:
  - "未选中的行有非法值时不报错";
  - "选中的行有非法值时必须报错";
  - 全选、全不选、条件为 NULL;
  - 常量条件;
  - 结果列可空和不可空两种。
- **FE**:
  - 公共子表达式复用的跳过规则;
  - 常量折叠不报错(`case when false then 1/0 end`);
  - 名单和 BE 一致。
- **harness**:
  - `ansi_short_circuit` 组扩到 `t4.sql` 的 22 条(现在只有 8 条);
  - `ansi=true/false` 两种都要和 Spark 一致，包括第 9、10、12、14–17、22 条的错误类。
- **故障注入**(一次，证明断言能失败):临时让 `may_raise_error()` 恒返回 false,跑 BE 短路用例和 `ansi_short_circuit` 探针，原本不该报错的那几条必须重新报错。贴出输出后恢复。
- **性能基准**:
  - 用例:`case when a > 0 then a + 1 else a - 1 end` 和 `a > 0 and b < 5`,不含报错函数;
  - 方法同第 3 批 N2(1e8 行，预热 3 次，跑 11 次取中位数);
  - 改动前后各测一次，退化不超过 2%;
  - 另测一次含报错函数的 CASE,只记录数字，不设门槛。

## 5. 合并后的门禁(第 3 批 §5 改成下面这样)

1. BE/FE 全部测试先红后绿，FE 全量、BE 相关 gtest、checkstyle 都通过。
2. FE 和 BE 部署一次(先写"待部署确认")。
3. harness:
   - `ansi=false` 两版都 PASS;
   - `ansi=true` 两版下 `ansi_coercion`、`ansi_errors`、`ansi_short_circuit` 都 PASS;
   - 其余组的失败数比第 2 批少;
   - 剩下的失败逐条登记理由(只允许 `phase2-later`,或者有理由的组)。
4. 性能：第 3 批的 `sum(a+b)` 退化不超过 5%;本批两个不含报错函数的用例，退化不超过 2%。
5. 故障注入证据。
6. 提交：在第 3 批的三个提交之外，加两个:
   - `[Feature] Evaluate the Spark conditional expressions lazily when a branch can raise an error`(BE);
   - `[Feature] Keep the raising Spark expressions inside their conditional branches`(FE)。
   也可以并进第 3 批对应的 BE/FE 提交，但提交说明要分段写清。
7. 完成汇报合并成一份，按第 3 批 §6 写，另加上本批的故障注入、性能数字和 §3.4 第 2 条的检查结论。
