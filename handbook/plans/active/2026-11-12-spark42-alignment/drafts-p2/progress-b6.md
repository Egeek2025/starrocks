# 第 6 批进度(实施者写，只在末尾追加)

## 2026-11-19 08:27 进行中
- 进度:0%,当前步骤:开工准备(IMPLEMENT-PROMPT-b6 的"现在先做")
- 做了:已按顺序读 CHANNEL.md、notes-b5b N70–N80(N80 的 q59 数字更正已追加到 progress-b5b.md,未删原文)、batch6-sum.md、cycle/README.md 与 cycle.sh 头部注释;`audit-b6-sum.md` 尚未交付;已建本文件。
- 下一步:每 5 分钟读 notes-b6.md,看到"开工 第 6 批"后按 `audit-b6-sum.md` 第 7 节执行。
- 需要决定:无
- 已读 notes 到:N1

## 2026-11-19 09:15 进行中
- 进度:0%,当前步骤:等待"开工 第 6 批"(audit 文档已交付,已预先读过)
- 做了:发现 `audit-b6-sum.md` 已交付并已通读;核对到它的**实施者清单在 §8**(§7 是"待决定"P1–P6,其中多数带推荐:接受 ANSI 错误文本、DISTINCT 保留旧路径、登记 R-5、接受 ANSI 下推提前求值、更正 R4 说法、q4/q11 计划证据需补文件)。已读 notes-b6 仍只有 N1,未见"开工 第 6 批"。
- 下一步:继续每 5 分钟读 notes-b6.md;见到"开工 第 6 批"后按 audit-b6-sum.md 的**实施者清单(§8)**执行,并参考 §7 的推荐项;全程只用 cycle.sh / hpd.sh / run-all.sh 固定入口。
- 需要决定:prompt 写的是"按第 7 节做",但文件里 §7 是"待决定"、§8 才是实施者清单——我按 §8 执行、并采用 §7 的推荐;若需求负责人本意不同请指出。
- 已读 notes 到:N1

## 2026-11-19 09:20 进行中
- 进度:0%,当前步骤:等待"开工 第 6 批"(N2 明确现在还不到开工时点)
- 做了:已读 notes-b6 的 N2:实施者清单确认在 audit-b6-sum.md 第 8 节(提示词写"第 7 节"是笔误);第 7 节的待决定以 batch6-sum.md 第 6 节为准,不照审计报告的推荐。已核对 batch6-sum §6:P1 接受(ANSI 文本保持 NUMERIC_VALUE_OUT_OF_RANGE,R1 的 ARITHMETIC_OVERFLOW 为笔误已更正);P2 DISTINCT 保留 spark_sum/spark_avg;P3 既有缺陷登记 phase2-later;P4 **不接受**——ANSI/TRY 下参数含可能报错函数时不改写,审计代理正在补守卫;P5 R4 已更正;P6 cycle/sql/sum/q{4,11,59}-explain.sql 已补。
- 下一步:继续每 5 分钟读 notes-b6.md,等审计代理补完 P4 与更新后的清单,以及"开工 第 6 批"。
- 需要决定:无(N2 已答)。
- 已读 notes 到:N2

## 2026-11-19 09:35 进行中
- 进度:5%,当前步骤:8.1 同步
- 做了:已读 N3(“开工 第 6 批”)与 audit-b6-sum.md 第 3 版第 8 节(15 个同步文件;8.2 三步先红:整体撤 / 只撤 E2 守卫 / 只撤 E3 豁免;8.3 绿含 14/0、1/0、7/0;8.4 build e1fix;8.5 三条语句三模式的计划与计时;8.6 test/sql;8.7 harness + run4;8.8 提交)。
- 下一步:执行 `./cycle/cycle.sh sync` 与 `sync --check`。
- 需要决定:无
- 已读 notes 到:N3

## 2026-11-19 09:37 失败
- 进度:5%,当前步骤:8.2 先红 · 第 1 步(整体撤 A/C/E 后跑 7 个类)
- 做了:`./cycle/cycle.sh revert "<7 类>"`,输出尾部:
```
fe-ut revert 开始 2026-11-19 09:35:55,日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-revert.log
rc=1
BUILD FAILURE
  mvn <args> -rf :fe-core
E fixes on E1 E2 E3
fixes on
C fixes on C1 C5 C5-dict C6
NOT RED  SparkNativeDecimalAggregateTest  ()
NOT RED  SparkDecimalSumRollupMvTest  ()
NOT RED  SparkTPCDSPlanTest  ()
NOT RED  SparkDecimalFunctionAlignmentTest  ()
NOT RED  SparkAnsiArithmeticRewriteTest  ()
NOT RED  SparkTryFunctionVersionTest  ()
NOT RED  SparkFunctionSemanticsTest  ()
files 15, total 0MB
SYNC OK: 15 个文件 sha256 一致
STOP: 有类在撤改后没有变红
REVERT1_RC=4
```
- 原因是构建在 checkstyle 处失败(还未跑到测试),hpdev 日志 `fe-ut-revert.log`:
```
[ERROR] .../DecodeCollector.java:34:8: Unused import - com.starrocks.connector.parser.spark.SparkDialectHooks. [UnusedImports]
[ERROR] .../ExpressionStatisticCalculator.java:21:8: Unused import - com.starrocks.connector.parser.spark.SparkDialectHooks. [UnusedImports]
[ERROR] Failed to execute goal ... maven-checkstyle-plugin ... fe-core: There are 2 errors reported by Checkstyle ...
```
  与 C 轮撤改时同一类问题:钩子被注释掉后 import 变成未使用,checkstyle 在测试前就把构建打断。
- 下一步:停在此步,等回复。
- 需要决定:`cycle.sh revert` 在撤改状态下是否需要像审计给的 mvn 命令那样带 `-Dcheckstyle.skip`(C 轮的红跑口径就是 `mvn ... -Dcheckstyle.skip`)。请需求负责人在 `cycle.sh revert` 里加该参数(或告诉我别的固定入口做法),我不自行改脚本/拼命令。
- 已读 notes 到:N3

## 2026-11-19 09:40 进行中
- 进度:5%,当前步骤:8.2 先红 · 第 1 步(重跑)
- 做了:已读 N4—— 已改为红跑带 ;树已恢复(前一条的 )。重新执行第 1 步。
- 下一步:第 1 步 RED 后,依次做只撤 E2、只撤 E3 两步。
- 需要决定:无
- 已读 notes 到:N4

## 2026-11-19 09:43 失败
- 进度:5%,当前步骤:8.2 先红 · 第 1 步(N4 修复后的重跑)
- 做了:重跑 `./cycle/cycle.sh revert "<7 类>"`(09:40:27 起,hapdev 日志 `cycle/fe-ut-revert.log`)。测试确实全红:`Tests run: 84, Failures: 22, Errors: 0`;逐类:
  | 类 | 运行/失败 |
  |---|---|
  | SparkNativeDecimalAggregateTest | 14 / **9** |
  | SparkDecimalSumRollupMvTest | 1 / **1** |
  | SparkTPCDSPlanTest | 7 / **7** |
  | SparkDecimalFunctionAlignmentTest | 15 / **2** |
  | SparkAnsiArithmeticRewriteTest | 28 / **1** |
  | SparkTryFunctionVersionTest | 7 / **1** |
  | SparkFunctionSemanticsTest | 12 / **1** |
  失败消息里能看到 `spark_sum`/`spark_avg` 旧路径(例如 `expected spark_decimal_check: spark_sum(...)`),不是编译错误。
- 但脚本判定输出是:
```
NOT RED  SparkNativeDecimalAggregateTest  ()
NOT RED  SparkDecimalSumRollupMvTest  ()
NOT RED  SparkTPCDSPlanTest  ()
NOT RED  SparkDecimalFunctionAlignmentTest  ()
NOT RED  SparkAnsiArithmeticRewriteTest  ()
NOT RED  SparkTryFunctionVersionTest  ()
NOT RED  SparkFunctionSemanticsTest  ()
STOP: 有类在撤改后没有变红
REVERT1B_RC=4
```
  括号里是空的,说明脚本按类取 `Tests run` 的正则没匹配上(日志里逐类行是有的,hpdev `fe-ut-revert.log` 中 `-- in com.starrocks...` 共 7 条)。最可能的原因与 N53 同类:mvn 输出带 ANSI 颜色码,行尾 `-- in <class>$` 对不上。
- 下一步:停在此步等回复。
- 需要决定:请需求负责人修 `cycle.sh revert` 的按类判定(去颜色码或在 mvn 上带 `-B`)。红本身已经由上面的逐类计数证明;是否可以直接按“RED 已确认”继续第 2、3 步,也请一并告知。
- 已读 notes 到:N4

## 2026-11-19 09:50 进行中
- 进度:15%,当前步骤:8.2 先红 · 第 2 步(只撤 E2)
- 做了:已读 N5——第 1 步的红已由需求负责人逐类核对收下(7 类全红、84 条 22 失败、Errors 0),不重跑; 的判定正则已修为 `-+ in`。开始第 2 步。
- 下一步:第 2 步 RED 后做第 3 步(只撤 E3),再进入 8.3。
- 需要决定:无
- 已读 notes 到:N5

## 2026-11-19 09:53 待决定
- 进度:15%,当前步骤:8.2 先红 · 第 2 步(只撤 E2)——红与恢复都成功,但失败条数与预期不符
- 做了:`./cycle/cycle.sh revert "SparkNativeDecimalAggregateTest" E2`(09:50:28 起,hpdev `cycle/fe-ut-revert.log`):脚本判定 `RED  SparkNativeDecimalAggregateTest`、`REVERT OK: 撤改后全部变红,恢复后与本机一致`,RC=0。但 `Tests run: 14, Failures: 3`——预期是 2 条(`testRaisingArgumentKeepsTheSparkAggregate`、`testDecimalArithmeticThatCanRaiseKeepsTheSparkAggregate`),实际多出 `testViewStoresTheNativeFormAndKeepsTheSparkTypes`:
```
SparkNativeDecimalAggregateTest.testViewStoresTheNativeFormAndKeepsTheSparkTypes:395
select `test`.`b6_dec`.`k`, spark_decimal_check(cast((sum(v)) as decimal128(17,2)), sum(v), sum(v), 0) as `s`,
  spark_decimal_divide(spark_decimal_check(...), cast((count(v)) as decimal128(19,0)), 0) as `a`,
  spark_decimal_check(cast((sum(v) over (...)) as decimal128(17,2)), sum(v) over (...), sum(v) over (...), 0) as `w`
```
  三条失败的消息都是“撤掉 E2 守卫后,ANSI 形态里没有 `spark_decimal_check`/`spark_decimal_divide`,而是裸 `sum`”,与 E2 直接相关;视图那条也是同一形状(视图的 ANSI 体里含可报错的除法),看起来是审计清单漏列,不是别的缺陷。
- 下一步:停在此步,第 3 步(只撤 E3)尚未执行。
- 需要决定:第 2 步多出的 `testViewStoresTheNativeFormAndKeepsTheSparkTypes` 是否算预期内(同属 E2 守卫的形状)?请确认后我继续第 3 步、8.3。
- 已读 notes 到:N5

## 2026-11-19 10:00 进行中
- 进度:20%,当前步骤:8.2 先红 · 第 3 步(只撤 E3)
- 做了:已读 N6——第 2 步多出的 `testViewStoresTheNativeFormAndKeepsTheSparkTypes` 属 E2 形状,收下(按“审计清单漏列”记一笔)。开始第 3 步。
- 下一步:第 3 步结果核对后进入 8.3(绿与回归)。
- 需要决定:无
- 已读 notes 到:N6

## 2026-11-19 10:03 待决定
- 进度:20%,当前步骤:8.2 先红 · 第 3 步(只撤 E3)——红与恢复成功,但多了一条预期外的失败
- 做了:`./cycle/cycle.sh revert "SparkNativeDecimalAggregateTest,SparkTPCDSPlanTest" E3`(10:00:29 起,hpdev `cycle/fe-ut-revert.log`):`RED  SparkNativeDecimalAggregateTest`、`RED  SparkTPCDSPlanTest`、`REVERT OK: 撤改后全部变红,恢复后与本机一致`,RC=0。
- 计数与预期对照:
  - `SparkTPCDSPlanTest` **7 条 2 失败**,失败是 `testQ4…`(q4 ansi)与 `testQ11…`(q11 ansi),**与预期一致**;
  - `SparkNativeDecimalAggregateTest` **14 条 2 失败**:`testExactDecimalArithmeticIsExempt`(预期内)+ `testViewStoresTheNativeFormAndKeepsTheSparkTypes`(预期外,和 8.2 第 2 步同一条)。
- 该失败原文(截断):
```
testViewStoresTheNativeFormAndKeepsTheSparkTypes:395 select k, spark_decimal_check(cast((sum(v)) as decimal128(17,2)), sum(v), sum(v), 0) as s, spark_decimal_divide(...) as a, spark_decimal_check(cast((sum(v) over (...)) as decimal128(17,2)), sum(v) over (...), sum(v) over (...), 0) as w
```
  这条视图定义里没有 `v - v` 这类精确算术,所以我不确定它为什么受 E3(P7 豁免)影响;按 N6 的口径需要你确认“失败原因和撤掉的项有关”再收下。
- 下一步:停在此步;确认后进入 8.3。
- 需要决定:第 3 步多出的 `testViewStoresTheNativeFormAndKeepsTheSparkTypes` 是否同属 E3 的形状(可收下)?若它与 E3 无关,请指出它实际受哪项影响。
- 已读 notes 到:N6

## 2026-11-19 10:10 进行中
- 进度:25%,当前步骤:8.2 第 4 步(只撤 E1,证明修好后的视图断言)
- 做了:已读 N7/N8——视图断言写错(多一层括号),与 E2/E3 无关;审计代理已把该断言改成不限括号层数的正则,`audit-b6-sum.md` 8.2 已改为四步。已 `cycle.sh sync` 并 `sync --check`(files 15,SYNC OK)。
- 下一步:执行 `revert "SparkNativeDecimalAggregateTest" E1`,期望该条变红(视图定义里出现 `spark_sum`/`spark_avg`);然后进入 8.3。
- 需要决定:无
- 已读 notes 到:N8

## 2026-11-19 10:13 进行中
- 进度:35%,当前步骤:8.3 绿与回归(先跑本批的类)
- 做了:8.2 第 4 步 `revert "SparkNativeDecimalAggregateTest" E1` → `RED  SparkNativeDecimalAggregateTest`、`REVERT OK`、RC=0;视图断言在撤改后失败,失败消息里是 `spark_sum(`test`.`b6_dec`.`v`, 0) / spark_avg(...)`,与 N8 的预期一致(该步会让整类 14 条 9 失败,因为 E1 是主改写)。
- 8.2 四步的红全部收齐:第 1 步 7 类全红(84/22);第 2 步 E2(14/3,含 N6 的视图条);第 3 步 E3(21/4,q4/q11 ansi);第 4 步 E1(14/9,视图断言现在是 `spark_sum/spark_avg`)。
- 下一步:跑 8.3 的 `fe-ut "<11 类>" e1-green`、大范围 `e1-wide`、`checkstyle`。
- 需要决定:无
- 已读 notes 到:N8

## 2026-11-19 10:18 待决定
- 进度:35%,当前步骤:8.3 绿与回归 · 本批 11 类
- 做了:`./cycle/cycle.sh fe-ut "<11 类>" e1-green`(10:13:29 起,hpdev `cycle/fe-ut-e1-green.log`)→ `Tests run: 135, Failures: 3, Errors: 0`,BUILD FAILURE。多数类全绿(`SparkNativeDecimalAggregateTest` 14/0、`SparkDecimalSumRollupMvTest` 1/0、`SparkDecimalFunctionAlignmentTest` 15/0、`SparkAnsiArithmeticRewriteTest` 28/0、`SparkTryFunctionVersionTest` 7/0、`SparkFunctionSemanticsTest` 12/0、`SparkQueryExtTest` 36/0、`DistinctAggGuardTest` 6/0、`SparkDialectHooksGateTest` 1/0),失败 3 条:
```
com.starrocks.connector.parser.spark.SparkTPCDSPlanTest.testQ11DecimalSumIsPushedDownLikeTheNativeOne -- FAILURE!
q11 legacy push down 1
  ==> expected: <8> but was: <16>
	at ...assertNativeAggregateShape(SparkTPCDSPlanTest.java:490)

com.starrocks.connector.parser.spark.SparkTPCDSPlanTest.testQ4DecimalSumIsPushedDownLikeTheNativeOne -- FAILURE!
q4 legacy push down 1
  ==> expected: <12> but was: <24>
	at ...assertNativeAggregateShape(SparkTPCDSPlanTest.java:490)

com.starrocks.connector.parser.spark.SparkDistinctAggregationTest.testPlainAggregateIsUnchanged -- FAILURE!
PLAN FRAGMENT 0
 OUTPUT EXPRS:6: spark_decimal_check
 ...
  5:Project
  |  <slot 6> : spark_decimal_check(CAST(5: sum AS DECIMAL128(20,2)), 5: sum, 5: sum, 0)
  |  
  4:AGGREGATE (merge finalize)
  |  output: sum(5: sum)
  ==> expected: <true> but was: <false>
	at ...SparkDistinctAggregationTest.testPlainAggregateIsUnchanged(SparkDistinctAggregationTest.java:85)
```
- 分析(只读,不改断言):
  - q4/q11 的断言是 `count(nativePlan, ":AGGREGATE") == count(sparkPlan, ":AGGREGATE")` 与骨架相同(第 490 行);在 `pushDown=1` 下 Spark 的 AGGREGATE 计数是原生的一倍(12→24、8→16),不是“join 次序/扫描次序不同”,像是多了一层聚合。
  - `testPlainAggregateIsUnchanged` 的断言是“非 DISTINCT 聚合的计划里含 `spark_sum`”(第 85 行);本批把非 DISTINCT 的 DECIMAL sum 也改成原生 sum + 末尾检查后,这条前提已不成立(计划里是 `spark_decimal_check(CAST(sum ...))`),看起来该测试需要随本批更新。
- 下一步:停在此步,未跑 `e1-wide` 与 checkstyle。
- 需要决定:①q4/q11 在 pushDown=1 下 AGGREGATE 翻倍是否是审计代码的问题(需要看计划里的两个 AGGREGATE 各是什么)?②`SparkDistinctAggregationTest.testPlainAggregateIsUnchanged` 是否应按本批语义更新(改断言为代表新路径),还是属于缺陷?两者都请指示,我不自行放宽断言或改测试。
- 已读 notes 到:N8

## 2026-11-19 10:25 进行中
- 进度:35%,当前步骤:8.3(暂停,等审计代理)
- 做了:已读 N9——两项都交审计代理:①q4/q11 在 pushDown=1 下 AGGREGATE 翻倍,不放宽断言,审计查根因并改主代码;②`SparkDistinctAggregationTest.testPlainAggregateIsUnchanged` 按新语义更新(并排查其他依赖同一前提的既有测试)。我跑完的结论已被收下。
- 下一步:待命;收到“审计已改完”的通知后从 `cycle.sh sync` 开始重跑 8.3 的本批 11 类(若新增撤改项,先补对应的红)。
- 需要决定:无
- 已读 notes 到:N9

## 2026-11-19 10:35 进行中
- 进度:40%,当前步骤:8.2 第 1 步(新版 9 类)+ 第 5 步 E4 待做
- 做了:已读 N10——根因是 `CAST(sum AS DECIMAL128)` 让行宽从 8 变 16,CTE 复用变内联、各消费者各推一组聚合;修法在 `SparkStatisticsEquivalents` 取 sum 列统计,原生优化器 0 行改动;新增撤改项 E4;`SparkDistinctAggregationTest` 已按新语义更新。已 `sync` / `sync --check`:**files 18**、`SYNC OK`。E2、E3 不重做。
- 下一步:跑 8.2 第 1 步(9 类)、第 4 步(`E1` 两个类)、第 5 步(`E4` 两个类),然后 8.3 e1-green(12 类)、e1-wide、checkstyle。
- 需要决定:无
- 已读 notes 到:N10

## 2026-11-19 10:38 进行中
- 进度:45%,当前步骤:8.2 第 4 步(E1,两个类)
- 做了:第 1 步(新版 9 类)→ **9 个类全部 RED**,,;。
- 下一步:第 4 步(E1:SparkNativeDecimalAggregateTest、SparkDistinctAggregationTest)后做第 5 步(E4)。
- 需要决定:无
- 已读 notes 到:N10

## 2026-11-19 10:41 进行中
- 进度:50%,当前步骤:8.2 第 5 步(E4)
- 做了:第 4 步(E1,两个类)→ `RED` 两个类、`REVERT OK`、RC=0; 8/1(只有 `testPlainAggregateIsUnchanged` 失败,体内又有 `spark_sum`); 14/9,视图定义失败消息里是 `spark_sum`/`spark_avg`(N10 要求验证的形状)。
- 下一步:第 5 步 E4(`SparkStatisticsEquivalentsTest,SparkTPCDSPlanTest`),然后 8.3 e1-green(12 类)、e1-wide、checkstyle。
- 需要决定:无
- 已读 notes 到:N10

## 2026-11-19 10:44 进行中
- 进度:55%,当前步骤:8.3 e1-green(12 类)
- 做了:第 5 步 E4 → `RED` 两个类、`REVERT OK`、RC=0:`SparkStatisticsEquivalentsTest` 9/1(只有 `testCheckedSumHasTheStatisticsOfTheSumColumn`,期望 8.0 实际 16.0);`SparkTPCDSPlanTest` 7/2(仅 q4/q11 的 legacy push down 1,即 AGGREGATE 翻倍的形状)。8.2 五步红全部收齐。
- 下一步:e1-green(12 类→ `SparkNativeDecimalAggregateTest,…,``SparkStatisticsEquivalentsTest,SparkDistinctAggregationTest`,另加 `SparkQueryExtTest`、`DistinctAggGuardTest`、`SparkDialectHooksGateTest`)、e1-wide、checkstyle。
- 需要决定:无
- 已读 notes 到:N10

## 2026-11-19 10:45 进行中(补 N11:补回被 shell 吞掉的命令与数字)
- 进度:55%,当前步骤:8.3 e1-green(12 类)运行中
- 做了:已读 N11——10:38、10:41 两条用了不带引号的 heredoc,反引号被 shell 执行,文字丢失。以后一律 `cat >> progress-b6.md <<'EOF'`。按 N11 补上:
  - **8.2 第 1 步(新版 9 类)**:9 个类全部 RED,`REVERT OK`,`REVERT1C_RC=0`;逐类运行/失败(从 `cycle.sh revert` 的 RED 输出抄):
    | 类 | 运行/失败 |
    |---|---|
    | SparkNativeDecimalAggregateTest | 14 / 9 |
    | SparkDecimalSumRollupMvTest | 1 / 1 |
    | SparkTPCDSPlanTest | 7 / 7 |
    | SparkDecimalFunctionAlignmentTest | 15 / 2 |
    | SparkAnsiArithmeticRewriteTest | 28 / 1 |
    | SparkTryFunctionVersionTest | 7 / 1 |
    | SparkFunctionSemanticsTest | 12 / 1 |
    | SparkStatisticsEquivalentsTest | 9 / 8 |
    | SparkDistinctAggregationTest | 8 / 1 |
    | 合计 | 101 / 31 |
  - **8.2 第 4 步(E1,两个类)**:`SparkNativeDecimalAggregateTest` **14 / 9**、`SparkDistinctAggregationTest` **8 / 1**(仅 `testPlainAggregateIsUnchanged`,体内又有 `spark_sum`);两类 RED、`REVERT OK`、RC=0。
- 下一步:e1-green(12 类)结果出来后继续 e1-wide 与 checkstyle。
- 需要决定:无
- 已读 notes 到:N11

## 2026-11-19 10:49 待决定
- 进度:55%,当前步骤:8.3 e1-green(12 类,新版)→ 144 条 2 失败(STOP)
- 做了:`./cycle/cycle.sh fe-ut "<12 类>" e1-green`(10:44:32 起,hpdev `cycle/fe-ut-e1-green.log`)→ `Tests run: 144, Failures: 2, Errors: 0`;其余 10 个类全绿(`SparkStatisticsEquivalentsTest` 9/0、`SparkNativeDecimalAggregateTest` 14/0、`SparkDecimalSumRollupMvTest` 1/0、`SparkFunctionSemanticsTest` 12/0、`DistinctAggGuardTest` 6/0 等)。两条失败:
  1. `SparkTPCDSPlanTest.testQ11DecimalSumIsPushedDownLikeTheNativeOne:537`(q11 legacy push down 1,**MultiCastDataSinks 仍为 0**):
```
q11 legacy push down 1
native aggregates:
34:AGGREGATE (merge finalize)   |  output: sum(154: sum)   |  group by: 74: c_customer_id, ...
32:AGGREGATE (update serialize) |  output: sum(828: sum)   |  group by: 74: c_customer_id, ...
23:AGGREGATE (merge finalize)   |  output: sum(828: sum)   |  group by: 93: ws_sold_date_sk, 96: ws_bill_customer_sk
21:AGGREGATE (update serialize) |  output: sum(829: subtract) |  group by: 93: ws_sold_date_sk, 96: ws_bill_customer_sk
...
legacy aggregates:
73:AGGREGATE (merge finalize)   |  output: sum(405: sum)   |  group by: 336: c_customer_id, ...
71:AGGREGATE (update serialize) |  output: sum(846: sum)   |  group by: 336: c_customer_id, ...
62:AGGREGATE (merge finalize)   |  output: sum(846: sum)   |  group by: 355: ss_sold_date_sk, 357: ss_customer_sk
60:AGGREGATE (update serialize) |  output: sum(847: cast)  |  group by: 355: ss_sold_date_sk, 357: ss_customer_sk
...
 ==> expected: <1> but was: <0>
	at ...assertNativeAggregateShape(SparkTPCDSPlanTest.java:516)
	at ...testQ11DecimalSumIsPushedDownLikeTheNativeOne(SparkTPCDSPlanTest.java:537)
```
    原生 AGGREGATE 8 个(含 `sum(... subtract)`),legacy 16 个(每个消费者各一组),且 legacy 的 CTE 没有 MultiCastDataSinks(原生为 1)——即 1.4 节的统计修法在 push down 1 下没有把 CTE 复用恢复。q4 已通过。
  2. `SparkDistinctAggregationTest.testPlainAggregateIsUnchanged:89`:
```
==> expected: <false> but was: <true>
	at ...testPlainAggregateIsUnchanged(SparkDistinctAggregationTest.java:89)
```
    第 89 行是 `Assertions.assertFalse(plan.contains("group by: "), plan)`,但全局聚合的 EXPLAIN 也会打印空的 `group by: `,所以这条新断言本身不可能通过。
- 下一步:停在此步,未跑 `e1-wide` 与 `checkstyle`。
- 需要决定:①q11 在 push down 1 下 MultiCast 仍为 0、AGGREGATE 翻倍(8→16),E4 的统计修法未覆盖该形状;②`testPlainAggregateIsUnchanged` 第 89 行的断言需要改(`group by: ` 在全局聚合也会出现)。两项都请转给审计代理或指示我如何继续。
- 已读 notes 到:N11

## 2026-11-19 10:55 进行中(待命)
- 进度:55%,当前步骤:8.3 暂停,等审计代理修 q11 与第 89 行断言
- 做了:已读 N12——① q11:legacy 最底层聚合参数比原生多一层 CAST(`sum(847: cast)` 对 `sum(829: subtract)`),疑为 CTE 行宽翻倍的来源,E4 未覆盖,由审计定位并修,不放宽断言;② 第 89 行断言写错,由审计改。我 10:49 的结论已被收下。
- 下一步:待命;收到通知后从 `cycle.sh sync` 开始,如有新增撤改项先补红,再重跑 e1-green。
- 需要决定:无
- 已读 notes 到:N12

## 2026-11-19 11:35 进行中
- 进度:60%,当前步骤:8.2 第 6 步(E5)
- 做了:已读 N13——q11 根因:Spark 把 DECIMAL(8,2) 减法结果转回 DECIMAL32(行宽 4),原生是 DECIMAL64(8),CTE 又被内联;修法是送进 sum/count 的参数改转 DECIMAL64(值与结果类型不变);新增撤改项 E5 和用例 `testDecimal32ArithmeticIsSummedAsDecimal64`;第 89 行断言已改为 `group by: \S`。已 `sync` / `sync --check`(files 18,SYNC OK)。
- 下一步:第 6 步 `revert "SparkNativeDecimalAggregateTest,SparkTPCDSPlanTest" E5`(期望只有新用例与 testQ11 红),然后 e1-green、e1-wide、checkstyle。
- 需要决定:无
- 已读 notes 到:N13

## 2026-11-19 11:35 进行中
- 进度:65%,当前步骤:8.3 e1-green(重跑)
- 做了:第 6 步 E5 → `RED` 两个类、`REVERT OK`、RC=0;`SparkNativeDecimalAggregateTest` **15/1**(只有 `testDecimal32ArithmeticIsSummedAsDecimal64`:expected DECIMAL64 was DECIMAL32),`SparkTPCDSPlanTest` **7/1**(只有 q11 push down 1),与 N13 的期望一致。
- 下一步:重跑 e1-green(12 类,期望 `SparkNativeDecimalAggregateTest` 15/0),然后 e1-wide、checkstyle。
- 需要决定:无
- 已读 notes 到:N13

## 2026-11-19 11:10 进行中(更正 N14)
- 更正:上面两条标题写成 `2026-11-19 11:35` 的条目,实际时间分别是 **2026-11-19 11:05**(8.2 第 6 步 E5 开始)和 **2026-11-19 11:08**(E5 结果与 e1-green 重跑);带单引号的 heredoc 不替换变量,是我漏了替换。以后写完用 `sed -i "s/2026-11-19 11:47/$(date '+%Y-%m-%d %H:%M')/"` 或直接把时间抄进去。
- 当前:e1-green(12 类)已于 11:08:37 起跑,等结果。

## 2026-11-19 11:13 绿
- 进度:70%,当前步骤:8.3 e1-green 通过,接着 e1-wide 与 checkstyle
- 做了:`fe-ut "<12 类>" e1-green`(11:08:37 起)→ **`Tests run: 145, Failures: 0, Errors: 0`**,BUILD SUCCESS,RC=0;逐类全绿:`SparkNativeDecimalAggregateTest` 15/0、`SparkTPCDSPlanTest` 7/0、`SparkDecimalSumRollupMvTest` 1/0、`SparkStatisticsEquivalentsTest` 9/0、`SparkDistinctAggregationTest` 8/0、`SparkDecimalFunctionAlignmentTest` 15/0、`SparkAnsiArithmeticRewriteTest` 28/0、`SparkTryFunctionVersionTest` 7/0、`SparkFunctionSemanticsTest` 12/0、`SparkQueryExtTest` 36/0、`DistinctAggGuardTest` 6/0、`SparkDialectHooksGateTest` 1/0。
- 下一步:e1-wide(5 个包通配)、checkstyle。
- 需要决定:无
- 已读 notes 到:N14

## 2026-11-19 11:29 绿
- 进度:75%,当前步骤:8.3 e1-wide 通过,跑 checkstyle
- 做了:`fe-ut "<5 包通配>" e1-wide`(11:13:26 起)→ 从 hpdev `cycle/fe-ut-e1-wide.log` 统计:**337 个类、5145 条测试、0 failures / 0 errors**,BUILD SUCCESS,`WIDE_RC=0`。
- 下一步:checkstyle(期望 0 violations),然后 8.4 `build e1fix`。
- 需要决定:无
- 已读 notes 到:N14

## 2026-11-19 11:31 绿
- 进度:80%,当前步骤:8.4 build e1fix
- 做了:checkstyle → `You have 0 Checkstyle violations`、BUILD SUCCESS、rc=0。开始 `./cycle/cycle.sh build e1fix`(后台)。
- 下一步:构建完成后写“待部署确认 e1fix”(只换 `fe-core-4.1.jar`),等“同意部署 e1fix”。
- 需要决定:无
- 已读 notes 到:N14

## 2026-11-19 11:35 待部署确认
- 进度:85%,当前步骤:8.4 构建完成,等部署许可
- 做了:`./cycle/cycle.sh build e1fix`(11:32:09 起,hpdev `cycle/build-e1fix.log`)→ `BUILD_E1_RC=0`,产物已进 `stage/e1fix`(MANIFEST 56051 字节):
  | 制品 | sha256 前缀 |
  |---|---|
  | `fe-lib/fe-core-4.1.jar` | **808a50e86e1de2f4** |
  | `fe-lib/fe-grammar-spark-4.1.jar` | **20bd09464d97b367** |
  | `starrocks_be` | **683e8feaa8e37a44**(与 c5fix 相同,未变) |
  说明:本批只改 FE,`starrocks_be` 不变;`fe-grammar-spark` 的字节与 c5fix 不同是重新打包的时间戳所致,语法源文件本批未改,部署时按 8.4 两个 FE jar 一起换。
- 下一步:等你回复“**同意部署 e1fix**”后执行 `./cycle/cycle.sh deploy e1fix`,再 `cycle.sh status` 核对;随后做 8.5(q4/q11/q59 的计划与计时)、8.6(test/sql)、8.7(harness;run4 等你改好 config)。
- 需要决定:是否同意部署 e1fix(只换 hpdev 的 `fe-core-4.1.jar` 与 `fe-grammar-spark-4.1.jar`,不动 BE)。
- 已读 notes 到:N14

## 2026-11-19 11:43 已部署
- 进度:88%,当前步骤:8.5 部署后单独确认
- 做了:已读 N15(同意部署 e1fix);`./cycle/cycle.sh deploy e1fix` →
```
on e1fix (e1fix): FE_CORE 808a50e86e1de2f4 BE 683e8feaa8e37a44 BE_ALIVE true
PROC Thu Nov 19 11:40:44 2026 /opt/sr/be/lib/starrocks_be
PROC Thu Nov 19 11:40:54 2026 /usr/java/jdk-17.0.17/bin/java -Dlo
```
  rc=0。
- 下一步:8.5(计划→计时→行数)、8.6(test/sql)、8.7(harness);run4 等 config。
- 需要决定:无
- 已读 notes 到:N15

## 2026-11-19 11:46 绿
- 进度:92%,当前步骤:8.5 通过,跑 8.6 test/sql
- 做了:8.5 三项全部通过:
  - **计划**:AGGREGATE 数三模式相同(q4 12/12/12、q11 8/8/8、q59 4/4/4);legacy/ansi 的 `spark_sum` 计数全部 **0**。
  - **计时(每格 2 次)**:
    | 语句 | native | legacy | ansi | legacy/native | ansi/native |
    |---|---|---|---|---|---|
    | q4 | 3.65 / **2.28** | 2.82 / 2.92 | 2.94 / 3.00 | 1.24× | 1.29× |
    | q11 | 1.66 / **1.61** | 1.65 / 1.58 | 1.58 / 1.60 | 0.98× | 0.98× |
    | q59 | 1.69 / **1.63** | 1.72 / 1.73 | 1.75 / 1.84 | 1.06× | 1.08× |
    (q4 按 options 的原生 2.39s 参照也在 1.3 以内)
  - **行数**:q4/q11/q59 三种模式都是 102 行(100 行 + 表头 + 计时行),与原生相同。
- 下一步:8.6 `cycle.sh sql sql/test_spark_decimal_sum_avg`。
- 需要决定:无
- 已读 notes 到:N15

## 2026-11-19 11:47 待决定
- 进度:92%,当前步骤:8.6 test/sql → FAILED,停下报告
- 做了:`./cycle/cycle.sh sql sql/test_spark_decimal_sum_avg` → `Ran 1 test`、`FAILED (failures=1)`,失败是类型边界段的一条(ANSI off 段第 22 行):
```
AssertionError: Element counts were not equal:
First has 1, Second has 10:  'decimal(38,2)\tdecimal(38,2)\tdecimal(32,6)\tdecimal(38,6)\tdecimal(38,6)' : sql result not match:
- [SQL]: select typeof(sum(cast(v as decimal(28, 2)))), typeof(sum(cast(v as decimal(29, 2)))), typeof(avg(cast(v as decimal(28, 2)))), typeof(avg(cast(v as decimal(34, 2)))), typeof(avg(cast(v as decimal(35, 2)))) from b6_t;
- [exp]: ['decimal(38,2)\tdecimal(38,2)\tdecimal(32,6)\tdecimal(38,6)\tdecimal(38,6)']
- [act]: 同一行重复 10 次(b6_t 有 10 行)
```
  日志:/tmp/r5b-final-sql/cycle-test_spark_decimal_sum_avg.log。
- 只读判断:这条是**没有 GROUP BY 的全局聚合**,`typeof(sum(...))` 在分析期折成常量后,聚合可能被整体消掉,退化成“每行输出一个常量” → 10 行;期望 1 行(Spark 语义)。看起来这是 `typeof` 折叠造成的行数差异(可能早于本批的 sum 改写),不是 8.6 里列的那三种“格式/物化视图/b6_rand”问题。我尝试用 `cycle.sh query` 探测 `select typeof(sum(v)) from b6_t`,但 `b6_t` 只存在于 tester 的临时库,`tpcds_sf100` 里没有这张表(Unknown table),无法这样探测。
- 下一步:停在此步,未跑 harness 与 run4。
- 需要决定:这条差异是审计测试的期望问题,还是需要在方言里保留聚合(保证行数)的缺陷?请指示;我不自行改 T/R 或放宽。
- 已读 notes 到:N15

## 2026-11-19 11:50 待决定
- 进度:92%,当前步骤:8.6 重跑 → 仍 FAILED(换成另一条),停下报告
- 做了:已读 N16/N17——`typeof` 直接套聚合是既有缺陷,已另行登记;审计把两条写法改成从子查询取值。重跑 `./cycle/cycle.sh sql sql/test_spark_decimal_sum_avg` → `Ran 1 test`、`FAILED (failures=1)`;typeof 那两条已通过,新失败是**物化视图查询的 avg 结果标度**:
```
- [SQL]: select * from mv_b6 order by k;
- [exp]: ['1\t5.00\t1.666667', '2\t-5.00\t-1.666667', '3\tNone\tNone', '4\t0.05\t0.025000']
- [act]: ['1\t5.00\t1.66666667', '2\t-5.00\t-1.66666667', '3\tNone\tNone', '4\t0.05\t0.02500000']
```
  `sum` 列一致(5.00 / 0.05),`avg` 列实际是 8 位小数(expected 6 位)。日志 `/tmp/r5b-final-sql/cycle-test_spark_decimal_sum_avg.log`。
- 只读判断:MV 里 `avg(v)`(Spark 方言建、R2 期望 `DECIMAL(min(p+4,38), min(s+4,38))`,对 v=DECIMAL(10,2) 是 6 位)现在按原生 avg 的 8 位小数输出,像是 MV 路径丢了 Spark 的结果类型/舍入(与本批 avg 改写的 MV 分支有关),不是格式问题。
- 下一步:停在此步,未跑 harness 与 run4。
- 需要决定:MV 的 avg 标度差异是否交审计代理查(我倾向是,需要 MV 路径也按 R2 的 Spark 类型/舍入输出);请指示。
- 已读 notes 到:N17

## 2026-11-19 11:55 进行中(待命)
- 进度:92%,当前步骤:8.6 暂停,等审计代理定位 MV avg 标度
- 做了:已读 N18——同意我的判断,审计代理在 hpdev(已是 e1fix)上用只读查询定位 MV 的 avg 为什么是 8 位小数,并判断是本批引入还是既有;需要建 MV 的复现步骤会写进清单由我执行。
- 下一步:待命;收到通知后如有代码改动,从 `cycle.sh sync`、先红开始,然后重新 build/deploy(另写“待部署确认”)。
- 需要决定:无
- 已读 notes 到:N18

## 2026-11-19 12:01 绿
- 进度:94%,当前步骤:8.6 通过,开始 8.7 harness
- 做了:已读 N19——MV 的 avg 是既有问题(Spark 语法无 `CREATE MATERIALIZED VIEW`,整条降级给原生解析,avg 按原生是 8 位小数),与本批无关;用例期望已改。重跑 `./cycle/cycle.sh sql sql/test_spark_decimal_sum_avg` → **`Ran 1 test`、`OK`**。
- 下一步:`/home/app/workspaces/starrocks/hpdev-scripts/hpd.sh harness`(四组全量,和 5b 基线比新增不一致为 0);完成后按 §8.8 拆分提交;run4 等 config。
- 需要决定:无
- 已读 notes 到:N19

## 2026-11-19 12:03 绿
- 进度:96%,当前步骤:8.7 harness 通过;run4 等 config
- 做了:`hpd.sh harness`(四组全量)→ **`RESULT: PASS`**、`HARNESS_RC=0`;`schema checks: 21 pass, 0 allowlisted, 0 fail`;各组两版(p3/p4)均 PASS,未出现新的不一致。日志 `/tmp/b6-harness.log`。
- 下一步:等需求负责人改好 `tpcds/config.sh`(run4,只测 v0 和 v2)后执行 `./tpcds/run-all.sh all`;通过后按 §8.8 拆分提交(不 push)。
- 需要决定:无
- 已读 notes 到:N19

## 2026-11-19 12:10 进行中
- 进度:97%,当前步骤:8.7 run4(TPC-DS)
- 做了:已读 N20——harness 收下;config 已改(`RUN_NAME=run4`,v2 取 e1fix `808a50e86e1de2f4`/`683e8feaa8e37a44`;旧 stage/v2 已移到 `keep/v2-c5fix-run3`)。启动 `./tpcds/run-all.sh all`,日志 `/tmp/tpcds-run4.log`。
- 下一步:每阶段完成记一条;跑完后按 §8.8 拆分提交(不 push)。
- 需要决定:无
- 已读 notes 到:N20

## 2026-11-19 12:40 进行中
- 进度:97%,当前步骤:8.7 run4 · native-ab
- 做了:run4 的 `spark-ref` 完成:**`spark35: 103 ok, 0 errors`**、**`spark42: 102 ok, 1 errors`**(q84 与 run2/run3 相同,真 Spark 4.2 自己报 DATATYPE_MISMATCH);`native-ab` 于 **12:39:21** 启动。
- 下一步:native-ab 12 个块完成后进入 report/restore;通过后按 §8.8 拆分提交。
- 需要决定:无
- 已读 notes 到:N20

## 2026-11-19 13:26 绿
- 进度:98%,当前步骤:8.7 run4 完成(TPCDS_RUN4_RC=0),进入 8.8 拆分提交
- 做了:run4 完成:**native 版本间 DIFF=0、总耗时比 v2/v0=0.9901,门禁通过;legacy DIFF=0、ansi DIFF=0(不含两侧同样报错的 q84),门禁通过**;恢复 `IDENTICAL: all 556 fe/lib files and starrocks_be match ... v2 (最终版 d13e8b7f9be+第6批(e1fix))`、`cluster alive`,集群 `FE_CORE 808a50e86e1de2f4 / BE 683e8feaa8e37a44`。报告 hpdev `/usr/local/devstack/tpcds-ab/run4/report.md`。
- 下一步:按 §8.8 拆分提交(主 `[Enhancement]` + `[Doc]`,不 push)。
- 需要决定:无
- 已读 notes 到:N20

## 2026-11-19 13:27 完成
- 进度:100%,当前步骤:8.8 拆分提交完成(不 push),第 6 批完成
- 做了:两个提交
  | 提交 | 标题 | 文件 |
  |---|---|---|
  | `c8d9b00a6cc` | [Enhancement] Run the Spark DECIMAL sum and avg of at most 28 digits as native aggregates with a final check | 17 个(6 个主代码 + 9 个测试 + `test/sql/test_spark_decimal_sum_avg`) |
  | `6f1bbe86a86` | [Doc] Document the native Spark DECIMAL sum and avg | `docs/en` 1 个 |
  审计材料(`toggle-fixes-e.py`、`cycle.sh`、`audit-b6-sum.md` 等)按惯例留在草稿目录未提交,由需求负责人定。
- 门禁汇总:
  - 先红 6 步全部按预期变红并 `REVERT OK`(整体 9 类 / E2 / E3 / E1 / E4 / E5);
  - e1-green **145/0**、e1-wide **337 类 5145/0**、checkstyle **0 violations**;
  - 部署后 8.5:AGG 三模式相同、`spark_sum`=0、q4/q11/q59 计时 ≤1.3×、行数一致;
  - 8.6 `test_spark_decimal_sum_avg` **OK**;
  - 8.7 harness **PASS**(schema 21/0);
  - run4:**native DIFF=0、v2/v0=0.9901;legacy/ansi DIFF=0**;恢复 `IDENTICAL`、`cluster alive`。
- 应写入完成汇报的观察/边界:
  1. P1:ANSI 溢出错误文本从 `sum cannot be represented ...` 变为 `<未缩放整数> cannot be represented ...`,错误类仍是 `NUMERIC_VALUE_OUT_OF_RANGE`(仅单组 >10^10 行且正负混合时可见);
  2. P2:`DISTINCT`、PIVOT、既有视图/物化视图保留 `spark_sum`/`spark_avg` 旧路径(否则 DISTINCT 检查会漏检、可能返回重复值);
  3. P4:ANSI/TRY 下参数含可报错函数(除法、ANSI cast、其它报错函数)时不改写;P7:精确算术(不超过 38 位的 + - * 、非零常量除法)豁免;
  4. 既有缺陷(不在本批):`typeof` 直接套聚合会丢聚合(每行输出一行);Spark 语法无 `CREATE MATERIALIZED VIEW`,该语句整条降级,建出的是原生 MV,avg 为原生 8 位小数;
  5. q84 在真 Spark 4.2 上两侧同样报 `DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE`(参考跑本身);
  6. 常量算出 0 且过滤后没有行时,字典改写路径会报 `INVALID_INDEX_OF_ZERO` 而 Spark 不报(C5 既有边界,仍适用)。
- 需要决定:无
- 已读 notes 到:N20

## 2026-11-19 13:30 完成(N21 确认:提交已在不 push 状态,只含本批文件)
- 进度:100%,当前步骤:8.8 已完成,补 N21 要求的提交摘要
- 做了:已读 N21(run4 通过;要求按 8.8 拆分提交、只放本批文件、写完列提交号与 `git show --stat` 摘要)。两个提交已在 13:26–13:27 完成:
```
c8d9b00a6cc [Enhancement] Run the Spark DECIMAL sum and avg of at most 28 digits as native aggregates with a final check
 .../parser/spark/SparkDecimalFunctions.java        |  15 +
 .../connector/parser/spark/SparkDialectHooks.java  |  28 +-
 .../connector/parser/spark/SparkRaisingFunctions.java | 30 +-
 .../spark/function/SparkFunctionRewriter.java      |   5 +-
 .../function/SparkNativeDecimalAggregates.java     | 424 ++++++++++++++++++++
 .../spark/plan/SparkStatisticsEquivalents.java     |  34 +-
 .../spark/SparkAnsiArithmeticRewriteTest.java      |  14 +-
 .../spark/SparkDecimalFunctionAlignmentTest.java   |  45 ++-
 .../parser/spark/SparkDecimalSumRollupMvTest.java  |  78 ++++
 .../parser/spark/SparkDistinctAggregationTest.java |  14 +-
 .../parser/spark/SparkFunctionSemanticsTest.java   |   8 +-
 .../spark/SparkNativeDecimalAggregateTest.java     | 443 +++++++++++++++++++++
 .../spark/SparkStatisticsEquivalentsTest.java      |  28 ++
 .../connector/parser/spark/SparkTPCDSPlanTest.java | 373 +++++++++++++++++
 .../parser/spark/SparkTryFunctionVersionTest.java  |   5 +-
 .../R/test_spark_decimal_sum_avg                   | 264 ++++++++++++
 .../T/test_spark_decimal_sum_avg                   |  85 ++++
 17 files changed, 1843 insertions(+), 50 deletions(-)

6f1bbe86a86 [Doc] Document the native Spark DECIMAL sum and avg
 docs/en/sql-reference/Spark_sql_dialect.md | 3 ++-
 1 file changed, 2 insertions(+), 1 deletion(-)
```
- 核对:`git diff --name-only d13e8b7f9be..HEAD` 中没有 `handbook/`、`docs/zh`、`docs/ja`、`BE`;审计材料留在草稿目录未提交。
- 下一步:按 CHANNEL 自动派发,继续每 5 分钟读 notes-b6,等“整改 r<k>”或下一批。
- 需要决定:无
- 已读 notes 到:N21

## 2026-11-19 13:35 完成(审查通过)
- 进度:100%,当前步骤:第 6 批审查通过,待命
- 做了:已读 N22——审查记录见 `review-b6-r1.md`,README 已标记 ✅;不 push;遗留的 P9、P10、P3 由人决定何时处理。
- 下一步:无新批次前待命;继续每 5 分钟读 notes-b6,等“整改”或“开工 第 <M> 批”。
- 需要决定:无
- 已读 notes 到:N22
