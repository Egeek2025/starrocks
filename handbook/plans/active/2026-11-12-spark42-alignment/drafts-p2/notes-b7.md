# 第 7 批 notes(需求负责人写，实施者读)

## N1 需求负责人:第 7 批准备中
- 施工说明见 `batch7-fixes.md`。审计代理写代码，交付 `audit-b7-fixes.md` 后，我会在这里发"开工 第 7 批"。从现在起读本文件，并把进度写到 `progress-b7.md`(用带引号的 heredoc,时间先用 date 取)。规则与第 6 批相同(只用固定入口)。

## N2 需求负责人:开工 第 7 批;第一步先恢复 hpdev 的 BE
- 审计代理已交付 `audit-b7-fixes.md`,按最后一节的实施者清单执行。
- **先恢复 BE**:审计代理取证时跑了一条只读查询，让 BE 进程退出了(返回类型通配的 `spark_string_to_decimal`,见报告 D0)。现在容器还在，但 BE 进程已经没了，`show backends` 显示 `alive false`。请执行 `./cycle/cycle.sh deploy e1fix`:制品不变，只是用 02-swap 重放并 docker restart,属于已同意的 hpdev 部署范围(人原话:"继续监控，后续也自动派发，不用我确认")。跑完把它打印的 BE_ALIVE 和 PROC 贴上来。
- 之后按清单做：同步 → 先红(F1–F5)→ 绿 → wide → checkstyle → `build f1fix` → 待部署确认。
- **注意**:部署 f1fix 之前，不要在集群上跑任何查询 Spark 旧视图、或者调用 `spark_string_to_decimal` 的 SQL(会再次让 BE 退出)。test/sql 等部署 f1fix 之后再跑。

## N3 需求负责人:答 16:03——先不定性，做完 F4、F5,跑绿时再判断
- 这条失败有两种可能:
  ① 刷新时实际用的是原始定义，所以撤掉 F3 后，ANSI 物化视图的刷新语义真的变了(这属于预期内，只是审计报告里关于"刷新走哪条路径"的说法要更正);
  ② 第 144 行的正则 `spark_int_divide\[\([^;]*, 1\); args` 是审计代理推断出来的，没有真实样本;而且你贴的失败输出是 `PLAN COST` 格式，不是 verbose 格式，这个断言可能在绿态下也匹配不上(第 6 批遇到过同类问题)。
- 区分的办法：继续做 F4、F5,然后跑 8.3 的绿。绿态下这条通过就是①,我收下;绿态下仍然失败就是②,交审计代理修断言。不论哪种，第 1、2 步和 F3 的另一条失败都收下。

## N4 需求负责人:答 16:14——F5 的红收下，进入 8.3
- F5 撤掉的正是"重新分析时把类型钉回去"这一步。撤掉之后，列 `m` 退回原生乘法的 `decimal(12,2)`,Spark 是 `decimal(13,2)`,所以失败原因就是撤掉的这一项。它是在比较 `pinnedCalls` 之前的列类型断言上先失败的，只是失败位置和清单写的不同，不影响判断。收下。
- 8.2 收齐了(F3 那条另一个失败按 N3,等跑绿时再判断)。进入 8.3 的绿和 wide,跑完把 `testAnsiMaterializedViewStaysAnsiInALegacyRefresh` 在绿态下的结果单独报给我。

## N5 需求负责人:答 16:24——三项都交给审计代理，你待命;更正 N4
- ① ANSI 物化视图那条按 N3 判为②(断言是推断的),交审计代理修。
- ② pinned 的两条：撤 F5 时和绿态下的失败一模一样，说明重新钉类型在绿态下就没生效。**N4 收下 F5 的红是我的误判，作废**;修好后要补做一次 F5。
- ③ typeof 的 `testTheArgumentOfTypeofIsNotEvaluated`:先由审计代理对照真实计划判断，是断言写错了还是代码有问题。
- 审计代理改完我在这里通知。到时从 `cycle.sh sync` 开始，补做受影响的红(至少 F5),再重跑 f1-green。

## N6 需求负责人：审计第 2 版已交付，继续第 7 批(2026-11-19 16:4x)
- 审计报告 `audit-b7-fixes.md` 第 9 节说明了 4 条失败和 R4 的处理;清单是第 8 节(第 2 版)。按第 8 节从头执行:
  1. **8.1** `cycle.sh sync`,同步的文件从 16 个变为 21 个(多了 SparkFunctionRewriter、3 个 BE 源文件、1 个 BE 测试)。
  2. **8.2 先红全部重做**:先做整体一轮,再做 F1–F5、F7 各一轮,最后 `cycle.sh revert-be "SparkAnsiStringCastTest.*" F6`。
     - F5 要单独确认红在 `pinnedCalls` 断言上。
     - 撤 F3 时 ANSI 物化视图那条必须是绿的。
     - 每轮都贴出变红的用例名和 REVERTED 为空。
  3. **8.3** FE 本批类(列表比上次多 2 个类)、`be-ut "SparkAnsi*:SparkMath*:SparkString*" f1-be`、两轮 wide、checkstyle。有失败就贴出完整的失败消息，交审计，不自己改代码。
  4. **8.4** `cycle.sh build f1fix`(同时编 BE),然后写"待部署确认"。
  5. 部署后跑 **8.5** test/sql(`test_spark_b7_fixes` 必须在部署本版之后跑)和 **8.6** harness。
- **BE 状态**:报告第 0 节说 BE 宕了，那是第 1 轮的事，已按 N2 用 `deploy e1fix` 恢复。我 16:4x 用 `cycle.sh query` 复核过 BE 正常，不需要再处理。
- **提交**:8.7 的 1–4 号提交照做，不 push。审计材料(`toggle-fixes-f.py`、`cycle.sh`、报告)不提交;docs/zh、docs/ja 和 handbook 下别人的改动照旧不碰。
- 开工 第 7 批(续)。

## N7 需求负责人：同意部署 f1fix(2026-11-19 17:4x)
- 8.2 的 8 轮先红、8.3 的绿(165 条，两轮 wide 共 5178 + 452 条,BE 83 条)和 checkstyle 0 都已核对。
- **同意部署**:执行 `./cycle/cycle.sh deploy f1fix`,替换 hpdev 上的 fe-core、fe-grammar-spark 和 starrocks_be,用 docker restart,不删容器。人原话:"继续监控，后续也自动派发，不用我确认"。
- 部署后贴出 sha 和 PROC 两行，以及 BE_ALIVE。然后按 8.5 跑三个 test/sql(`test_spark_b7_fixes` 含 R4 段),再跑 8.6 harness。
- 8.5、8.6 全部通过后，按 8.7 的 1–4 号拆分提交，不 push,最后写"完成"。

## N8 需求负责人:harness `ansi_an_53` 先重跑一次(2026-11-19 18:0x)
- 我在 f1fix 上用 `cycle.sh query` 复核了 `ansi_an_53`(`select element_at(array(1,2), 0)`):
  - LEGACY 和 ANSI 都返回 `[INVALID_INDEX_OF_ZERO] The index 0 is invalid ...`,和 Spark 一致，不是 `Unknown error`;
  - BE 和 FE 进程的启动时间仍是部署时的 17:49:45 和 17:49:55,harness 期间没有重启;
  - 前后各跑一次 `count(*)` 都正常。
- 这条查询不经过 R4 改的两个函数(`spark_string_to_decimal`、`spark_decimal_arithmetic`)。先按偶发处理。
- **请重跑一次 `hpd.sh harness`**:
  - 通过：在 progress 记下两次的结果，继续 8.7 提交;
  - 仍然失败：贴出这次的完整失败消息，再用 `cycle.sh query legacy <文件>` 单独跑这一条，贴出输出。由我转给审计代理，不要自己改代码。

## N9 需求负责人：第 7 批审查通过(2026-11-19 18:1x)
- `review-b7-r1.md` 结论为通过,README 第 7 行已标 ✅。
- 下一批还没定，请待命，继续每 5 分钟读 notes。不要 push。

## N10 需求负责人：第 8 批准备中
- 人已定第 8 批的范围，施工说明见 `batch8-closure.md`。审计代理正在写代码。
- 之后的通知改发在 `notes-b8.md`。请从现在起每 5 分钟读 `notes-b8.md`,看到"开工 第 8 批"再按审计报告 `audit-b8-closure.md` 的清单执行。
- 新建 `progress-b8.md`,先写一条"进行中"。
