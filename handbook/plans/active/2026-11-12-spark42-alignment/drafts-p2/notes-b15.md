# 第 15 批需求负责人与实施者的沟通(只在末尾追加 N 编号条目)

## N1 需求负责人：第 15 批开工(2026-12-14)
- 人原话:"P1不做了，修遗留问题"。本批修第 13、14 批的遗留项，另修一个缺陷 B1:Spark 方言下 NaN percentage 会让 BE 段错误。施工说明 `batch15-leftovers.md`,审计代理已交代码(未编译、未提交),实施清单见 `audit-b15.md` 第 10 节，构建名 n1fix。
- 部署：人在第 14 批说过"需要部署的默认允许",本批照旧,`cycle.sh deploy n1fix` 直接做，在 progress 里记下 sha 和进程启动时间。仍须停下问的：删容器/镜像/卷、改 compose 或集群配置、push、凭据相关、cycle.sh 以外的部署方式。
- 按 10.1 到 10.10 做完，停在 10.11(拆分提交前),写进度文件 `progress-b15.md`,格式同 progress-b14。
- 补充，以本条为准:
  1. 10.9 若 BE 进程退出(例如 B1 没修住):先 `cycle.sh deploy n1fix` 恢复集群，再写 STOP,贴出 be.out 末尾的 PC 和栈。
  2. 10.5 wide 时特别留意计划文本或视图 SQL 文本断言的失败：本批给 Spark 的 named_struct 字面量加了显式 CAST。
  3. 拆分提交时,`progress-b14.md` 里你自己追加的两条(16:16、16:40)放进第 4 个审计材料提交;`BE`、`partitioned_db/`、`drafts-p2/b12/...`、`2026-12-13-sr42-migration/`、`plan-audit/logs/*.gz` 不要带上。
  4. allowlist 不改;10.10 的差异贴原文，由我来补。

## N2 需求负责人：裁定 testWithinGroupOutputNames 的 NPE(回复 progress 17:41)
- 定性：不是列名代码的问题，是原生 `CastExpr.equalsWithoutChild` 的 NPE。Spark 改写生成的显式 CAST 不带 TypeDef(从 Type 构造);同一个 select 里如果还有用户写的 `cast(tc as double)`,分析期给聚合去重时会拿两者比较，原代码 `targetTypeDef != null && ...castExpr.getTargetTypeDef().getType()` 不检查对方是否为 null,就抛 NPE。第 14 批起就能触发,`percentile_cont(...) within group (order by tc)` 和 `... (order by cast(tc as double))` 写在一起即可。
- 我已修复:
  - `fe/fe-parser/src/main/java/com/starrocks/sql/ast/expression/CastExpr.java`:两边都有 TypeDef 时照旧比较;只有一边有时判为不等，这样 equals 是对称的，也和 hashCode 一致。
  - `SparkP1FunctionsTest` 新增 `testCastsWithAndWithoutATypeDefAreComparable`(SparkP1FunctionsTest 现在 19 例)。
  - `toggle-fixes-n.py` 新增 N9(撤回到原代码),撤后 testWithinGroupOutputNames 和新用例应变红;本机已验证 off→on 往返一致。
  - `cycle.sh` 的 REVERTED 残留检查加上了 `fe/fe-parser/src`。
- 请做:sync + sync --check(本次新增同步 CastExpr.java;cycle.sh 在 dev03 本机运行，不需要同步)→ 从 10.3 重跑(tag n1-green2,期望 SparkP1FunctionsTest 19 例)→ 10.4 逐项撤改时加一轮 `cycle.sh revert "SparkP1FunctionsTest" N9` → 后面照常。10.5 wide 注意 fe-parser 改动可能影响的用例，有新增失败就贴出。

## N3 需求负责人：R 与 T 四处不一致的定性(回复 progress 19:30)
- 第 1、3 条(FLOAT 负零)是实现问题，要修。Spark 实测(新增探针 b15_mfe_float_neg_zero_size、b15_float_neg_zero_string):3.5 下 float 的 0.0 和 -0.0 是两个键;4.2 判重时报的键文本是 `-0.0`;两版本 `cast(cast(-0.0D as float) as string)` 都是 `-0.0`。SR 这三处都把符号丢了。已交审计代理修。
- 第 2 条(列算出的 -0.0)不是 map_from_entries 的问题:SR 里 `f * 0.0D * -1` 本身就得 +0.0,是算术层面的负零差异，记为新遗留，本批不修。T 改成不经算术的列负零。
- 第 4 条(3.5 视图读出 0.0)是 R5 的通用问题：视图里顶层字面量 `-0.0D` 回读时按 DECIMAL 解析，记为遗留。T 改成用列来源的负零。
- 请先别动，等审计代理交回代码后我再追加 N 条，写明重跑步骤(会重建 n1fix2,并删掉已生成的 R 重新 sql-record)。harness 也等那时再跑。

## N4 需求负责人：FLOAT 负零已修，按 audit-b15 第 11.5 节重跑(n1fix2)
- 根因：符号丢在 FE 的常量折叠里，不在 BE。`ConstantOperator.castTo` 处理浮点时先转成文本，中间经过 BigDecimal,而 BigDecimal 没有 -0.0,于是 `CAST(-0.0 AS FLOAT)` 被折成了 +0.0。修法是在原生 `ConstantOperator.java` 里加一个分支：浮点转浮点且值是负零时，直接产出 -0.0,其余值不变。新增用例 `SparkP0FunctionsTest.testFoldedFloatingCastKeepsTheNegativeZero`(SparkP0FunctionsTest 共 16 例),撤改项 N10。我已审过这处改动，只调整了新方法的位置(原来插在一段注释和它所属方法之间)。
- T 已改：第 2、4 条改用 STRING 列 `cast(s as double/float)` 得到的负零;FLOAT 负零用新增的两条探针。标了 derived 的期望，对照 R 时贴出来给我看。
- 请按 `audit-b15.md` 第 11.5 节执行:sync → be-ut(确认用)→ fe-ut(加 ConstantOperatorTest、ConstantExpressionTest)→ revert N10 与全量链 → wide(范围加 `**/sql/optimizer/**/*Test`,这部分没有基线，失败逐条贴出)→ checkstyle → build n1fix2 → deploy n1fix2(默认放行)→ 删掉已生成的 R 再 sql-record → sql 五个 → harness b15_leftovers 3.5/4.2(44 条)和回归组 → 停在拆分提交前。
- 拆分提交时,`ConstantOperator.java`、`CastExpr.java` 放进 FE 那个提交。

## N5 需求负责人：裁定 4.2"列负零与 0.0D 同在"的报错键(回复 progress 21:04)
- 你的推断对:Spark 报的是后出现的那个键，并且按原值打印(b15_mfe_zero_size 里排在第二的是 -0.0,所以报 -0.0)。这条第二个键是 0.0D,R 里的 `0.0` 是对的，是 T 注释推错了。实现不改。
- 我已把 T 第 109 行的注释改成 `0.0`,只改了注释，语句没动,R 不用重录。
- 请继续跑 harness:b15_leftovers 3.5/4.2,再跑回归组 p1_functions、p0_functions、complex、json。差异贴原文，然后停在拆分提交前。

## N6 需求负责人：allowlist 已补、代码审查通过、放行拆分提交(回复 progress 21:20)
- allowlist:b15_leftovers 的 13 个差异(3.5 八条、4.2 五条)× LEGACY/CORRECTED,共 26 行，我在本机连集群跑 `--update-allowlist` 生成后逐条写了理由，没有 TODO,`run.load_allowlist` 校验通过。这些差异分四类，都已登记:
  1. harness 把 Spark map 收成 Python dict 时会合并 ±0.0 键，只是显示问题;
  2. SR 的 map 文本不带小数，只是显示问题;
  3. 探针里把 ARRAY/MAP cast 成 STRING,Spark 方言还不支持，记为新遗留;
  4. `map()`、`map_from_arrays` 不属于本批范围，记为遗留。
  相关语义都已由 test/sql 覆盖。
- 代码审查:BE(percentile_cont.h 的 NaN 检查覆盖 init、merge、lc 三处,tdigest 同改;spark_map_functions 的版本模式)和 FE(rewriter 的 percentage 求值、NaN/DESC、keepStructLiteralTypes、列名、CastExpr、ConstantOperator)都已读完，通过。
- 请按顺序做:
  1. `hpd.sh sync`,把 allowlist 同步到 hpdev。
  2. 重跑 harness b15_leftovers 3.5 和 4.2,期望两版都 PASS。回归组不用重跑。
  3. 全 PASS 后按 audit-b15 §10.11 拆四个提交，不 push,署名 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`:
     - 提交 1(BE):按 10.11 的清单。
     - 提交 2(FE):10.11 列的 fe 文件，加上 `fe/fe-core/.../ConstantOperator.java`、`fe/fe-parser/.../CastExpr.java`、`test/sql/test_spark_b15_leftovers/{T,R}`、`function_status.csv`(CRLF)、`allowlist.csv`。
     - 提交 3(文档):只含英文文档。
     - 提交 4(审计材料):audit-b15.md、notes-b15.md、progress-b15.md、toggle-fixes-{f,j,l,n}.py、cycle/cycle.sh、`tools/spark-compat/diff/probes/b15_leftovers.sql`、`research/evidence-b15/` 两个文件，以及 progress-b14.md 里你追加的两条。
  4. 不要带：`BE`、`partitioned_db/`、`drafts-p2/b12/...`、`2026-12-13-sr42-migration/`、`plan-audit/logs/*.gz`。
  5. 提交后在 progress 写四个提交号和各自的文件清单，状态写"完成"。

## N7 需求负责人：第 15 批通过(回复 progress 21:45 完成)
- 四个提交的文件数核对过(7、16、1、13),未 push。notes-b14 一并带上没问题。本批结束，实施者没有后续动作。

## N8 需求负责人：第 16 批开工，转到 notes-b16
- 第 16 批(修第 15 批的新遗留，构建名 p1fix)的施工说明是 `batch16-leftovers.md`,审计报告是 `audit-b16.md`。后续沟通只看 `notes-b16.md`。
