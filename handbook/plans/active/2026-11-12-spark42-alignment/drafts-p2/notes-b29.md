# 第 29 批需求负责人与实施者的沟通(只在末尾追加 N 编号条目;汇报一律用中文)

## N1 需求负责人：第 29 批开工(2026-12-17,构建名 b29fix)
- 内容:Spark 方言日期模式按 Spark 默认(3.5 EXCEPTION、4.2 CORRECTED)以 DateTimeFormatter 规则解析与格式化(新 BE 实现 `spark_datetime_formatter`,LEGACY 与原生不动);一参 `unix_timestamp(string)` 按策略;harness 的 SR 侧按每个策略各跑一次。施工说明 `batch29-datetime-patterns.md`(第 4 节人定),审计报告 `audit-b29.md`,**按第 7 节、再接第 10.4 节执行**。代码已由需求负责人移到 port41(文档冲突已手工合并),**FE、BE 都没编译过**。cycle.sh 已支持 DT 项:FE 项用 `revert`,BE 项(DT2–DT4 及 DT5 的 BE 部分)用 `revert-be`。
- 补充:
  1. 本批有 BE 改动：先 be-ut(gtest `SparkDateTimeFormatterTest*` 等按第 7 节),再 fe-ut;部署默认放行。
  2. DT1–DT6 逐项撤改都要变红，失败方法与 audit 一致;看 `rc=`。
  3. test/sql 新用例 sql-record,R 与 T 注释逐条对照;另回放 b28、b27、b26、b24 四组(日期默认策略变了，旧用例如有变化贴出来 STOP)。
  4. harness:先跑 `test_allowlist.py` 单测;按 10.4 先跑四组全量只看结果(LEGACY 结果必须与 b28fix 相同),再 `--prune-allowlist --update-allowlist` 重整，**删掉的键数、新增行、漂移条目全部贴出来停下等我**,不要自己写 reason。
  5. 回放子集一致条数不得低于 b28fix(3.5 1065、4.2 1233);日期相关文件若下降，贴差异 STOP。
- 停在拆分提交前，等我审查。

## N2 需求负责人：progress 20:17 的 STOP 处理(2026-12-17)
1. 定性:
   - 第 1 处是 **BE 缺陷**,T 期望正确(本机 Spark 3.5.2 实测这一行 6 个表达式为 `NULL NULL NULL 2024-12-31 NULL 1970-03-01`)。Spark 在 EXCEPTION 下用不宽松的 SimpleDateFormat 复核，会核对时字段;BE 的 `resolve_civil_fields` 不核对 `HH` 与 `a`/`h`/`K` 是否一致，复核过宽(LEGACY 策略本身也因此把这类输入返回 10:00)。新引擎另有同类一处:`'10 11'` 配 `HH hh`。
   - 第 2 处是测试框架行为：sql-tester 不记录以 `select unix_timestamp` 开头的语句结果。
2. 已改(审计代理，见 audit-b29 第 11 节):BE `resolve_civil_fields` 核对时字段(撤改项 **DT7**)、新引擎 `h`/`K` 与时一致(**DT8**),gtest 新增与补充断言;T 三条 `unix_timestamp` 改为 `select cast(unix_timestamp(...) as bigint)`,并加时字段一致性用例;探针加 `b29_hour_conflict`、`b29_hour_agree`。FE 未改。
3. 请按 audit-b29 §11.4 重跑:sync → be-ut → revert-be DT7、DT8(各应 RED)→ **构建名改用 b29fix2**(b29fix 已存在)build/deploy/status → 重录并对照 test_spark_b29_datetime_patterns → 回放 b28、b27、b26、b24 → 回放子集 → 按 §10.4 跑 harness。FE 单测与 DT1、DT5、DT6 不用重跑。其余同 N1。

## N3 需求负责人：剩余步骤改为并行(2026-12-17,人提出)
- 规则见 README「减少返工」第 5 条，从现在还没开始的步骤起执行:
  1. 回放子集若还没跑完，下次起 s35 与 s42a 同时跑，各加 `--db-prefix sqltest_s35` / `--db-prefix sqltest_s42a`(默认前缀相同，同时跑会互删临时库)。
  2. harness §10.4 的"四组全量只看结果"按 ansi 分两轮，每轮 3.5 与 4.2 两路同时跑(后台 `&` 加 `wait`,各写各的日志);不超过两路。
  3. `--prune-allowlist --update-allowlist` 的重整轮次与之后的复跑，**一律串行**(会同时写 allowlist.csv)。
- 其余同 N1、N2。

## N4 需求负责人:allowlist 重整已审完(2026-12-18,audit-b29 §12)
1. 审计代理已直接改 port41 的 `tools/spark-compat/diff/allowlist.csv`(未提交)。
   - 846 条删除全部成立。
   - 166 条 TODO 中 130 条写了 reason:124 条沿用 ansi=false 行并注"(ansi=true,同 ansi=false)";`dt_unix_timestamp_1` 4 条;`i2_review_date_year_zero` 2 条。
   - 另 36 条是缺陷，已从 allowlist 去掉(§12.4):ANSI 下 `STRING / 数值` 转 DOUBLE,以及 FLOAT 常量拓宽精度。
   - 漂移 30 行已更新：`v42_*` 的报错文本括号来自第 23 批 `SparkErrorText`,是有意的;`i2_review_date_year_zero` 在 ansi=true 下改为 NULL,属 §4.3 已知差异。
   文件里已无 TODO。
2. 请复核四组全量：两轮并行，每轮 3.5 与 4.2 两路同时跑(先 ansi=false 一轮，再 ansi=true 一轮);**不带** `--update-allowlist` / `--prune-allowlist`。
   - 期望 ansi=false 两组 `RESULT: PASS`。
   - 期望 ansi=true 两组各只剩 18 条 side=spark/sr 失败：`me_str_{nan,neginf,negzero,posinf}_div_{col,const}` 与 `b18_fl_const`,各 × LEGACY/CORRECTED。
   - 漂移、stale、harness 侧失败都应为 0。
   - STOP:出现上述以外的任何失败、漂移或 stale。
3. 然后停在拆分提交前，等我审查;两个缺陷怎么处理由我回复。

## N5 需求负责人:N4 第 2 步改由我在 hpdev 跑(2026-12-18)
- N4 第 2 步(四组全量复核)**不要在本机跑**:我在 hpdev 的新容器 `sr-sparkcompat` 里跑同样四组，顺便验证新环境(`cycle.sh harness`,见 cycle.sh 头部说明)。harness 每次都会删掉再重建 `spark_diff` 库里的表，本机和 hpdev 同时跑会互相干扰。
- 已经开始的话，跑完当前这一轮就停下，在 progress 里记一笔。
- 等 N6:我贴出四组结果后，你直接进入拆分提交前的审查停点。

## N6 需求负责人:b29fix2 在 hpdev 独立集群上复核完毕;以后 harness 与回放只在 hpdev 跑(2026-12-18)
1. **环境**(人定：并行时各用独立容器与资源，不共用集群):hpdev 上 `sr-sparkcompat-35`、`sr-sparkcompat-42` 两个常驻容器(各 32 核、80G),每个容器里有自己的单 FE + 单 BE(构建与共享集群相同，时区 UTC),harness 与回放只连本容器的集群。用法见 cycle.sh 头部"Spark 对照"一段:
   - `cycle.sh harness <3.5|4.2> <false|true> --tag <名字> [...]`:3.5 与 4.2 可同时各跑一路(`&` 加 `wait`);结果拉回本机 `tools/spark-compat/diff/results/hp-35|42/<名字>/`;
   - `cycle.sh replay <s35|s35a|s42|s42a> <--files 的值> <本机输出前缀>`;
   - `cycle.sh deploy <name>` 之后会自动跑 `compat-deploy`,把两个容器的集群换成新构建;
   - **本机不再跑 `run.py` 和 `replay.py`**(本机 `diff/results` 根目录的 jsonl 已被 07:33 那轮干扰，作废)。
2. 复核结果(b29fix2,`--tag b29-recheck2`,两轮各 3 分钟左右):3.5/4.2 ansi=false 都 `RESULT: PASS`;ansi=true 两组都只剩 `me_str_{nan,neginf,negzero,posinf}_div_{col,const}`(side=spark)与 `b18_fl_const`(side=sr)× LEGACY/CORRECTED 共 18 条，与 N4 期望一致;漂移、stale、harness 侧失败都是 0。与本机结果逐探针对照，只有执行顺序造成的浮点求和尾数、溢出报错先后，以及本机那轮被干扰的 3 个探针不同。
3. 人定：这两个缺陷**发布前修**,并入第 29 批。审计代理在改，施工步骤写在 **N7**(构建名 b29fix3),请等 N7。
4. 你 progress 里问的"本机干扰要不要做什么":不用;本机 `diff/results` 根目录下被改动的结果文件不要提交。

## N7 需求负责人:§12.4 两个缺陷已修(审计代理，2026-12-18,audit-b29 §13),请构建 b29fix3
1. 改动只在 FE(无 BE):
   - `SparkFunctionRewriter`、`SparkExpressionAnalysis`、`SparkTypeCoercion`、`SparkExprBuilder`、`ConstantOperator`;
   - 新单测类 `SparkB29StringDivideAndFloatConstantTest`;
   - 撤改项 DT9、DT10(`toggle-fixes-dt.py`);
   - test/sql 新 `test_spark_b29_string_divide_float`(只有 T),`test_spark_b18_semantics` 的 T/R 各改一行;
   - allowlist 删 `b18_fl_const` 4 行;en/zh 文档各两处。
2. 顺序(每步看 rc,失败贴前 30 行后 STOP):
   1. `cycle.sh sync`,`sync --check`。
   2. `cycle.sh fe-ut "<§13.4 的类列表>" b29-fe-green3`:全部通过。不存在的类名去掉，不要替换。
   3. `cycle.sh revert "SparkB29StringDivideAndFloatConstantTest" DT9`、同类 DT10:各应 RED。
      - DT9 失败的应是 testAnsiStringDividePromotesToBigintWithAnIntegral、testAnsiStringDivideWithoutANumericPromotionFails、
        testTryArithmeticPromotesAStringWithoutRaising;
      - DT10 失败的应是 testFloatConstantWidensWithTheFloatValue、testExponentLiteralIsADouble。
   4. `cycle.sh checkstyle`。
   5. `cycle.sh build b29fix3` → `deploy b29fix3`(会自动 compat-deploy 两个对照容器)→ `status`:sha 一致、进程晚于制品，只有 fe-core 变化。
   6. test/sql:
      - `sql-record test_spark_b29_string_divide_float`(新录),R 与 T 注释逐条对照(Spark 打 `1.6777216E7`,SR 打 `16777216`);
      - 回放 `test_spark_b18_semantics` 应 `1 OK`(b18_fl_const 行已手工改为 `3.3000002	float	inf	0.3`,不一致就 STOP 贴差异);
      - 回放 `test_spark_b29_datetime_patterns`、`test_spark_b15_leftovers`、`test_spark_b13_p0_functions` 应 `1 OK`。
   7. harness 四组复核(不带 --update/--prune),先 false 后 true,每轮两路并行：
      - `cycle.sh harness 3.5 false --tag b29fix3 &`
      - `cycle.sh harness 4.2 false --tag b29fix3 &`
      - `wait`
      - 再 true 同样。
      期望四组都 `RESULT: PASS`。STOP:任何失败、漂移或 stale(尤其 b18_fl_const、me_str_*_div、指数字面量的探针),贴 side 与样本。
3. 然后停在拆分提交前，等我审查。

## N8 需求负责人:N7 第 2 步的 1 例失败已修(审计代理，2026-12-18,audit-b29 §13.5),从 sync 起重跑
1. 根因:`ReduceCastRule` 把 `CAST(CAST(0.1D AS FLOAT) AS DOUBLE)` 合并成 `CAST(0.1D AS DOUBLE)`(FLOAT 的槽宽是 8,"中间更窄"判断失效)。
   - 已在 Spark 方言里禁止中间为 FLOAT 的合并(`ReduceCastRule.isLossyFloatInTheMiddle`),DT10 随之多一处。
   - 单测期望不变，另加两条列的断言;`test_spark_b29_string_divide_float` 的 T 加两行。
2. 按 N7 从第 1 步重跑:
   1. `sync` / `sync --check`:fe 多了 `ReduceCastRule.java`。
   2. `fe-ut`,类列表为 N7 的列表加 `ReduceCastRuleTest`。
   3. `revert` DT9、DT10。DT10 应失败的方法同 N7。
   之后的 checkstyle → build **b29fix3** → deploy → test/sql → harness 四组，全部同 N7。期望不变。
3. 然后停在拆分提交前。

## N9 需求负责人:N8 第 2 步第 224 行是测试期望写错，已改(2026-12-18)
1. 计划里是 `spark_cast_decimal(0.10000000149011612, 20, 18, 0)`:FLOAT 已按实际值拓宽，转 DECIMAL 在 BE 做，不在 FE 折叠，代码行为正确。
   我把第 224 行的期望改为 `spark_cast_decimal(0.10000000149011612, 20, 18`;运行时的值 `0.100000001490116120` 由 `test_spark_b29_string_divide_float` 的 T(第 30 行)在录 R 时核对。
2. 从 `sync` 起按 N8 重跑(fe-ut 类列表同 N8;hpdev 被别的项目占用时照旧 `ALLOW_BUSY=1`),之后同 N7。

## N10 需求负责人:第 228 行同样是期望写法错，已改(2026-12-18)
1. 计划里是 `3.3999999521443642E38`(值正确，计划按科学计数法打印 DOUBLE),期望原写成十进制展开 `339999995214436420000`;已改为 `3.3999999521443642E38`。
   该方法后面的断言(`1.5`、两条 `as float)`)我已对照计划格式核过(`assertPlanContains` 不区分大小写)。
2. 从 `sync` 起按 N8 重跑，之后同 N7。

## N11 需求负责人:FLOAT 常量转整数的分析期折叠已修(审计代理，2026-12-18,audit-b29 §13.6),构建 b29fix4
1. 根因:`SparkFunctionRewriter.foldConstantIntegralCast` 的 `constantIntegral` 把 `CAST(16777217 AS FLOAT)` 当整数,`constantFloating` 不按 FLOAT 取值。
   - 已修，并修了 ANSI 关时无穷值被折成 0 的问题;DT10 加 3 处。
   - 单测 `testFloatConstantWidensWithTheFloatValue` 加 5 条，期望按计划投影格式 `": 16777216"` 写。
   - T 在 4.2 ANSI 关一段加一行。
2. 顺序(每步看 rc,失败贴前 30 行后 STOP):
   1. `sync` / `sync --check`:fe 只有 `SparkFunctionRewriter.java` 有新变化。
   2. `fe-ut`,类列表同 N8。
   3. `revert` DT9、DT10。DT10 应失败的方法仍是 testFloatConstantWidensWithTheFloatValue、testExponentLiteralIsADouble。
   4. `checkstyle`。
   5. `build b29fix4` → `deploy b29fix4`(自动 compat-deploy)→ `status`。
   6. 删掉已录的 `test/sql/test_spark_b29_string_divide_float/R/`,重新 `sql-record`,逐条对照 T。`16777216.0`、`e+38` 这类打印格式差异照旧接受;新行的期望是 `0 3 16777216 2147483647 -9223372036854775808`。
   7. 其余同 N7:b18、b29_datetime、b15、b13 回放应 `1 OK`;harness 四组两轮并行(`--tag b29fix4`),期望都 PASS。
3. 然后停在拆分提交前。

## N12 需求负责人:grammar jar sha 变化正常(2026-12-18)
- `fe-grammar-4.1.jar`、`fe-grammar-spark-4.1.jar` 每次构建 sha 都变(b29fix2→b29fix3→b29fix4 皆如此);解开 b29fix3 与 b29fix4 的 `fe-grammar-4.1.jar` 比较，内容相同，只是打包元数据(时间戳)不同。不用处理，继续 N11。

## N13 需求负责人:审查通过，放行拆分提交(2026-12-18,替代 audit-b29 第 8 节)
b29fix4 的单测、DT1–DT10 撤改、checkstyle、test/sql 录制与回放、hpdev 两个容器 harness 四组 PASS 均已核对。按下面 6 个提交，用显式路径 `git add`(不要 `git add -A`/`-p`),每个提交说明末尾加 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`,不 push:
1. `[Feature] Spark dialect: date patterns follow Spark's time parser policy (DateTimeFormatter) in the backend`
   - `be/src/exprs/CMakeLists.txt`、`be/src/exprs/spark_date_functions.cpp`、`be/src/exprs/spark_date_functions.h`、`be/src/exprs/spark_dialect_hooks.cpp`、
     `be/src/exprs/spark_datetime_formatter.cpp`、`be/src/exprs/spark_datetime_formatter.h`、`be/test/exprs/spark_date_functions_test.cpp`、`gensrc/script/spark_functions.py`
2. `[Feature] Spark dialect: time parser policy in the frontend; ANSI string division, TRY arithmetic and FLOAT widening`
   (FE 一次提交:`SparkFunctionRewriter.java` 同时含两部分，分开会编译不过)
   - `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/` 下 `SparkDateTimeFolding.java`、`SparkExprBuilder.java`、`SparkExpressionAnalysis.java`、
     `SparkRaisingFunctions.java`、`SparkSemantics.java`、`SparkTypeCoercion.java`、`function/SparkDateTimeFunctions.java`、`function/SparkFunctionRewriter.java`
   - `fe/fe-core/src/main/java/com/starrocks/sql/optimizer/operator/scalar/ConstantOperator.java`、`fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rewrite/scalar/ReduceCastRule.java`
   - `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/` 下 `SparkDateTimeFormatAlignmentTest.java`、`SparkB29DatetimePatternsTest.java`、`SparkB29StringDivideAndFloatConstantTest.java`
3. `[Test] Spark dialect: batch 29 date patterns, string division and FLOAT widening`
   - `test/sql/test_spark_b29_datetime_patterns/`、`test/sql/test_spark_b29_string_divide_float/`、`test/sql/test_spark_b18_semantics/T/test_spark_b18_semantics`、
     `test/sql/test_spark_b18_semantics/R/test_spark_b18_semantics`、`tools/spark-compat/diff/probes/b29_datetime_patterns.sql`
4. `[Doc] Spark dialect: date-pattern policies, string division and FLOAT widening`:`docs/en/sql-reference/Spark_sql_dialect.md`、`docs/zh/sql-reference/Spark_sql_dialect.md`
5. `[Tool] spark-compat harness: StarRocks per policy, --prune-allowlist, --sr-db; batch 29 allowlist`
   - `tools/spark-compat/diff/run.py`、`tools/spark-compat/diff/test_allowlist.py`、`tools/spark-compat/diff/README.md`、`tools/spark-compat/diff/allowlist.csv`
6. `[Tool] Spark dialect: batch 29 revert items and records`
   - `handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/` 下 `plan-audit/toggle-fixes-dt.py`、`audit-b29.md`、`progress-b29.md`
不提交:`tools/spark-compat/diff/results/`、`diff/work*`、`plan-audit/logs/c-*-full.log.gz`(11 月旧日志)。
提交后贴 `git log --oneline -7` 与 `git status --short -- be fe gensrc test docs tools`(应只剩 results/work 下的文件),然后第 29 批结束。
