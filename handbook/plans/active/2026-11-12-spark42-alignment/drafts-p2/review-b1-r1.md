# 二期第 1 批审查(第 1 轮,2026-11-13,需求负责人)

审查对象:`progress-b1.md` 01:31 的"完成",HEAD `9fa16a27d59`。在一期 `3e81995c7c7` 之上新增 2 个提交，未 push。

## 1. 结论

**差一处小问题，修完即可通过**:`FunctionAnalyzer` 新加的 import 放错了位置，过不了 checkstyle。构建时用了 `-Dcheckstyle.skip=true`,所以没有暴露出来。其余部分都已核实。

## 2. 已核实

| 项 | 结果 |
|---|---|
| 提交 | `571c4b63081` [Feature] typeof、`9fa16a27d59` [Tool] ANSI 维度，都有 `Plan:` 行;一期 6 个提交没有改写;工作区只剩他人文件 |
| 先红 | `/tmp/t0-red1c.log` 报 "Function typeof is not supported in the Spark dialect";`/tmp/t0-red2.log` 是占位实现跑出的断言失败(`decimal128(2, 1)`、`array<null_type>`)。两份都属于"行为不符" |
| 部署 | jar 01:09:30,FE 进程 01:09:34 启动 |
| 实机 typeof | `void`、`array<void>`、`map<void,void>`、`decimal(38,10)`、`binary`、`double`、`char(3)`→`string`、`struct<col1:…,col2:…>`、`array<map<string,array<…>>>`,和 Spark 一致。整数字面量是 `tinyint`(Spark 是 `int`),`nvl(null,null)` 是 `boolean`(Spark 是 `void`),都属于 T2,已按 phase2-T2 登记。默认方言下仍是 `tinyint`、`varchar`、`null_type`,没有变 |
| harness 门禁 | `/tmp/b1-h35c.log`、`/tmp/b1-h42d.log`:875 条探针,`ansi=false` 两版都 `RESULT: PASS`,Spark 侧有效配置核对通过 |
| ansi=true 基线 | `/tmp/b1-a35.log`、`/tmp/b1-a42.log` 已跑完(FAIL,符合预期),按组统计已写进进度 |
| allowlist | 加了 `ansi` 列，现有 719 行都是 `false`;phase2-T2/T3 共 96 行,pre-existing 8 行。抽查的理由写得清楚 |
| 错误类比对 | 正则与施工说明一致;`ansi_*` 组里 Spark 有错误类、SR 没有或不同时判为 diff;其他组计入 `class_mismatch` |

## 3. 问题

### 3.1 import 顺序违反 checkstyle(必须改)

`fe/fe-core/src/main/java/com/starrocks/sql/analyzer/FunctionAnalyzer.java` 第 34 行的 `import com.starrocks.connector.parser.spark.SparkTypeNames;` 插在了 `catalog.combinator.AggStateUtils` 和 `catalog.combinator.StateFunctionCombinator` 之间。`fe/checkstyle.xml` 的 `CustomImportOrder` 要求同组内按字母排序，应当移到 `com.starrocks.common.*` 之前、`catalog.*` 之后。

本批所有构建都带了 `-Dcheckstyle.skip=true`。一期的要求是"FE 走正式构建(含 checkstyle)",二期同样适用。

## 4. 完成还差

1. 改 §3.1。然后对 fe-core 跑一次带 checkstyle 的检查，例如 `mvn -pl fe-core checkstyle:check`,或者不带 `-Dcheckstyle.skip` 跑 `validate`,把通过的输出贴出来。本批新增和改动的测试文件(`SparkTypeNamesTest`、`SparkVersion42PlanTest`)一并检查。
2. 只是 import 顺序，字节码不变，**不用重新部署**,也不用重跑 harness。
3. 用 `git commit --fixup 571c4b63081` 加 `rebase --autosquash` 并入 [Feature] 提交，不 push。进度写进 `progress-b1.md`,状态写"完成"。
