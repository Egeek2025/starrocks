# 评审:`2026-11-09-spark-function-alignment-execution.md`(B 方案施工方案)

- 评审人:unified-udf 需求负责人会话(Opus 5.5),2026-11-09
- 被评审文件:`sr-worktrees/port41/handbook/plans/active/2026-11-09-spark-function-alignment-execution.md`(未提交,192 行)
- 证据:【源码】路径相对 port41;【实测】本机 Spark 3.5.2(ansi=false)/ 4.2.0(ansi=true)与测试 SR 127.0.0.1:9030。用例在 `scratchpad/spark-local/rv.sql`,结果在 `rv-v352.txt`、`rv-v42.txt`(两版结果完全一致)

## 总体结论

B 路线(原名保留,只在 Spark 方言内改写或映射到 `spark_*`)方向正确。它与 R2 现有机制一致:`FunctionCallExpr.sparkDialect` 按节点标记,不按会话(`FunctionCallExpr.java:67-70`),因此视图体不会被重复改写。**但 P0 里有 4 处必须修改**,否则会引入新的不一致或导致查询必然报错。

## 必须修改

### M1. §2.1 `locate` 空 needle 语义写错;按方案改反而会引入缺陷
- 【实测】两个 Spark 版本:`locate('', 'abc', pos)` 只要 `pos ≥ 1` 都返回 **1**(pos=2、3、5 都是 1),`pos ≤ 0` 返回 0。原因是 `UTF8String.indexOf(v, start)` 遇到空 v 时直接返回 0。
- 方案写的是"`1 < pos ≤ len` 返回 pos",形状用 `least(pos, len(str)+1)`。这条和同一段前一句"pos ≥ 1 返回 1"自相矛盾,也与实测不符。
- 【实测】SR Spark 方言**当前**结果已经是 1,与 Spark 一致。真正的差异只有一条:`locate('b','abc',NULL)` 在 SR 返回 NULL,在 Spark 返回 0。
- 修改:改写缩到只处理 NULL start,形状为 `if(pos IS NULL, 0, locate(...))`,删除空 needle 分支。测试补上 `locate('', 'abc', 5) = 1`。

### M2. §2.2 `split_part` 的 `if(part=0, raise_error(...), ...)` 会让查询必然失败
- 【源码】`VectorizedIfExpr::evaluate_checked`(`be/src/exprs/condition_expr.cpp:230-240`)总会求值 then 分支;else 分支只在条件不是全真时才求值。`raise_error` 只要输入非 NULL 就抛异常(`string_functions.cpp:5050-5060`)。
- 【实测】`select if(g=0, raise_error('boom'), 'ok') from generate_series(1,3)` 一行都不满足 `g=0`,仍然报错。把分支对调成 `if(g<>0,'ok',raise_error(...))` 后能正常返回;但只要有一行 `g` 为 NULL 就报错,而 Spark 对 NULL part 返回 NULL(两版实测一致)。
- 空分隔符分支 `if(abs(part)=1, str, '')` 在 part 为 NULL 时返回 `''`,Spark 返回 NULL(【实测】`split_part('a,b','',NULL)` → NULL)。
- 非常量 delim:方案只处理常量 `''`。列值为空串时,运行期仍走 SR 语义。
- 修改:不要在 FE 用 `if` 加 `raise_error` 组合实现,改成 BE 的 `spark_split_part`(逐行判断 part=0 报错、空 delim、NULL)。这条已经满足判定规则 2(FE 表达不了),§9 第 4 条也不用再问"求值两次可否接受"。如果坚持走 FE,形状至少要写成 `if(part <> 0 OR part IS NULL, ..., raise_error(...))`,并补"无 0 行的列输入不报错""part 为 NULL 返回 NULL"两条列输入用例;同时这种写法依赖 if 只求值一侧分支的实现细节,优化器调换分支时会失效,不推荐。
- 顺带:现有拒绝文案写着"empty delimiter returns an empty string in Spark",与实测不符(part=±1 时 Spark 返回整串)。

### M3. §2.4 `avg(DECIMAL)` 外层加 `round` 是两次舍入,值仍会不同
- 【源码】SR 的 avg 在 `decimal_div_integer` 里已经按 s+6 位做过一次 `div_round`(HALF_UP,`arithmetic_operation.h:430-441`、`decimalv3.h:93-105`),所以 `round(avg, s+4)` 是第二次舍入。
- 【实测】DECIMAL(10,2),101 行,总和 0.50:Spark 3.5.2 和 4.2 都返回 `0.004950`;SR 的 `avg` 返回 `0.00495050`,按方案 `cast(round(avg,6) as decimal(14,6))` 得到 **`0.004951`**。
- 第 77 行的残留描述也不准确。s=8 时 SR 只有 12 位,正好等于 s+4,没有多余的位来决定 HALF_UP,所以从 s≥8 起就会差。而且差的是有效数字,不只是"尾部补 0"。这与判定规则 3"不允许静默不同"冲突。
- 机制问题:R2 只能原地改写(`SparkFunctionRewriter.rewriteInPlace` 只替换函数名和参数,`SparkFunctionRewriter.java:116-118`),做不出"外层套 CAST/round"。尤其是窗口 avg,它挂在分析函数节点下面,把节点改名成 round 会破坏聚合与窗口的识别。"统一加壳"在现有机制下无法实现。
- 修改:改成 BE 的 `spark_avg`(只覆盖 DECIMAL),复用 avg 的状态,finalize 时直接用 sum/count 按 s+4 位 HALF_UP 计算一次,返回 `DECIMAL(min(p+4,38), min(s+4,38))`。distinct 路径(`agg/distinct.h:835`)同步修改。FE 用原地改名映射即可,与 `spark_collect_list` 同一套机制。这样同时消除两次舍入和 s≥8 的残留。工期按 1.5–2 天估,替代原来的 1 天。

### M4. §6.2"运行期保险"必须按节点判定,不能按会话
- 视图、物化视图的定义体按 SR 方言重新解析,节点上没有 sparkDialect 标记。如果保险读会话的 `sql_dialect`,在 Spark 会话里查询一个默认方言建的视图,会因为里面出现同名函数而误报"未对齐"。
- 修改:§6.2 写明只检查 `isSparkDialect()` 为真的节点,并补一条用例:默认方言建视图,Spark 会话查询,不报错、结果不变。

## 建议修改

- S1. §2.5 `ceil/floor`:顺序问题其实已经有答案,不用写成悬而未决。`ExpressionAnalyzer.java:1241` 的 R2 钩子位于子节点分析之后、`getAnalyzedFunction` 与隐式 CAST 之前,这时能看到 DECIMAL 实参。把第 97-99 行改成确定写法。另外,【实测】2 参 `ceil(x, scale)` 在 Spark 返回 `decimal(p-s+1+scale', scale')`,目前被拒绝,而 BE 正好要新增 `spark_ceil`,可以顺手把 2 参一起做(catalog 里是 P1-3)。
- S2. catalog §2.4 #21 仍写着"FE 改写为精确十进制表达式(CAST + 按符号修正)",与本方案 §2.5"FE 做不了"相矛盾。评审通过后回写 catalog 时一并修正。
- S3. §2.3 的测试"`now()` 与 `now(6)` 值一致"测不出任何问题。改为断言结果带 6 位小数、同一查询内多次调用值相同(BE 用的是 `state->timestamp_us()`,FE 折叠也有 INT 重载 `ScalarOperatorFunctions.java:909`,机制没问题)。
- S4. §3 `abs(整数)`:"Spark 回绕"只在 3.5 且 ansi=false 时成立,4.2 默认 ANSI 会报错。是否保留 SR 的真值,要看对齐基线定的是哪个版本。
- S5. §5 时区:第 2 条"Spark 侧建表/写数据用 TIMESTAMP_NTZ"对存量 Hive 表(Spark 按 LTZ 读)要求过高;两边时区相同、时区没有 DST 时,LTZ 与 DATETIME 显示相同,已经够用。另外,Asia/Shanghai 在 1986–1991 年有夏令时,"恒为零"要加上年份范围。

## 与本需求已讨论口径的差距(交人决定)

- G1. 方案的 P0 按"缺陷"挑选,没有按使用量挑选。高频且 Spark 方言目前**直接拒绝**的 `months_between`(2.8 万)、`to_char`,以及 `date_format` 的非常量格式串和 MySQL `%` 表达不了的模式字母,都不在范围内。按人的口径"同名函数完全按 Spark",这些应按"Spark 方言解析期映射到 `spark_*`"的做法列入 P0/P1。
- G2. 6e1c4ca 的 `BusinessUdfAliasRewriter`(`ExpressionAnalyzer.java:1163`)对所有方言生效。默认方言下 `nvl/to_char/to_date` 是 Oracle 语义,catalog §D6 也让业务 SQL 改写成 `gl_*`。方案没有说这个全方言别名是保留还是收回,需要和"业务短名来源"的决策一起定。
- G3. 对齐基线(3.5.2 + ansi=false,还是 4.2 默认 ANSI)仍未定。本次涉及的 5 个 P0 两个版本行为一致,不受影响;S4 与 NaN/Inf、非法输入报错还是返回 NULL 会受影响。
