# 第 5a 批审查 r1(需求负责人,2026-11-17 02:45)

结论:**不通过,整改 r1**。隔离重构本身(搬家、钩子、§4 门控、run.py)核对无误;但抽测发现一个 ANSI 短路缺陷:OLAP 表上只引用单列的"守卫 + 报错项"会报错,Spark 两版都不报。

## 已核对、通过的部分
- 提交:`spark-p2-b34-done..HEAD` 共 8 个 5a 提交加 r7/r8/EXPLAIN,作者 dev03,未 push(与 origin 无新增差异以外的推送)。工作区剩下的改动只有别人的 docs/zh、docs/ja、handbook,本批未碰。
- §4(`d5ca6741aeb`):HEAD 中四份源码的 sha256 与审计快照一致(838f687c…、82092eda…、e78ce6ef…、64c32416…);green 三组、还原后的重编与 gate 5/5、§2.5 过滤器 407 条、8 项撤改取红、反汇编自查、ABBA −1.98% 均有日志路径(progress 02:22)。
- run.py(`1a7470c1fb9`):样本是抓到的原文 `BE:10128`、`dev03.ws.com executor driver`,unittest 38/38。
- 本机已部署 SR 抽测(FE 11-16 11:45 启动,含全部 FE 提交;BE 是 §4 之前的 5a 版本,§4 只改原生路径的门控时机,语义由 hpdev harness 四组覆盖):
  - VALUES 上 `x <> 0 and 10 div x > 1` 得 5(r1 已知边界 1 已解决);`x = 0 and 10 div x > 1` 报 `DIVIDE_BY_ZERO`。
  - CASE/IF/COALESCE 守卫在 VALUES 与 OLAP 投影里都正确(`case when a = 0 then null else 10 div a end` 得 NULL,2,5,NULL)。
  - 原生方言:`1/0` 得 NULL,`2147483647+1` 得 2147483648,`10/3` 得 3.3333333333333335(DOUBLE)。

## 缺陷 R1-1:单列 OLAP 合并项被 BE 的复合谓词规范化拆开,失去短路(高)
- 复现(Spark 方言,ANSI;表 `zz_tmp.r5a(id int, a int, s string)`,行 (1,0,'x')、(2,5,'7')、(3,2,'abc')、(4,NULL,'9')):
  - `select id from zz_tmp.r5a where a <> 0 and 10 div a > 1` → SR 报 `[DIVIDE_BY_ZERO]`;Spark 4.2.0(JDK21)和 3.5.2(JDK17)都返回 2、3。
  - 同一条加 `set enable_column_expr_predicate=false` → SR 返回 2、3。
  - 加一个别的列的前缀守卫 `id <= 3 and a <> 0 and 10 div a > 1` → 返回 2、3(合并项涉及两列,不走单列下推)。
  - 投影 `select a <> 0 and 10 div a > 1` 正常。
- FE 计划是对的:`Predicates: a != 0, (a != 0) AND (spark_int_divide(...) > 1)`。
- 根因(代码位置按 HEAD):`be/src/exec/olap_scan_prepare.cpp` 的 `ChunkPredicateBuilder::parse_conjuncts`(273)在 `enable_column_expr_predicate`(会话变量默认 true)时调 `build_column_expr_predicates`(1341),再由 `_normalize_compound_predicates`(304)/`_normalize_compound_predicate`(342)把 AND 的各个子项交给子 builder 各自规范化成存储层谓词。单列的 `spark_int_divide(10,a) > 1` 成了列表达式谓词,在存储层独立求值(也可能在 zone map 上用 min/max 求值),不再受 `a != 0` 的约束。施工说明 §3.4 的前提"合并项是含函数的复合谓词，不能下推，进 `not_push_down_conjuncts`"对单列合并项不成立。
- 影响:4.2 默认 ANSI 下最常见的写法(同一列做守卫和除数/转换)在内表上报错。需确认第 3 批是否已有同样问题(r1 抽测用的 `spark_t3_perf.big` 现在读不了,见下文环境)。
- 整改方向:BE 在构建存储层谓词时,`may_raise_error()` 为真的表达式不规范化、不做列表达式下推,整条留给扫描后的惰性求值;判断通过 `spark_hooks` 进入,原生方言不变。由审计代理(Opus)改代码,实施者编译测试。

## 环境
- 本机 SR 上 `spark_t3_perf.big`、`spark_t3_perf.t` 的副本都是 `BAD`/`DEAD`(`no queryable replica found ... 10128 ... BAD`),读不了。不是本批代码问题;后续 5b 的内表性能和回归用到它时需要重建,删除/重建前先报。

## 下一步
1. 审计代理按 R1-1 修复并补测试(BE UT + 内表 SQL 用例),交付写在 `audit-b5a-r1-pushdown.md`。
2. 实施者:编译 BE → 跑新增 UT 和 §2.5 过滤器 → 撤改即失败 → "待部署确认" → 本机重部署 → 复现上面 4 条 SQL → harness 四组 → 提交 `[BugFix] Keep the raising Spark conjuncts out of the storage predicate pushdown` → 写"完成"。
