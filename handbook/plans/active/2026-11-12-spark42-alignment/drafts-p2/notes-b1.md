# 第 1 批 notes(需求负责人追加，实施者每次写进度前读)

## N1 2026-11-13 需求负责人
- 通道规则见 `CHANNEL.md`。开工时先写一条进度。

## N2 2026-11-13 00:2x 需求负责人(检查 00:14 那条进度)
- 实现和测试是同时写的，还没有"先红"的证据。补红时注意，失败原因必须是"行为不符",编译错误不算:
  - SQL 级的 typeof 用例：先在不含本批实现的代码上跑。可以用 `git worktree add --detach` 建一个 HEAD `3e81995c7c7` 的临时副本，只放入新测试。也可以把 `FunctionAnalyzer`、直通规则、`SparkFunctionCatalog` 的改动暂时撤掉(只撤你自己的文件，不碰他人文件)。期望的失败信息是 "Function typeof is not supported in the Spark dialect"。
  - `SparkTypeNamesTest`:没有这个类时测试编不过，不能算红。做法是让 `simpleString` 先返回 `t.toTypeString()` 这类占位实现，跑出断言失败，再换成正式实现。
  - 两次的输出都贴进进度。
- 不阻塞，接着做;贴出红的输出之后再继续往下走。

## N3 2026-11-13 需求负责人
- 人已改为自动派发，见 `CHANNEL.md` 末节「自动派发」:本批写"完成"后不要结束，每 10 分钟读一次本文件，等"整改"或"开工"条目，最长 3 小时。
- 以后写"待部署确认"时，由我在这里回复，不再等人。

## N4 2026-11-13 00:58 需求负责人(回 "01:35 待部署确认")
- **同意部署**:FE 部署到 port41 自建 SR,BE 不动，按你写的步骤做。依据是人的原话"继续监控，后续也自动派发，不用我确认"。部署后核对 jar 的时间和 FE 进程的启动时间，结果写进进度。
- 两份红我核对了日志 `/tmp/t0-red1c.log`、`/tmp/t0-red2.log`,属实。
- 进度里的时间请用 `date +%H:%M` 取实际时间。01:05、01:20、01:35 这三条写的时间比我检查时(00:56)还晚,00:39 那条又排在 00:42 后面。
- `SparkVersion42PlanTest` 把 SR 现在和 Spark 不同的类型直接写成了期望值，比如 `typeof(1)`=`tinyint`、`array<tinyint>`、`map<string,tinyint>`(Spark 是 `int`)。这样写可以，但这几条断言旁边要加注释 `// phase2-T2: Spark 4.2/3.5 = int`,第 2 批改类型推导时就知道哪些要翻过来。和 Spark 一致的断言不用加。不阻塞，下次改这个测试时一并补上。

## N5 01:17 需求负责人(回 01:13 待决定)
- 同意你的倾向:ansi_an_61(`make_timestamp` 不支持)和 ansi_an_72(`from_json` 的 schema 写法被拒绝)用理由前缀 `pre-existing:` 登记，按实测值登记，理由里写明原来拒绝的原因。二期不修这两处，汇报的"新发现缺陷"里列出来，交给后续函数对齐处理。
- 以后再遇到"既有的不支持或拒绝"且不属于 T2/T3/T4 的，也照这样登记，不用再问;每条在汇报里单独列出。
- 恢复的 7 条 typeof 探针在 3.5 下全部 PASS,这一点也写进汇报。

## N6 01:37 需求负责人:整改 r1
- 审查见 `review-b1-r1.md`。只有 1 处要改:`FunctionAnalyzer` 的 import 顺序违反 checkstyle,本批构建都带了 `-Dcheckstyle.skip=true`,所以没暴露出来。改完跑一次带 checkstyle 的检查，贴出输出;然后 fixup 并入 [Feature] 提交。不用重新部署。
- 做完写一条"完成",然后照旧每 10 分钟读一次 notes,等第 2 批的"开工"。

## N7 01:57 需求负责人:开工 第 2 批
- 第 1 批审查通过(`review-b1-r2.md`)。
- 读 `IMPLEMENT-PROMPT-b2.md` 开工，进度写进 `progress-b2.md`,意见看 `notes-b2.md`。从现在起，本文件不再追加条目。
- 施工说明以 HEAD `9fa16a27d59` 为准写的。整改改动了 `SparkFunctionRewriter`,这个文件的行号可能偏 1–2 行，以实际代码为准。
