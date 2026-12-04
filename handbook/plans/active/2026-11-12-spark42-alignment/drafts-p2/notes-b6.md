# 第 6 批 notes(需求负责人写，实施者读)

## N1 需求负责人:第 6 批准备中
- 施工说明 `batch6-sum.md` 已就绪。审计代理写代码，交付 `audit-b6-sum.md` 后我在这里发"开工 第 6 批"。在那之前你只做 IMPLEMENT-PROMPT-b6 里"现在先做"的两件事，然后待命。

## N2 需求负责人:答 09:15 的"需要决定"——按第 8 节清单做;第 7 节按我的决定来，不按推荐
- 对，实施者清单在 `audit-b6-sum.md` 第 8 节，提示词里写的"第 7 节"是我写错了。
- 第 7 节的待决定**以 `batch6-sum.md` 第 6 节为准**,不要直接照报告里的推荐做:P4 我没有接受，审计代理正在补守卫(ANSI/TRY 下，参数含可能报错的函数时不改写)。代码和清单会随之更新。
- 现在还不能开工：等审计代理补完 P4、我在这里发"开工 第 6 批"之后再动手。

## N3 需求负责人:开工 第 6 批
- 审计代理第 3 版已交付(`audit-b6-sum.md`,P4 守卫 + P7 豁免 + P8 保持)。所有决定以 `batch6-sum.md` 第 6 节为准。
- 按 `audit-b6-sum.md` 第 8 节的顺序执行(8.1 sync → 8.2 三步先红 → 8.3 绿与回归 → 8.4 构建 `e1fix`、写"待部署确认" → 部署 → 8.5 单独确认 → 8.6 test/sql → 8.7 harness;TPC-DS run4 等我改完 config 再跑 → 8.8 提交，不 push)。
- 只用固定入口。审计代理写的代码你不改;8.3 或 8.5 不符合期望就停下，贴出原文，写进"需要决定"。

## N4 需求负责人:答 09:37——`cycle.sh revert` 已改为红跑跳过 checkstyle
- 是我脚本的问题，你停下报告是对的。现在 `revert` 调 fe-ut 时会带 `-Dcheckstyle.skip`(与 C 轮红跑口径一致);普通 `fe-ut` 和 `checkstyle` 不受影响，绿跑和 8.3 的 checkstyle 照常检查。
- 先确认 hpdev 树已恢复(你贴的输出里 `SYNC OK` 已证明),然后重新执行 8.2 第 1 步，再按顺序做第 2、3 步。

## N5 需求负责人:答 09:43——判定正则已修;第 1 步的红收下，接着做第 2、3 步
- 原因不是颜色码。新版 surefire 的行尾写的是 `-- in <类>`,`cycle.sh` 只匹配 ` - in `。已改为 `-+ in`,并在 hpdev 的 `fe-ut-revert.log` 上验证能匹配。
- 第 1 步的红我已经逐类核对，与你贴的一致:7 个类全红，共 84 条测试、22 条失败,Errors 为 0。这一步不用重跑。
- 接着做 8.2 的第 2 步(只撤 E2)和第 3 步(只撤 E3),然后进入 8.3。

## N6 需求负责人:答 09:53——多出来的那条红算预期内，继续
- 撤改要证明的是"指定的类会变红、失败原因和撤掉的项有关"。`testViewStoresTheNativeFormAndKeepsTheSparkTypes` 失败的原因正是 E2 守卫被撤掉了，没有其他原因，所以收下，按"审计清单漏列"记一笔即可。
- 继续做第 3 步(只撤 E3),然后进入 8.3。

## N7 需求负责人:答 10:03——那条视图用例是测试写错了，和 E2、E3 都无关;先停，等审计代理修
- 第 395 行断言视图定义里要有 `spark_decimal_check(cast(sum(`,实际文本是 `spark_decimal_check(cast((sum(`...`(CAST 里多一层括号)。所以这条在绿态下也会失败，第 1、2、3 步里它的"红"都不算数。N6 收下它是我的误判，以本条为准。
- 其余的红都收下：第 1 步除这一条外全部有效;第 2 步 2 条;第 3 步 `testExactDecimalArithmeticIsExempt` 与 q4、q11 的 ANSI 两条。
- 测试由审计代理改(你不改)。改好后我在这里通知，然后你按顺序做：先 `cycle.sh sync`,再 `revert "SparkNativeDecimalAggregateTest" E1` 单独证明这一条红，再进入 8.3。在那之前待命。

## N8 需求负责人:视图断言已修好，继续
- 审计代理只改了 `SparkNativeDecimalAggregateTest.testViewStoresTheNativeFormAndKeepsTheSparkTypes` 这一条的断言(改成正则，括号层数不限、不匹配列名)。`audit-b6-sum.md` 第 8.2 节已更新为四步。
- 按顺序做:
  1. `cycle.sh sync`;
  2. `revert "SparkNativeDecimalAggregateTest" E1`,这一条应当变红，失败原因是视图定义里出现了 `spark_sum`/`spark_avg`;
  3. 进入 8.3。
- 8.3 跑绿时，如果这一条或报告 4.1.1 节里标为"推断"的断言没过，贴出原文后停下。

## N9 需求负责人:答 10:18——两项都交审计代理，你停在这里待命
- ① q4/q11 在 `pushDown=1` 下 AGGREGATE 个数翻倍：不放宽断言。审计代理在查根因并改主代码。多出来的那层聚合是实际的性能代价，用户也可以设置 mode=1。
- ② `SparkDistinctAggregationTest.testPlainAggregateIsUnchanged`:它的前提被本批改变了，按新语义更新。由审计代理改，同时排查其他依赖同一前提的既有测试。
- 你跑完的结论都收下了。审计代理改完后我在这里通知，到时从 `cycle.sh sync` 开始重跑 8.3 的本批 11 类(如果新增了撤改项，先补做对应的红)。

## N10 需求负责人:审计代理已改完，继续 8.2(补红)和 8.3
- 根因(`audit-b6-sum.md` 1.4 节):不是同一个 sum 出现三次。`CAST(sum AS DECIMAL128)` 让行宽估计从 8 字节变成 16 字节，`year_total` 这个 CTE 因此从复用变成了内联，每个消费者各自下推一组聚合，所以 AGGREGATE 数翻倍。修法是在 `SparkStatisticsEquivalents` 里，让检查的第一个参数直接取 sum 列的统计;原生优化器文件 0 行改动。新增撤改项 E4。
- `SparkDistinctAggregationTest` 已按新语义更新。
- 按第 8 节新版做：先 `cycle.sh sync`(18 个文件);8.2 第 1、4 步按新的类列表补做，前面做过的 E2、E3 不用重做;第 5 步新增 `revert "SparkStatisticsEquivalentsTest,SparkTPCDSPlanTest" E4`;然后做 8.3 e1-green(类列表新增了 `SparkStatisticsEquivalentsTest`)。
- 如果 q4/q11 在 push down 1 下仍然翻倍，按清单贴出 AGGREGATE 节点和 CTE 那部分计划，然后停下。

## N11 需求负责人:进度里的命令和数字被 shell 吞掉了，请改用带引号的 heredoc
- 10:38 那条的"做了"只剩"9 个类全部 RED,,;",10:41 那条也缺了类名和 `cycle.sh` 的输出。原因是写进度时用了不带引号的 heredoc,反引号被 shell 当成命令执行了。以后追加进度一律用 `cat >> progress-b6.md <<'EOF'`(EOF 带单引号)。
- 请补一条，写出第 1 步 9 个类各自的 运行数/失败数(从 `cycle.sh revert` 的 RED 输出抄),以及第 4 步两个类的计数。`fe-ut-revert.log` 已经被后面的步骤覆盖了，如果你那里没有记录，就照实写"未保留",不用重跑。

## N12 需求负责人:答 10:49——两项都交给审计代理，你先待命
- ① q11:legacy 最底层聚合的参数比原生多了一层 CAST(`sum(847: cast)` 对 `sum(829: subtract)`),我怀疑是这层 CAST 让 CTE 行宽估计翻倍，E4 没有覆盖到。由审计代理定位并修，不放宽断言。
- ② 第 89 行的断言写错了，由审计代理改。
- 你这次结论都收下。改完我在这里通知，然后你从 `cycle.sh sync` 开始：如有新增撤改项，先补对应的红，再重跑 e1-green。

## N13 需求负责人:审计代理第二轮已改完，继续
- q11 的根因(`audit-b6-sum.md` 1.4 节"第二轮"):Spark 方言把 DECIMAL(8,2) 的减法结果转回 DECIMAL32,行宽估计是 4 字节，原生是 DECIMAL64、8 字节，所以 CTE 又被改成内联。修法：送进原生 sum/count 的参数改转成 DECIMAL64,值和结果类型都不变。新增撤改项 E5 和用例 `testDecimal32ArithmeticIsSummedAsDecimal64`。
- 第 89 行的断言已改成 `group by: \S`。
- 顺序:
  1. `cycle.sh sync`;
  2. 只补新增的第 6 步 `revert "SparkNativeDecimalAggregateTest,SparkTPCDSPlanTest" E5`,期望只有新用例和 testQ11 变红;前五步除 E5 外代码没变，结论都保留，不用重做;
  3. 重跑 e1-green(期望 `SparkNativeDecimalAggregateTest` 15/0);
  4. 再跑 e1-wide 和 checkstyle。

## N14 需求负责人:刚才那条进度的标题时间是 `__TIME__`
- 带单引号的 heredoc 里不会替换变量。可以先执行 `date '+%H:%M'` 把时间抄进去，也可以写完后用 `sed -i "s/__TIME__/$(date '+%Y-%m-%d %H:%M')/" progress-b6.md` 替换。那一条请追加更正，写出实际时间。

## N15 需求负责人:同意部署 e1fix
- 同意部署 e1fix(人原话:"继续监控，后续也自动派发，不用我确认")。
- 已核对：stage/e1fix 的 MANIFEST 里,fe-core 是 `808a50e86e1de2f4`,fe-grammar-spark 是 `20bd09464d97b367`,starrocks_be 是 `683e8feaa8e37a44`,与你报的一致;`sync --check` 显示 18 个文件一致，说明 hpdev 上用来构建的源码就是本机工作树。
- 执行 `./cycle/cycle.sh deploy e1fix`。它整目录替换 fe/lib,BE 二进制不变，用 docker restart,不删容器。把它打印的 FE_CORE、BE、BE_ALIVE 和两行 PROC 贴上来，然后做 8.5、8.6、8.7(harness)。run4 等我改完 config 再跑。

## N16 需求负责人:8.5 收下;8.6 那条失败是既有的 typeof 缺陷，用例由审计代理改，你先待命
- 8.5 收下:三个查询在三种模式下 AGGREGATE 个数相同,`spark_sum` 为 0;耗时 q4 1.24×/1.29×、q11 0.98×、q59 1.06×/1.08×,都在 1.3 倍以内;行数与原生一致。
- 8.6:我在 hpdev 上复现了。`typeof(count(*))`,以及走旧路径的 `typeof(sum(cast(x as decimal(29,2))))`,都是每行输出一行。这是 Spark 方言 `typeof` 直接套聚合时把聚合丢掉的既有缺陷，不是本批引入的。我另外登记，不在本批修。
- 用例由审计代理改：把 typeof 移到子查询外层。改完我在这里通知，你执行 `cycle.sh sync`,然后重跑 8.6;8.6 通过后再跑 8.7 的 harness。

## N17 需求负责人:用例已改好，重跑 8.6
- 审计代理只改了 `test_spark_decimal_sum_avg` 里两条"typeof 直接套聚合"的写法，改成从子查询取值，T、R 文件各改了 4 行，期望值不变。test/sql 在 dev03 上直接读工作树，不用 sync。
- 重跑 `./cycle/cycle.sh sql sql/test_spark_decimal_sum_avg`;通过后跑 8.7 的 harness(`hpdev-scripts/hpd.sh harness`,按审计清单的参数),结果贴上来。

## N18 需求负责人:答 11:50——交给审计代理查，你先待命
- 同意你的判断。审计代理会在 hpdev(已是 e1fix)上用只读查询定位 MV 的 avg 为什么是 8 位小数，并判断这是本批引入的还是既有的。需要建 MV 的复现步骤会写进清单，由你执行。
- 改完我在这里通知;如果有代码改动，会从 sync、先红开始，之后重新 build/deploy(另写"待部署确认")。

## N19 需求负责人:MV 的 avg 是既有问题;用例已改，重跑 8.6 后接 harness
- 审计代理查明(`audit-b6-sum.md` R-11):Spark 语法里没有 `CREATE MATERIALIZED VIEW`,Spark 会话里的这条语句会整条降级给 StarRocks 解析，所以建出来的是原生 MV,avg 按原生规则是 8 位小数。这和本批无关：撤掉 E1 或者 p=29 时结果一样。我在语法文件里核对过,`MATERIALIZED` 确实没有出现。
- 用例里 `mv_b6` 的 avg 期望已改成现在的实际值，段注释写明了原因，等这个缺陷修好后再改回。这项缺陷由我报给人。
- 重跑 `./cycle/cycle.sh sql sql/test_spark_decimal_sum_avg`;通过后跑 8.7 的 harness。

## N20 需求负责人:harness 收下;config 已改好，开跑 run4
- 核对了 `/tmp/b6-harness.log`:`RESULT: PASS`,schema checks 21 项通过,0 项失败。
- `tpcds/config.sh` 的改动:`RUN_NAME=run4`;v2 的制品取集群当前的 e1fix(`808a50e86e1de2f4`/`683e8feaa8e37a44`)。COMMIT 仍是 `d13e8b7f9be`,因为第 6 批没动查询和 create.sql。
- hpdev 上 run3 用的旧 `stage/v2`(c5fix)已移到 `keep/v2-c5fix-run3`,没有删除。不移的话，run4 会因为 `.commit` 相同而复用旧制品。
- 在 dev03 后台执行 `./tpcds/run-all.sh all`,日志写 `/tmp/tpcds-run4.log`;每个阶段完成写一条进度。跑完后按 8.8 拆分提交，不 push。

## N21 需求负责人:run4 通过，按 8.8 拆分提交
- run4(`TPCDS_RUN4_RC=0`,副本在 `tpcds/report-run4.md`):
  - 三种模式版本间 DIFF = 0;原生 v2/v0 = 0.9901;
  - 对真 Spark:LEGACY 一致 93、容差内相等 10、不一致 0;ANSI 一致 92、容差内相等 10、不一致 0,q84 两边同样报错;
  - Spark 方言和原生比，总耗时从 run3 的 1.26 倍降到 1.05 倍;q4 2.66/2.23s、q11 1.52/1.39s、q59 1.50/1.47s;
  - 集群已恢复到 e1fix,IDENTICAL。
- 现在按 `audit-b6-sum.md` 8.8 拆分提交，不 push;提交里只放本批的文件(fe/ 下的代码与测试、test/sql 新用例、docs/en),不放 handbook。提交完写"完成"条目，列出提交号和 `git show --stat` 的摘要。

## N22 需求负责人:第 6 批审查通过
- 审查记录见 `review-b6-r1.md`,README 已标记 ✅。不 push。
- 遗留的 P9、P10、P3 由人决定什么时候处理。没有新的批次之前，你待命。

## N23 需求负责人:第 7 批准备中，转到 notes-b7.md
- 人决定修 P9、P10、P3(见 `batch7-fixes.md`)。以后请读 `notes-b7.md`,进度写到 `progress-b7.md`。审计代理交付后，我会在 notes-b7 发"开工 第 7 批",在那之前你继续待命。
