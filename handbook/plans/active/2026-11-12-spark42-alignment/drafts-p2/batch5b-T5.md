# 第 5b 批施工说明:T5 收尾 + 原生方言全量回归(需求负责人,2026-11-17)

起点:HEAD `86116f0b415`(5a 通过,`review-b5a-r2.md`)。规格:`../spec-phase2-ansi.md` T5 与"验收";README"第 5 批拆分"中 5b 一条。本批结束即二期收尾,交人验收。

## 0 已定事项与约束
- 沿用 README"每批共同的门禁"、5a 的隔离规则:Spark 代码不进原生文件,原生文件只留钩子(`SparkDialectHooks.java`、`spark_dialect_hooks.{h,cpp}`)。
- 疑难代码(WP1 的 R6、WP3 若涉及常量折叠)由审计代理(Opus)直接改工作树;实施者写测试、编译、测试、部署、提交。
- 期望值都已在 Spark 3.5.2(JDK17)和 4.2.0(JDK21)上实测(§6);新增期望另测时两版都要测。
- 不 push、不 `--update-allowlist`、不改 docs/zh、docs/ja、未跟踪的 `BE/`、别人的 handbook 改动;不删容器/镜像/卷;本机旧表(`sparkdb.t`、`benchdb.bench` 等无数据的表)不删不建,等人定。

## 1 WP1 R6:可能报错的子表达式按表达式判定,不外提(高)
- 现状:`ScalarOperatorsReuse.allowThrowException(SessionVariable)`(`fe/.../rule/tree/exprreuse/ScalarOperatorsReuse.java:117`)在 Spark 方言 + 会话 ANSI 时返回 true(`SparkRaisingFunctions.skipConditionalReuse`,`SparkRaisingFunctions.java:146`);调用点 `ScalarOperatorsReuseRule.java:138`、`PushDownNonGroupedAggregateBelowUnion.java:103`。
- 缺陷:报错由节点上固化的 `eval_mode` 决定,与会话无关。ANSI 会话建的视图在 LEGACY 会话或原生方言下查询时保护关闭,条件分支里的 `spark_int_divide(...,1)` 被提到公共映射,对未选中行报错。复现见 `review-b5a-r2.md` 遗留 1(`zz_tmp.v5b2`)。
- 要求:保留会话判断不变(原生 `MODE_ALLOW_THROW_EXCEPTION` 语义不动),另加按表达式判定:被考察的公共子表达式 `SparkRaisingFunctions.containsRaisingFunction(ScalarOperator)` 为真时,不从条件分支外提(只在有无条件出现时复用,与 `unconditionalOnly` 同一机制)。原生方言下不会出现这类算子,判断恒假,计划不变。判断经 `SparkDialectHooks` 进入。
- 同类检查:5a 解法 A 的扫描分组已按表达式判定(`SparkConjunctGrouping`),本批核对它在默认方言会话、LEGACY 会话下对固化的 ANSI 视图同样生效,补用例。
- 测试(先红):
  - FE 单测:构造含 `spark_int_divide(a, b, 1)` 的 CASE 投影,在默认方言会话与 Spark LEGACY 会话下跑 `ScalarOperatorsReuse`,断言不外提;对照:`eval_mode=0` 时仍按原规则外提。
  - SQL(视图):§6 表第 1、2 行。

## 2 WP2 视图与物化视图双向固化
- FE 测试(参照 `SparkStatementDdlTest`、规格 T2 第 6 条):
  - ANSI 建 `create view v as select nvl('1',1) c`,LEGACY 查 `typeof(c)` 仍为 `bigint`;LEGACY 建、ANSI 查为 `string`。
  - ANSI 建含 `10 div a` 的视图,LEGACY 与原生方言查询对 `a = 0` 行仍报 `DIVIDE_BY_ZERO`;LEGACY 建含 `cast('abc' as int)` 的视图,ANSI 查询仍得 NULL。
  - `SHOW CREATE VIEW` 可见固化(若显示的是原文,则断言执行计划/EXPLAIN 里有 `spark_*` 带 `eval_mode` 常量;见 §5 注 1)。
  - 物化视图各一条:ANSI 建、LEGACY 会话 `refresh ... with sync mode`,结果仍为 ANSI 语义(§6 第 5 行)。
- 端到端 SQL 用例:`test/sql/test_spark_ansi_view_freeze/{T,R}`,覆盖 §6 第 1–6 行。sql-tester 本机缺 `nose`,能装就装(不改系统 Python 以外的东西),装不了按 T/R 用 mysql 逐条核对并贴结果。

## 3 WP3 `typeof` 丢类型
- 现象:Spark 方言 LEGACY 下 `typeof(cast('abc' as int))` 得 `void`(视图列、子查询列同样);Spark 两版都是 `int`。
- 先定位(推测:LEGACY 下字符串常量转数字被常量折叠成无类型 NULL 字面量,见第 3 批 N9 的常量折叠),写进 progress;定位后若改动在常量折叠或类型推导里,交审计代理改,否则自己改。
- 扫一遍同类:`typeof(cast('x' as bigint/double/date/decimal(10,2)/boolean))`、`typeof(cast(null as int))`、`typeof(try_cast('x' as int))`,两种 ANSI 设置;Spark 侧期望需实测(§6 只测了 int)。
- 测试:harness 补 `typeof` 探针(用 harness 已有的探针文件格式),先红。

## 4 WP4 docs/en(`docs/en/sql-reference/Spark_sql_dialect.md`)
- 改掉过期说法:第 27 行"Phase 1 does not implement Spark ANSI mode, so a Spark 4.2 session must set ... false";第 117 行"A strict ANSI parse error is raised for the whole chunk ... raises for the row s = 'abc'"(第 4 批后已按行惰性求值)。改前先在已部署 SR 上实测新说法。
- 新增"ANSI mode"一节:开关与默认值(3.5 关、4.2 开)、`SET spark.sql.ansi.enabled` 映射、类型推导差异(`TypeCoercion` 与 `AnsiTypeCoercion`,举 `nvl('1',1)`)、报错清单与错误类(`DIVIDE_BY_ZERO`、`ARITHMETIC_OVERFLOW`、`CAST_INVALID_INPUT`、`INVALID_ARRAY_INDEX` 等,以 harness allowlist 和 `spark_errors.h` 为准)、`try_*` 清单、视图与物化视图固化。
- "短路承诺与不承诺":承诺 CASE/IF/COALESCE/IFNULL/AND/OR 只对选中行求值,WHERE 里守卫在前的报错项在所有扫描上不报错;不承诺的写成边界(见 §5)。
- 只改 docs/en。

## 5 已知边界(写进 docs/en 与完成汇报)
1. NULL 守卫:可空列上的前缀守卫为 NULL 时,OLAP 存储层与远端下推会先去掉该行,Spark 会继续求后面依赖别的列的报错项并报错(宽松方向,5a D3)。
2. 尾部合取项可能吞掉报错(规则 4):`10 div a > 1 and b > 3` 这类报错项在前的写法,存储层先按 `b > 3` 去掉的行不会报错,Spark 会报。
3. `ansi:gsum` 性能约 1.10(人接受)。
4. `TABLE(generate_series(...))` 在 Spark 方言下降级到原生解析。
5. 溢出报错文本只有 `overflow`,没有 `try_add` 提示;错误类一致。
6. 外表(`conjunct_ctxs_by_slot`、parquet 字典)上的单个报错项可能对本次扫描读不到的值报错:本批先实测(Iceberg hadoop catalog 本地目录,沿用 5a 的外表用例),确实如此则写边界,登记 phase2-later。
7. 注 1:Spark 方言视图的 `SHOW CREATE VIEW` 显示建视图时的原文,固化体现在执行语义上(r2 实测),文档写明。
8. 第 3 批"内表短路正确"的结论在 r1 之前依赖数据,r1 之后与数据无关;完成汇报写明。

## 6 Spark 实测期望(2026-11-17,两版一致)
表 `r5a(id,a,s)` = (1,0,'x')(2,5,'7')(3,2,'abc')(4,NULL,'9')。

| # | 场景 | 期望 | SR 现状(04:40) |
|---|---|---|---|
| 1 | ANSI 建 `v5b2: case when a <> 0 then 10 div a + 1 end c1, case when a <> 0 then 10 div a + 1 else 0 end c2`,LEGACY 会话查 | (1,NULL,0)(2,3,3)(3,6,6)(4,NULL,0) | 报 `DIVIDE_BY_ZERO` ✗(R6) |
| 2 | 同上,原生方言查 | 同上 | 报 `DIVIDE_BY_ZERO` ✗(R6) |
| 3 | ANSI 建 `v5b1: 10 div a d, nvl('1',1) c`,任何会话查 | `DIVIDE_BY_ZERO`;`typeof(c)` = bigint | ✓ |
| 4 | LEGACY 建 `v5b3: 10 div a d, nvl('1',1) c, cast('abc' as int) e`,ANSI 会话查 | d = NULL,2,5,NULL;c = 1;e = NULL;`typeof(c)` = string;`typeof(e)` = int | 值 ✓;`typeof(e)` = void ✗(WP3) |
| 5 | ANSI 建物化视图 `c2` 同第 1 行,LEGACY 会话刷新 | (1,0)(2,3)(3,6)(4,0) | ✓ |
| 6 | 会话内 typeof:ANSI `nvl('1',1)`/`coalesce('1',1)`/`'1'+1` | bigint/bigint/bigint | 需补测 |
| 7 | 会话内 typeof:LEGACY 同上,`cast('abc' as int)` | string/string/double;int | `'1'+1` = double ✓;`cast` = void ✗ |

## 7 WP5 harness 与探针
- 四组全量:`--spark-version {3.5,4.2} × --ansi {false,true}`,allowlist 之外无差异;3.5 与 4.2 的 ANSI 组只允许错误类名的版本差异进 allowlist。
- `ansi-probe` 82 条全部与 Spark 一致(列出仍在 allowlist 的条目及前缀,`phase2-later:` 前缀的逐条在完成汇报里列)。

## 8 WP6 性能
- **2026-11-17 人定:"统一在hpdev测14格性能"**,不再用 c6-wn0。在 hpdev 上按 notes-b3 N44/N50 的方法重测 14 格(r1 把 ANSI 内表合并项改为扫描后求值,ANSI 格作为新基线记录;LEGACY 与原生格退化不超过 2%)。对照组与候选组都在 hpdev 上构建和运行(同 5a §4 A/B 的环境记录方式),窗口 idle ≥90%。

- **2026-11-17 人确认 N17**:"可以，按 19dcb0cfb24 做"。hpdev 上加测上游 `19dcb0cfb24` 的 FE+BE(同镜像同参数构建、两组同时换 FE 和 BE)的原生方言基准，候选对上游原生格退化 ≤2%(细节见 notes-b5b N17)。

## 9 WP7 原生方言全量回归门禁(在本批最终代码上跑一次)
- 基线 `19dcb0cfb24`(上游),分支为本批最终 HEAD。
- fe-core 全量:分支和基线各跑一次;只看分支独有的失败,门禁为 0 或逐条给理由。
- BE 全量 gtest:分支和基线各跑一次(UT 链接用 `-Wl,--strip-debug`,改了 `be/test/CMakeLists.txt` 后要重新补,见 5a 环境踩坑)。
- `test/sql` 原生方言子集:沿用第 3 批的 17 个目录和排除规则(存算分离、外部目录、外部导入源、数据缓存,逐条写理由);`default_replication_num` 与 HTTP stream load 的处理照第 3 批 09:27–09:34 的记录;失败项回基线复核。
- 单列一条:5a D2 后 Trino 会话的内部 SQL 不再先试 Trino 解析,跑 Trino 方言相关测试类(`rg -l "sql_dialect.*trino|TrinoParser" fe/fe-core/src/test`)并比对基线。
- 已知既有失败(`BusinessUdfAliasTest` 已在 `dff61bc2e80` 对齐;DNS 环境类)在两侧同样出现即可。

## 10 顺序与提交
1. WP1/WP2/WP3 的测试一起写完,完整编译一次跑出全部红(贴失败原因,须是"行为不符")。
2. 审计代理交 R6(和 WP3 若需要)的代码;实施者做其余实现;完整编译一次跑出全部绿;撤改即失败各一项。
3. 写"待部署确认" → 本机部署 → §6 全表复测 → harness 四组 → 外表边界实测(§5 第 6 条)。
4. hpdev 上 14 格性能(对照与候选同机)。
5. WP7 原生全量回归(fe-core、BE、test/sql、Trino 一条)。
6. WP4 docs/en(说法先在已部署 SR 实测)。
7. 提交建议拆分:`[BugFix] Keep the raising Spark subexpressions in their branches whatever the session`(R6)、`[BugFix] Keep the type of a folded Spark cast for typeof`(WP3,按实际根因定名)、`[UT] Cover the Spark ANSI view and materialized view freezing`、`[Tool] ...`(harness 探针)、`[Doc] Document the Spark ANSI mode`。
8. 完成汇报:二期总汇报(T0–T5 + 5a/5b 提交清单、门禁表、已知边界 §5、phase2-later 清单见 `review-b5a-r2.md` 遗留 4、范围外发现),写进 progress-b5b 的"完成"条目。
