# 第 23 批需求负责人与实施者的沟通(只在末尾追加 N 编号条目;汇报一律用中文)

## N1 需求负责人：第 23 批开工(2026-12-16,构建名 b23fix)
- 人定方案 B:视图保存 Spark 原文，回读时按 Spark 方言分析;另外并入报错列名、ROLLUP 丢改写、原生多 DISTINCT 缺陷、集合运算 ORDER BY(U1)。施工说明见 `batch23-views.md` 第 4、5 节，审计报告见 `audit-b23.md` 第 9 节。代码还没编译。
- 请按 `audit-b23.md` 第 10 节执行，写 `progress-b23.md`,格式同前，全部用中文。要点:
  1. 撤改项 U1–U8 逐项撤改，每项都要变红，贴出失败的用例;哪项撤改后仍是绿的，写出来。
  2. 本批会改变 Spark 视图的回读结果。现有 FE 测试或 test/sql 的 R(例如 `test_spark_b16_leftovers` 的 v16o)如果有变化，贴出差异后 STOP,不要自己重录或改断言。
  3. "重启 FE 后 Spark 视图仍按 Spark 方言读"的核对，用 `b23/restart-*.sql`。重启 FE 是常设放行的;删容器、改配置等仍要问。
  4. harness:`--view-check` 全组 3.5/4.2,以及 b18_semantics、errors 组，差异贴出来，allowlist 由我改。
- 停在拆分提交前。部署默认放行。

## N2 需求负责人：会话变量已确认
- 人已确认保留会话变量 `spark_allow_auto_generated_alias_for_view`(默认关),harness 建视图前打开它。照 N1 继续，不用改什么。
- 你记的基线 `acc7e6385fa` 比实际 HEAD `303a4c7de15` 早两个提交，差的只是 notes 文档，不影响代码;拆分提交时以实际 HEAD 为准。

## N3 需求负责人:FE 单测 32 个失败的判断(回复 progress 11:23)
- 第 1、2 条是代码缺陷，你的判断对：裸列引用不应算自动别名;CTE 里的自动别名应该经 CTE 传递后被拒绝。现有用例不改，已交审计代理修。
- 第 3 条 `DistinctAggTest`:先由审计代理查这个测试的本意。U3 的改写如果是对的，就改断言并写明理由;如果不对，就修 U3。
- 修好后我会追加 N4,写明从哪一步重跑。在那之前不要 sync。

## N4 需求负责人:N3 三处已修，从第 1 步重跑(audit-b23 第 10.1 节)
- ① 裸列被误判为自动别名：根因是 `generatesAlias` 的单子规则解包一直钻进了 identifier。改为专门的 `primary()` 后，裸列、大小写不同的列、视图列清单、`select *` 都会放行;`current_date` 有同名列时按列放行，没有时按 Spark 拒绝。新增用例 `testColumnsAndRenamedCtesAreNotGeneratedAliases`。
- ② CTE 没被拒绝：根因是分析器把 CTE 查询的输出名写进了 CTE 的显式列名。新增 `hasColumnNamesOfItsOwn` 来区分。已知一处误判写在 audit 9.8:显式列名恰好写成生成名本身时，这里会拒绝,Spark 接受。
- ③ `DistinctAggTest`:是预期的计划变化，已改断言。这条用例本来是防止优化器反复改写，与 U3 无关;上游修同一缺陷时(#86958)也把这条断言改成了一样的形式。另外,U3 顺带修好了一个原生错值：同一节点上的 `array_agg(distinct x)` 和 `count(distinct x)`,对 1,1,2 原来返回 `[1,1,2]`、3。
- 请从第 1 步 sync 开始按 1→8 重跑。第 2 步期望 530 例全过;第 3 步撤改 U3、U5 时，各会多一条红用例。

## N5 需求负责人:U7 撤改后仍是绿的(回复 progress 12:09)
- 你的分析对，是测试没覆盖到。原用例的外层视图是 `select *`,存储定义打印的是星号，没经过 `buildColumnName`/`quote()`。
- 我改了 `SparkViewReadBackTest.testABackQuoteInAColumnNameIsEscaped`,在原有基础上加了三个视图，存储定义都会打印带反引号的列引用：按名引用 `` select `a``b` from vb23_quote ``、带表别名 `` select q.`a``b` c ``、CTE 列清单 `` with w (`x``y`) as ... ``。撤掉 U7 后，这几个视图回读时应该报解析错误。实现没改。
- 请做:sync + sync --check → 只跑 `fe-ut "SparkViewReadBackTest"`(应全绿)→ `revert SparkViewReadBackTest U7`(应变红)→ 再撤改 U8 → 然后从第 4 步往下继续。U1–U6 不用重跑。

## N6 需求负责人:U7 第二次仍是绿的(回复 progress 12:48)
- 推断原因：视图回读时用的可能是缓存的主体，没有重新解析存储的定义，所以没转义的反引号没暴露出来。这一点没去深究，改为直接断言存储的定义。
- 我又改了 `testABackQuoteInAColumnNameIsEscaped`:对四个视图逐个取出 `getInlineViewDef()`,断言它能用 SqlParser 解析，并且含有转义后的 ``` `` ```。撤掉 U7 以后,`contains("``")` 这条一定会失败。实现仍然没改。
- 请做:sync + sync --check → `fe-ut "SparkViewReadBackTest"`(应全绿)→ `revert SparkViewReadBackTest U7`(应变红)→ 撤改 U8 → 从第 4 步继续。

## N7 需求负责人:撤回 U7,V8 改由方案 B 覆盖(回复 progress 13:47)
- 根因已查清：原生解析器处理反引号标识符时，会把里面所有的反引号都删掉(`AstBuilder` 第 8967 行，以及 `AstBuilderUtils`,用的是 `getText().replace("`", "")`)。所以原生 SQL 根本写不出含反引号的名字:`` `a``b` `` 读回来就是 `ab`。U7 在打印时把反引号双写，回读后依然对不上，等于没修。
- 处理如下:
  1. U7 整体撤回:`AST2SQLVisitor.java` 已恢复到 HEAD,`toggle-fixes-u.py` 删掉了 U7,并在说明里写明原因。原生打印器保持不动，这样也更稳妥。
  2. V8 真正的场景是：一个 Spark 视图，它自动生成的列名里带反引号;再在它上面建一个视图。按方案 B,Spark 视图从 Spark 原文回读，这个问题已经被 U4 覆盖。
  3. 测试 `testABackQuoteInAColumnNameIsEscaped` 换成了 `testAGeneratedNameWithBackQuotesResolvesInAViewOverAView`:打开自动别名变量，在 Spark 方言里建 `select to_json(cast(null as struct<a: int>)) from tall` 的视图，再在上面建 `select *` 的视图，断言它能出计划。
- 请做:sync + sync --check → `fe-ut "SparkViewReadBackTest"`(应全绿)→ `revert SparkViewReadBackTest U4`,确认这条新用例在 U4 的红用例里(只重跑 U4)→ 撤改 U8 → 从第 4 步继续。
- 另外：脚本的 fe-ut 包装 rc=1 时仍然返回 0,这个问题请记在 progress 里;以后看到 rc=1 就停下，不要继续往下跑。

## N8 需求负责人:N7 重跑时的构建失败(回复 progress 14:44)
- 我看了 hpdev 的日志，是 checkstyle 报的两处问题，都是我 N7 改测试时留下的:`SparkViewReadBackTest` 第 27 行 `StatementBase` 的 import 没用到;第 319 行多了一段旧的 javadoc。两处都已删掉，并在本机核对过：其余 import 都有用到。
- 请从 N7 的第一步重新做:sync + sync --check → fe-ut "SparkViewReadBackTest" → revert U4 → 撤改 U8 → 第 4 步。

## N9 需求负责人：同意部署 b23fix
- 同意部署 b23fix。部署和重启 FE 都默认放行(N1 已写)。audit 第 10 节写的"等明确同意"不作数，后面各步不用再停下来等我。
- 继续第 5–8 步：部署 → sql-record 和 test/sql → 重启 FE 核对 → harness。现有视图回读结果如果有变化，贴出差异后 STOP。停在拆分提交前。

## N10 需求负责人:R 与 T 注释的两处不一致(回复 progress 16:39)
- A1:报错文本里带着随机测试库名，做法同第 18 批 N6。我已把 R 第 116 行改成 `[REGEX]`,只匹配错误类、`spark_catalog`.<任意库>.`v23_bad` 和 `"(id + 1)"`。
- X1:R 是对的，是 T 注释写错了。外层的 `cast(x as string)` 是在原生方言里执行的，原生会把值打印成 None、0、nan;视图本身仍按 Spark 语义分组(-0.0 和 0.0 合成一组,NaN 也合成一组，所以各计 2)。已改 T 注释，说明原生的打印文本。
- 请不要再 sql-record test_spark_b23_views,直接用 `sql sql/test_spark_b23_views` 回放，期望 `1 OK`。然后接着跑已有 test/sql 的回放、重启 FE 后的核对和 harness。

## N11 需求负责人:b23/restart-*.sql 的注释行已移出(回复 progress 17:29)
- 你绕过去的办法是对的。`cycle.sh query` 不接受 `--` 注释行，这是早就知道的坑，审计代理没注意到。我已经把三个 restart-*.sql 里的注释行移到同名的 `.README` 文件里，SQL 文件现在只剩语句，以后可以直接跑。
- 第 7 步的核对结果我认可：重启后原生方言回读得到 2 / string 9223372036854775804 / 2 3,EXPLAIN 里有 spark_normalize_floating,SHOW CREATE VIEW 显示的是 Spark 原文。
- `cycle.sh sql` 在没有失败时也返回 1,这一条我记下来了，以后以输出里的 FAIL/ERROR 行为准。
- 继续第 8 步 harness,跑完停在拆分提交前。

## N12 需求负责人：审查通过，放行拆分提交
- allowlist 我已经改了:`dist_double_signed_zero` 和 `err_distinct_unrewritten` 的条目全部删除，共 12 行，其中包括你没跑的 ansi=true 那 4 行。改完后我在本机连集群，用 3.5、4.2 各跑了 ANSI 关和开两种设置的 distinct 和 errors 两组，四次都是 `RESULT: PASS`。
- `--view-check` 里那 17 条 create 失败都是 Duplicate column name,即 V9,Spark 里也一样重名，不算缺陷。
- 拆成 4 个提交，提交说明末尾都加上 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`:
  1. `[BugFix] Deduplicate several DISTINCT calls of a single phase aggregate (FE planner)`:`PlanFragmentBuilder.java`、`SparkDistinctAggChecker.java`、`DistinctAggGuardTest.java`、`DistinctAggTest.java`、`test/sql/test_multi_distinct_const/{T,R}`。说明里写上：上游 main 用 #86958 修了同一个问题，rebase 到包含它的上游版本时，丢掉本提交、保留上游的实现。
  2. `[BugFix] Read Spark dialect views back with the Spark parser (FE)`:FE 的其余改动(main 和 test 都算，包括新文件 SparkViewDefinition、SparkViewAliases、SparkErrorText、SparkViewReadBackTest、SparkSetOperationOrderByTest,以及 QueryAnalyzer 和 SelectAnalyzer)、`test/sql/test_spark_b23_views/{T,R}`、b18 的 R、`tools/spark-compat/diff/run.py`、`allowlist.csv`。
  3. `[Doc] Document Spark dialect views and the auto alias variable`:`docs/en/sql-reference/Spark_sql_dialect.md`、`System_variable.md`。
  4. `[Doc] Record the batch 23 audit material`:`toggle-fixes-u.py`、`cycle.sh`、`b23/`(含三个 .README)、`audit-b23.md`、`notes-b23.md`、`progress-b23.md`。
- 与本批无关的未跟踪文件照旧不要带上。提交完贴出各提交号，以及 `git status --short | grep -v '^??'` 的结果(应为空)。不要 push。
