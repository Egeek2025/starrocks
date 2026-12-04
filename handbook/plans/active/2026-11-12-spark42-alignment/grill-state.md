# Spark 方言对齐 Spark 4.2 与 ANSI:拷问状态

状态:**拷问结束待确认**(两个子议题第 1 轮均已答"按推荐",2026-11-12)。
- 2026-11-12 由 onedata-platform `.scratch/unified-udf/grill-state.md` 迁入(人定:SR 的内容只存 SR 仓库)。Q/D 编号沿用 onedata 主会话分配的号段(Q1712–Q1729、D1120–D1149),仅作追溯标签。
- 规格:`spec-phase1-spark42.md`(一期:4.2 关 ANSI)、`spec-phase2-ansi.md`(二期:ANSI)。调研与实测:`research/`。

# 子议题:SR Spark 方言对齐 Spark 4.2(2026-11-12 起)

范围:只考虑 SR 本身对齐,不含平台集成(人定 2026-11-12)。方向已定:不新开方言,`sql_dialect='spark'` + 解析期版本开关。设计底稿:`research/spark42-version-design.md`。

## 轮次
第 1 轮(2026-11-12):已发 Q1712–Q1721;人答"按推荐"(2026-11-12),全部按推荐定。

## 已定决策
- 不新开方言,用版本开关(人 2026-11-11/12)。
- 只做 SR 对齐,不含平台集成(人 2026-11-12)。
- 生产 4.2 跑 JDK 21,`digit_mode=SHORTEST`(人 2026-11-11)。
- Q1712:第一期按生产 4.2 关 ANSI 对齐;ANSI(B 类，含 B3)第二期单独立项(人 2026-11-12,按推荐)。
- Q1713:生产 4.2 沿用 timeParserPolicy=LEGACY(按推荐)。
- Q1714:开关方案 a:`spark_version` + 三态 `spark_ansi_enabled`(default 跟随版本)+ 新增 `spark_time_parser_policy`(default 跟随版本)+ `size_of_null` 有效值 = sizeOfNull && !ansi;有效值只在每条语句解析时的 `SparkSemantics` 快照里算(按推荐)。
- Q1715:第一期只保证 LEGACY 完整;CORRECTED 维持现状、差异照常登记;EXCEPTION 解析期按 CORRECTED 处理并给警告(按推荐)。
- Q1716:4.2 下只含空分组集的 `GROUPING SETS (())` 改写为全局聚合;混合分组集先实测再定(按推荐)。
- Q1717:4.2 新增的 135 个函数第一期一律明确报"不支持",按需逐个加;`session_user` 例外，映射成只返回用户名(按推荐)。
- Q1718:4.2 下只支持 `::`(=CAST)与 `<<` `>>` `>>>`;其余新语法报"不支持";3.5 下全部按语法错误拒绝(按推荐)。
- Q1719:V1/V3/V5/V7/V9a–c 全部按版本区分，选择在解析期固化进函数名或常量参数;V5 需在 3.5 下补报错(按推荐)。
- Q1720:跨版本查视图保持建视图时的语义;补两条 FE 测试覆盖两个方向(按推荐)。
- Q1721:等 r2 整改与 3.5 提交拆分完成后，同一分支另起阶段：开关与快照 → harness 加版本维度(4.2 用 JDK21)→ 各差异项;ANSI 单独立项(按推荐)。

## 待定问题(前沿)
子议题第 1 轮无待定;Q1716 附带实测已完成：只改写恰好一个 `()`,混合分组集三方都 0 行，不动(2026-11-12)。

## 待写清单
D 候选(待向 D1120–D1149 落号，等人宣布拷问结束):版本开关模型(Q1714)、语义快照规则、4.2 第一期范围(Q1712/1713/1715/1717/1718)、视图版本语义(Q1720)。术语候选:语义快照(SparkSemantics)、A/B/C 类差异。

# 子议题:SR Spark 方言 ANSI 对齐(二期,2026-11-12 起)

范围:只考虑 SR 本身。底稿:`research/spark-ansi-phase2-design.md`,实测在 `research/ansi-probe/`。一期(4.2 关 ANSI)拷问已无待定;Q1716 附带实测完成。

## 轮次
第 1 轮(2026-11-12):已发 Q1722–Q1729;人答"按推荐"(2026-11-12),全部按推荐定。Q 号段 Q1700–Q1729 至此用完,下一轮需向主会话再要。

## 已定决策
- ANSI 作为二期单独立项(Q1712,人 2026-11-12)。
- Q1722:3.5/4.2 共用一套 ANSI 实现;有效值取自 SparkSemantics 快照;错误类名统一用 4.2 的(按推荐)。
- Q1723:B-1 类型推导、B-2 运行期报错、B-3 惰性求值三块都做，一个交付(按推荐)。
- Q1724:FE 分析期新增 SparkTypeCoercion(ANSI 与非 ANSI 两套),结果固化为显式 CAST;不改 TypeManager;非 ANSI 规则顺带修 N-S10 的比较类差异(按推荐)。
- Q1725:AND/OR/搜索式与简单 CASE(含后续 WHEN)/IF/COALESCE/IFNULL/NVL 在子树含"可能报错表达式"时按行求值，否则整块;复用 `_evaluate_on_owned_rows`;上线前基准(按推荐)。
- Q1726:只承诺条件表达式短路;Spark 方言 ANSI 下 FE 优化器不把可能报错表达式移出条件分支、不做公共子表达式外提;跨算子顺序不承诺并写文档(按推荐)。
- Q1727:错误文本 `[ERROR_CLASS] 简短说明`,差分测试只比错误类名(按推荐)。
- Q1728:ANSI 改为分析期选 BE 的 ANSI 变体，不再靠 sql_mode 位;补齐 try_add/subtract/multiply/sum/to_number/parse_url/make_timestamp 等;try_divide 按 r2 N-S9 先修(按推荐)。
- Q1729:size_of_null、nullInEmptyListBehavior 跟随 ANSI 在快照里算;enforceReservedKeywords/doubleQuotedIdentifiers/relationPrecedence 二期不做;INSERT 按 storeAssignmentPolicy(生产 LEGACY)不改(按推荐)。

## 待定问题(前沿)
二期第 1 轮无待定。

## 待写清单
D 候选:ANSI 版本无关、三块范围、惰性求值语义、错误文本格式。术语候选:可能报错表达式、惰性求值(条件表达式按行求值)。

# 子议题：对齐 Databricks CREATE TEMPORARY TABLE(2026-11-21 起)

调研见 `research/temp-table-dbr.md`。

已定方案(人原话):"用方案B,fork 基于 4.2,3。5"。
- 人会 fork Spark 并对齐这套语义;
- Spark 方言在 3.5 和 4.2 两个版本都默认支持，不加开关。

号段：主会话 2026-11-21 分配 Q1745–Q1760、D1165–D1176,只用于这条线。TT1–TT9 依次对应 Q1745–Q1753。

## 第 1 轮(2026-11-21):已发 Q1745–Q1753,人答"按推荐"(2026-11-21),全部按推荐定
- Q1745 语法范围;Q1746 禁用子句报错;Q1747 DELETE;Q1748 UPDATE/MERGE;Q1749 7 天上限;Q1750 CTAS 复用;Q1751 带库名引用跳过临时表;Q1752 测试参照;Q1753 批次。

## 已定(第 1 轮，全部按推荐)
- **Q1745 语法**:
  - 建表：支持 `CREATE TEMP|TEMPORARY TABLE`,形式有列定义、AS query、AS VALUES 三种;
  - 替换：支持 `[CREATE OR] REPLACE TEMP|TEMPORARY TABLE`;
  - 删除：支持 `DROP TEMP|TEMPORARY TABLE [IF EXISTS]`;
  - `IF NOT EXISTS` 保留，和 REPLACE 一起用时报错。
- **Q1746**:出现以下子句时明确报错，报错信息里写出子句名:USING、LOCATION、PARTITIONED BY、CLUSTER BY、OPTIONS/TBLPROPERTIES,以及带库名的建表。
- **Q1747**:对临时表执行 DELETE 时报错，与 Databricks 一致。
- **Q1748**:对临时表执行 UPDATE 或 MERGE,这一期都报错，并写进已知差异;等主键表的能力有了再补。
- **Q1749**:不做 7 天上限，写进已知差异。
- **Q1750**:CTAS 沿用 Spark 方言现有的 CTAS 翻译，只额外加一个临时标记。
- **Q1751**:Spark 方言里，带库名的引用不解析到临时表，与 Databricks 一致;实现方式是加一行钩子。
- **Q1752**:期望值先按 Databricks 文档写;fork 出来后接入 harness 复测，结果以 fork 为准。
- **Q1753**:作为二期第 11 批，只改 FE。

## 待定问题(前沿)
无待定问题。人 2026-11-21 宣布"拷问结束"。

## 落盘(2026-11-21,拷问结束后)
- Q1745 到 Q1753 依次落盘为 D1165 到 D1173,内容和上面"已定"一节逐条对应。
- 方案 B,两版都支持，记为 D1174。
- 施工说明在 `drafts-p2/batch11-temp-table.md`。
