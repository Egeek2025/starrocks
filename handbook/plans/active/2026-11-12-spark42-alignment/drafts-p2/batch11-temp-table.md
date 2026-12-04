# 第 11 批施工说明:Spark 方言支持 Databricks 的临时表

需求负责人 2026-11-21 写。基线是 HEAD `37ce02b04bb`(第 10 批之后)，部署 i1fix。调研见 `../research/temp-table-dbr.md`,拷问见 `../grill-state.md` 的"对齐 Databricks CREATE TEMPORARY TABLE"一节。

## 0 已定事项(人原话:"用方案B,fork 基于 4.2,3。5"、"按推荐"、"拷问结束")

- **D1174**:spark_version 取 3.5 和 4.2 时都默认支持，不加开关。人会 fork Spark 并对齐同一套语义，所以开源 Spark 原来报的错不再保留。
- **D1165 语法**:
  - `CREATE TEMP|TEMPORARY TABLE [IF NOT EXISTS] t`,后面接 `(列定义)`、`AS query`、`AS VALUES (...) AS v(cols)` 三者之一;
  - `[CREATE OR] REPLACE TEMP|TEMPORARY TABLE t ...`,其中 `IF NOT EXISTS` 和 REPLACE 一起用时报错;
  - `DROP TEMP|TEMPORARY TABLE [IF EXISTS] t`;
  - 这些语句一律由 Spark 方言自己翻译，**不再退回原生解析**。
- **D1166**:遇到以下写法明确报错，报错信息里写出子句名:
  - `USING`、`LOCATION`、`PARTITIONED BY`、`CLUSTER BY`、`OPTIONS`/`TBLPROPERTIES`;
  - 建表时带库名，例如 `db.t`。
- **D1167**:对临时表执行 `DELETE` 时报错，提示用重建表的办法代替。
- **D1168**:对临时表执行 `UPDATE`、`MERGE` 时报错，本期写成已知差异。
- **D1169**:不做 7 天上限，写成已知差异;临时表在会话结束时清理。
- **D1170**:CTAS 和 AS VALUES 复用 Spark 方言现有的 CTAS 翻译，只额外加上"临时"标记。查询部分保持 Spark 语义(ANSI、类型推导);列类型和方言下的永久表 CTAS 一致。
- **D1171**:Spark 方言里，**带库名的表引用不会解析到临时表**，只找永久表;不带库名时先找临时表。实现方式是在原生的表名解析处加一行钩子，符合 5a 规则。
- **D1172**:期望值暂时按 Databricks 文档写;fork 构建出来后接入 harness 复测，以 fork 的结果为准。
- **D1173**:本批只改 FE。

## 1 要求

1. **语法与翻译**:
   - 位置在 `SparkStatementBuilder` / Spark g4,以及 Spark 包内的新类。
   - 去掉 `CREATE TEMPORARY TABLE` 现在的显式拒绝(`SparkStatementBuilder.java` 约 282–285 行)，改为生成原生的 `CreateTemporaryTableStmt`(CTAS 走对应的临时 CTAS 语句)。
   - 先核实 Spark 词法里 `TEMP` 是不是 `TEMPORARY` 的别名;如果不是，就在 Spark g4 里加上。
   - `DROP TEMP|TEMPORARY TABLE` 加进 Spark g4,翻译成 `DropTemporaryTableStmt`。
   - **REPLACE 的实现**:临时表只有本会话可见，可以按"先删掉本会话的同名临时表，再建新表"处理，不要求原子。具体做法由审计代理定，并写明理由。
   - `REPLACE TABLE t` 不带 TEMP 时，维持现在的行为，不在本批范围内。
2. **限制检查**:
   - D1166 的报错放在 Spark 包里，在解析或翻译阶段做。
   - D1167、D1168 要等分析阶段才知道目标表是不是临时表，所以要在 Delete/Update 分析的入口加一行钩子;MERGE 本来就整体拒绝，不用另外处理。
   - 这两处钩子都只在 Spark 方言下生效，原生方言的行为保持不变。
3. **名字解析(D1171)**:
   - 在 `QueryAnalyzer` 约 2578 行和 `MetaUtils.getSessionAwareTable` 这两处查临时表的地方，各加一行 Spark 钩子：带库名并且是 Spark 方言时，跳过临时表。
   - DML 的目标表解析如果另有入口，也要一并覆盖，审计代理先列出全部入口。
4. **文档(docs/en)**:
   - 在支持清单里加上 `CREATE/REPLACE/DROP TEMP TABLE`,写明它是 Databricks 语义、开源 Spark 不支持;
   - 已知差异里写上 D1168(UPDATE/MERGE)和 D1169(7 天上限);
   - 写明带库名的引用不会指向临时表。
5. **不变**:
   - 原生方言下的临时表行为完全不变;
   - 原生文件除钩子行外 0 行改动，每个钩子都要写理由注释。

## 2 测试(先写，撤改后必须变红)

- **FE 单测**,覆盖以下几类用例，每类都要在 3.5 和 4.2 两个版本下各跑一遍:
  - **语法**:各种语法形式能解析成正确的语句;解析后得到的是 Spark 方言(不再退回原生)。
  - **CTAS 类型**:列类型和永久表 CTAS 相同。
  - **禁用子句**:每个禁用子句都报错。
  - **DML**:对临时表执行 DELETE、UPDATE 时报错;对永久表照常执行。
  - **名字解析**:带库名的引用解析到永久表，不带库名的引用解析到临时表。
  - **原生方言**:原生方言下结果不变。
- **test/sql `test_spark_b11_temp_table`**:
  - 建表、插入、查询;
  - 同名的永久表和临时表，分别用带库名和不带库名的方式查询;
  - CTAS 在 ANSI 下报错的语句照常报错;
  - REPLACE;
  - DROP TEMP;
  - 各项报错。
  - 会话隔离已有原生用例覆盖，可以不再写。
- **撤改脚本**:新增 `plan-audit/toggle-fixes-j.py`(J1、J2……),`cycle.sh` 加 `-j`。

## 3 分工与顺序

1. **审计代理**:负责代码、测试、文档、toggle 和 cycle 扩展，交付 `audit-b11.md`,最后一节是实施者清单。不编译，不提交。
2. **实施者**的清单:
   1. sync;
   2. revert;
   3. fe-ut;
   4. wide;
   5. checkstyle;
   6. `build j1fix`;
   7. 写"待部署确认";
   8. deploy;
   9. test/sql:本批的用例，加上 b9、b10 的回归和 view_freeze;
   10. harness 四组;
   11. 拆分提交，不 push。
3. **需求负责人**:审查，在集群上抽测。
