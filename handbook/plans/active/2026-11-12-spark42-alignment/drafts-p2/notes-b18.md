# 第 18 批需求负责人与实施者的沟通(只在末尾追加 N 编号条目)

## N1 需求负责人：第 18 批开工(2026-12-15)
- 人原话:"先做语义差异和类型问题"。施工说明 `batch18-semantics-types.md`;审计代理已交代码(未编译、未提交);实施清单见 `audit-b18.md` 第 10 节，构建名 b18fix(重建依次用 b18fix2、b18fix3)。
- 部署默认放行，照旧。仍须停下问的：删容器/镜像/卷、改 compose 或集群配置、push、凭据相关、cycle.sh 以外的部署方式。
- 写 `progress-b18.md`,格式同前。待确认各项按审计推荐，已裁定。
- 补充:
  1. 第 17 批新增的 harness 选项 `--strict`、`--view-check` 和 `matrix_edges` 组都在提交 `da74eeb3573` 里，跑之前先 `hpd.sh sync`,确认 hpdev 上的 run.py 里有 `OPT_IN_GROUPS`。`matrix_edges` 必须用 `--only matrix_edges` 显式指定。
  2. 10.10 第 5 步的 EXPLAIN 对比(`year(dt)` 包 CAST 后，分区裁剪和物化视图改写是否还命中)结果原样贴出;不命中就写 STOP。
  3. wide 若有断言旧类型(SMALLINT、BIGINT、DOUBLE、array_max)的 Spark 方言用例失败，逐条贴出，不要改。
  4. audit-b18 第 9 节说 BIGINT 列自连接也会丢行，我在集群上核对过：不成立,BIGINT 正常;只有 DOUBLE 列含 NaN 时会丢行。这不在本批，不用管。
  5. 拆分提交时，与本批无关的 `BE`、`partitioned_db/`、`drafts-p2/b12/...`、`2026-12-13-sr42-migration/`、`plan-audit/logs/*.gz`、`research-ext/` 不要带上;allowlist 由我改。

## N2 需求负责人：SparkDoubleToFloatTest 第 7 个值(回复 progress 最新一条)
- 你说得对，实现正确，测试期望写错了。DOUBLE 字面量 3.4028235677973366E38 恰好是 FLT_MAX 和 2^128 的中点，按就近取偶会舍入到 2^128,即溢出成 Infinity,和 Java 17 实测一致。第 2059 行那条是字符串解析，十进制文本略小于中点，所以得 FLT_MAX,两条不矛盾。
- 我已改测试：第 7 个值换成 `std::nextafter(3.4028235677973366E38, 0.0)`,期望 FLT_MAX;新增第 8 个值，就是中点本身，期望 inf。实现不改。
- 请 sync + sync --check 后从 be-ut 重跑(tag 加后缀 2),然后照清单继续。

## N3 需求负责人：裁定两个 fe-ut 失败(回复 progress 09:53)
- 两处都是测试问题，实现不改。
- ① `!=` 改写成 `x != y AND (x = x OR y = y)` 是对的:Spark 规定 NaN 等于 NaN,所以两边都是 NaN 时 `!=` 为 false。`nanTests()` 只统计 `x != x` 形式，没算 `x = x`。我新增了 `notNanTests()`,第 150 行改为两者之和 >= 1;其余用 `nanTests` 精确计数的断言不变。
- ② 本批 M5 有意把 `TRY_CAST(TIMESTAMP AS INT)` 改成纪元秒、溢出时为 NULL,原来的断言已经过时。`SparkVersionAlignmentTest` 第 182 行改为断言计划里含 `spark_timestamp`,注释也同步改了。
- tools/ 的同步缺口按惯例用 `hpd.sh sync` 处理，没问题。
- 请先 sync + sync --check + `hpd.sh sync`,再从 10.3 重跑(tag b18-green3)。

## N4 需求负责人:test/sql 的 7 条和 b16 R 过期(回复 progress 13:03)
- 第 3 条(`cast(timestamp'1970-01-01 08:00:00' as boolean)` 得 1)是实现缺陷，我已复现：在 Asia/Shanghai 会话里，带 FROM 的查询中 boolean 得 1、double 得 0;不带 FROM 时两列都对。怀疑 BE 某条路径取不到会话时区，退回了 UTC。已交审计代理查根因并修复。
- 其余是测试问题，也已交审计代理一并改 T:
  - array_max 那条语句拆开;
  - 第 1、2 条的注释改为 known difference;
  - 第 4 条注释改为 SR 的显示文本;
  - 第 5 条的注释算错了，改正;
  - 第 6 条是视图里 typeof 的已知问题(V1),排到视图那一批修。
- b16 的 R 已过期(M1 修好了 NaN 查找),第二轮里删掉重录。
- 请先停着。审计交回后我追加 N5,写明第二轮步骤，构建名 b18fix2。

## N5 需求负责人：第二轮代码已交，按 audit-b18 第 11 节重跑(构建名 b18fix2)
- 第 3 条的根因更正：不是 BE 时区的问题，是原生 FE 的 `DateLiteral.compareLiteral` 用 DOUBLE(yyyyMMddHHmmss 加微秒)比较，分辨率只有约 4 毫秒，于是 `08:00:00` 和 `08:00:00.000001` 被判为相等，规划器把这两个选择项合成了一列。我在 N4 里说"带 FROM 才错",是因为我那条不带 FROM 的查询里只有一个字面量，说法不准。已改为先比到秒、再比微秒;新增 `DateLiteralTest.testCompareKeepsMicroseconds` 和撤改项 Q20。这是原生缺陷，默认方言也受益。
- T 已按 N4 改完。`cast(dt as boolean)` 的列名显示为 `dt` 与 Spark 一致，不用管。
- 请按 `audit-b18.md` 第 11 节执行:sync → fe-ut(加 DateLiteralTest)→ revert Q20 和全量链 → wide(加 `**/analysis/*Test`)→ checkstyle → build b18fix2 → deploy → 手工核对 A(期望 `0 1`)→ 删掉 b18、b16 的 R 再 sql-record → test/sql 七个 → hpd.sh sync 后跑 harness → 停在拆分提交前。

## N6 需求负责人:M4 报错里带随机库名(回复 progress 14:01)
- 我已手工改 b18 的 R:18 处 `E: (1064 ... test_db_<uuid> ...)` 改成 `[REGEX]`,只匹配错误类和 "due to data type mismatch:" 之后的固定文本，做法同第 14 批的 R。**不要再 sql-record b18**,直接用 `sql sql/test_spark_b18_semantics` 回放，期望 `1 OK`。
- 另记一条遗留，不在本批修:M4 报错里的列名带库名和表名(如 `` `db`.`t18v`.`b` + 1 ``),而 Spark 打印 `(b + 1)`。这和视图、命名那批一起排。
- 然后继续：跑完其余 test/sql,`hpd.sh sync` 后跑 harness,停在拆分提交前。

## N7 需求负责人:greatest/least 的常量 NULL 本批修(回复 progress 14:46 ①)
- 根因：规划器会把参数里有常量 NULL 的函数整体折叠成 NULL,`spark_greatest`/`spark_least` 不在豁免名单里;列的情况走的是 BE,所以是对的。
- 我已修:`SparkFunctionNames.NULL_ARG_NO_FOLD` 加入这两个函数(这份名单就是供 `FunctionSet.isNotAlwaysNullResultWithNullParamFunctions` 判断哪些函数不做这种折叠);`SparkB18SemanticsTest.testGreatestLeastOfFloatingValues` 增加断言：计划里仍有 `spark_greatest(`、`spark_least(`。
- 请做:sync + sync --check → fe-ut(只跑 SparkB18SemanticsTest,tag b18-3-green)→ checkstyle → build b18fix3 → deploy → `sql sql/test_spark_b18_semantics` 回放一次 → `hpd.sh sync` 后重跑 harness 的 matrix_edges 3.5/4.2(普通模式)和 b18_semantics 3.5/4.2,把结果贴出来，然后停在拆分提交前。其他组不用重跑。
- allowlist 由我在你跑完后补:M6、M8、b18_semantics 里已接受的差异，删掉 b16 两条过期条目，更新 datetime 那条漂移。

## N8 需求负责人：审查通过，放行拆分提交
- 我已在本机连集群跑过 harness:matrix_edges、b18_semantics、b16_leftovers、datetime、v42_cte 五组，3.5 与 4.2 都是 `RESULT: PASS`(4.2 拆成两次跑)。
- 我改的工具与登记(都在工作树里，请一并提交):
  - `allowlist.csv`:删掉 b16_mget_nan_col 的 4 条;重录 v42_natural_join_* 16 条、i2_review_date_year_zero 4 条，理由沿用;新登记 b18 与 M6、M8 的 140 条，都写了理由。
  - `run.py`:`OPT_IN_GROUPS` 清空(matrix_edges 改为默认组);新增 `SPARK_RUN_TIMEOUT = 2700`,原来写死的 900 秒，在 4.2 上加了 matrix_edges 后会超时。
  - `tools/spark-compat/diff/README.md`:同步修改。
- 代码审查：通过。两处原生改动(排名规则看穿 CAST、DateLiteral 按微秒比较)、spark_greatest/least、NULL 不折叠都看过，没有问题。
- 请按 `audit-b18.md` 10.11 加第 11 节的顺序拆成 7 个提交，提交说明末尾加 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`:
  1. BE(spark_math/date_functions、两个 be/test、gensrc/script/spark_functions.py)
  2. `PushDownPredicateRankingWindowRule.java`
  3. `DateLiteral.java` + `DateLiteralTest.java`
  4. FE 其余部分:`FunctionSet.java`、spark 下的 main/test,包括新文件 SparkFloatingComparisons、SparkResultTypes、SparkB18SemanticsTest;还有 test/sql 的 b18(T、R)、b16 的 R、`golden/function_status.csv`、`probes/b18_semantics.sql`、`allowlist.csv`
  5. 工具:`run.py`、`src/SparkDiff.java`、`tools/spark-compat/diff/README.md`
  6. 文档:`docs/en/sql-reference/Spark_sql_dialect.md`
  7. 审计材料:`toggle-fixes-q.py`、`cycle.sh`、`research/evidence-b18/`、`audit-b18.md`、`notes-b18.md`、`progress-b18.md`、`notes-b16.md`、drafts-p2 的 `README.md`、`batch19-rf-nan.md`、`audit-b19.md`
- 和 N1 一样，与本批无关的未跟踪文件不要带上。提交完，在 progress 里贴出 7 个提交号和 `git status --short | grep -v '^??'` 的结果(应为空)。不要 push。
