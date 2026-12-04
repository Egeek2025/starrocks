# 第 10 批施工说明：外表上惰性重试读不到懒读列(A3)、外表边界写进文档

需求负责人 2026-11-20 写。基线是 HEAD `ed0583bc69c`(标签 `spark-p2-b9-done`),hpdev 上部署的是 h2fix。

实测结果、数据文件和脚本都在 `research-ext/README.md` 及同目录。

## 0 已定事项

人原话"按这个分法",具体是:
- A3 是 BE 缺陷，在本批修;
- B1、B4 写成已知边界，不修;
- 顺带把 `FILES()` 退回原生解析这一点写进文档。

本批不 push,跑完后再问人。

## 1 R1:惰性重试读不到懒读列(A3)

### 问题

外表(Iceberg,parquet)上的现象：
- 在 `set sql_dialect='spark'; set spark_version='4.2'; set spark_ansi_enabled=true;` 下执行 `select count(*) from extb_ice.db1.t where k = 1 and cast(s as int) > 1`,报 `[CAST_INVALID_INPUT] 'abc'`;Spark 4.2 ANSI 返回 200。
- `'abc'` 只出现在 k=2 的行里。
- 同样的数据放在内表上结果一致。
- 只要 s 列另外还有一个单列合取项(例如 `s is not null`),就不报错。

计划是对的:
```
PREDICATES: 1: k = 1, (1: k = 1) AND (spark_string_to_int_ansi(2: s) > 1)
```

### 根因(诊断者读代码并实测确认)

1. 合并项 `(k = 1) AND cast(s)` 涉及两列，走 `hive_connector.cpp:507` 的 `_decompose_conjunct_ctxs` 进入 `scanner_ctxs`,在 `GroupReader::_evaluate_compound_predicates` 里对 active chunk 求值。
2. s 是懒读列，不在 chunk 里。急切求值时,`ColumnRef::evaluate_checked`(`column_ref.cpp:53`)通过 `chunk->missing_column_provider()` 物化出整列 s,对整列做 cast 后报错。
3. 接着 `evaluate_eager_or_lazy` 走惰性重试，用的是 `be/src/exprs/selective_eval.h` 里的 `evaluate_on_rows`。它用 `chunk->is_slot_exist(slot_id)` 判断哪些列存在，懒读列不算在内:
   - `present` 为空时，退回整块求值，原样返回报错;
   - `present` 只有 k 时，子块里缺 s,报 `slot_id 2 not found`。旁证是 `cast(s as int) > cast(k as int)` 报的就是这个错。

### 要求

- 只改 `be/src/exprs/selective_eval.h`。这个文件是二期新增的，只被 `spark_dialect_hooks.h` 使用，原生文件改动为 0 行。
- 收集列时：块里没有该列、但 `chunk->missing_column_provider()` 非空且 `can_provide(slot_id)` 为真，就先 `provide` 取出整列，按 `rows` 收集进子块。这类列视为"存在"。
- 其余契约不变:
  - 空 `rows` 不求值;
  - 不读任何列的分支返回 nullptr;
  - 全选时走原块的快路径。全选时 ColumnRef 自己会向 provider 取列。
- `provide` 失败，把 Status 往上返回。
- 子块不带 provider,因为它的列都已物化。
- 注释里写明：懒读列要通过 provider 取得，不能当成表达式自己提供的列。

### 测试(先写，撤改后必须变红)

- **BE 单测**,放在 `be/test/exprs/spark_selective_eval_test.cpp` 或新建 spark_ 测试文件，由审计代理决定:
  - 造一个只含 k 列的 chunk,挂一个假的 `MissingColumnProvider`,由它提供 s 列(含 `'abc'`);
  - 表达式用 Spark ANSI 的 `AND(k = 1, spark_string_to_int_ansi(s) > 1)`,走 `evaluate_eager_or_lazy` 这一路;
  - 期望不报错，结果只在 k=1 的行上为真;
  - 再加几个用例:`present` 只含 k、provider 返回错误时 Status 往上返回、全选快路径、provider 为空时的旧行为。
- **撤改脚本**:新建 `plan-audit/toggle-fixes-i.py`,撤改项是 I1。`cycle.sh` 的 PREFIXES 和 revert-be 的 off/on 要加上 `-i`,照 `-h` 的改法。
- **端到端**:外表的 test/sql 在集群上跑不了，因为 BE 目录没有 Java 库。由需求负责人按 `research-ext/README.md` 的做法临时补库，用 `sr_run2.sh` 跑完 21 条，然后还原。期望:
  - A3 从报错变成 200;
  - 其余 20 条与上次实测相同，即 B1、B4 仍然多报错，其余都一致。

## 2 R2:docs/en

在 `docs/en/sql-reference/Spark_sql_dialect.md` 的 "known and accepted" 一节，替换"external-table boundary ... is not measured"那一条，改写成实测结论:
- **Parquet 字典过滤**:外表 parquet 的字符串列整列字典编码时，含可报错函数的单列条件会在行组打开时对整份字典求值，所以文件里只要有非法值就报错，包括本该被另一列的条件过滤掉、或 Spark 用页级裁剪根本不会读到的值。
  - Spark 在这种情况下报不报错取决于文件布局：行组、页和 column index。
  - 给一个例子。
- **`FILES()` 等表函数**:Spark 方言里，带表函数的语句会退回原生解析，ANSI 下不报错。审计代理要先在 FE 代码里核实退回的范围(是整条语句还是只限表函数本身)再写，并和 generate_series 那条合并。
- 不写 A3,本批已经修了。

## 3 分工与顺序

1. **审计代理**:
   - 写 R1 的代码与测试、R2 文档、`toggle-fixes-i.py` 和 `cycle.sh` 的扩展;
   - 交付 `audit-b10.md`,最后一节是实施者清单;
   - 不编译，不提交。
2. **实施者**,按清单:
   1. sync;
   2. revert-be I1(先红);
   3. be-ut(新测试，加上已有的 `Spark*` 惰性求值相关测试);
   4. `build i1fix`,预期只有 BE 变化;
   5. 待部署确认;
   6. deploy;
   7. test/sql 回归：第 3、4 批惰性求值的用例、b9 两个、ansi_view_freeze;
   8. harness 四组;
   9. 拆分提交:R1 用 [BugFix],R2 用 [Doc],不 push。
3. **需求负责人**:
   - 做外表端到端测试(第 1 节);
   - 审查;
   - 判断是否需要跑 TPC-DS。R1 只在列不在块里时才会走到，内表扫描不会走到，预计不需要。

## 4 验收

- BE 新测试先红后绿;已有的 Spark 惰性求值测试全部通过。
- 原生文件改动为 0 行。
- 外表 21 条:A3 变为一致，其余与上次相同。
- harness 四组新增不一致为 0;test/sql 全部 OK。
