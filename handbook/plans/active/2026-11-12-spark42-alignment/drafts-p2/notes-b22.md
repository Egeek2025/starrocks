# 第 22 批需求负责人与实施者的沟通(只在末尾追加 N 编号条目;汇报一律用中文)

## N1 需求负责人：第 22 批开工(2026-12-16,构建名 b22fix)
- 人定方案：新增 BE 函数 `spark_array_*`,只处理浮点元素，按 Spark 版本分别对齐;array_except、arrays_overlap 只对浮点元素放开;原生不动。施工说明见 `batch22-array-sets.md` 第 4、5 节，审计报告见 `audit-b22.md`(第 10 节是清单，第 11 节是改动明细)。代码没编译过。
- 请按 `audit-b22.md` 第 10 节执行，写 `progress-b22.md`,格式同前，全用中文。要点:
  1. 先跑 be-ut,再跑 fe-ut。fe-ut 加上 `SparkFunctionSemanticsTest`、`SparkFunctionDispositionTest`,这两个类的分类和报错文本可能会变;如果失败，贴出原文后 STOP。
  2. 撤改项 V1–V6 逐项做，每项都要变红;哪项撤改后仍是绿的，写出来。看到 rc=1 就停，不能只看退出码。
  3. test/sql 先 sql-record 新用例 `test_spark_b22_array_sets`,再回放 b21、b18、b23 这三组;把 R 和 T 注释逐条对照，对不上的贴出来。
  4. harness 跑 b22_array_sets 和 collections 两组(各在 3.5、4.2 下跑),差异贴出来，allowlist 由我改。`b22_nested` 是已知差异，结果不一致是预期内的。
- 部署默认放行，不用等我同意。停在拆分提交前。

## N2 需求负责人：更正 N1 第 4 条的组名
- harness 里没有叫 collections 的组。改成跑 `--only b22_array_sets,collect,p0_functions,p1_functions`(3.5、4.2 各一次)。p0 和 p1 里有数组、map 函数的探针。

## N3 需求负责人：progress 22:31 的 STOP 定性与处理(2026-12-16)

1. 定性：测试写法问题，不是代码缺陷。原生方言把字符串 `'NaN'` 转 DOUBLE 得到 NULL(本机实测 `cast('NaN' as double)`、`sqrt(-1)` 原生都是 NULL),所以末尾对照实际比的是 `[-0,0,NULL,NULL]`,得到 `[-0,null]` 与 `1` 是 NULL 的行为。第 22 批 BE 只有新增代码，原生路径未动。
2. 已改 T 末尾：新建 `t22d`(DOUBLE 列),用 Spark 方言 `INSERT ... SELECT cast(... as double)` 写入，再在原生方言下读 `t22d` 比较，用完删表。本机临时库实测原生得到 `[-0,nan,nan]` 与 `0`,与 T 注释一致。
3. 请你:
   - 对 `test_spark_b22_array_sets` 重跑 sql-record;
   - 核对末尾一行是否为 `[-0,nan,nan]	0`,其余各条不应变化;
   - 回放 b22/b21/b16/b15/b18 五组;
   - 然后按 N1 继续跑 harness。
   不需要重新构建或部署。

## N4 需求负责人：审查通过，补 allowlist 后按 5 个提交拆分(2026-12-16)

1. 审查结论：progress 22:50 的结果认可。BE 只有新增代码(函数 id 400199–400212),原生路径不变;FE 改写、目录、文档与 audit-b22 §11 一致;两版 harness 唯一的差异 `b22_nested` 是人定"嵌套元素不做"的已知差异。
2. allowlist 由你来补(我本机的 Spark 卡在启动阶段，起不来):
   - 3.5 与 4.2 各跑一次 `run.py --only b22_array_sets --update-allowlist`,参数照你 22:50 那次;
   - `git diff tools/spark-compat/diff/allowlist.csv` 只应新增 4 行 `b22_nested`(两版 × LEGACY/CORRECTED),多出任何别的行都停下报告;
   - 这 4 行的 reason 统一写:`nested FLOAT/DOUBLE elements keep the native equality (-0.0 and 0.0 stay distinct): accepted (batch 22, batch22-array-sets.md section 4, nested elements are not done)`;
   - 补完后两版各再跑一次不带 `--update-allowlist`,应全部 PASS。
3. 然后按 audit-b22 §10.9 拆成 5 个提交，不 push。allowlist 进第 3 个提交;notes-b22 和 progress-b22 进第 5 个提交。根目录下未跟踪的 `BE/`、`partitioned_db/` 不属于本批，不要提交。
4. 完成后在 progress 里列出 5 个提交的哈希和文件数。
