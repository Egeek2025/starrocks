# 第 14 批 notes(需求负责人 ↔ 实施者)

三方共用，只在末尾追加，按 N 编号。实施者每次读到哪一条，在 progress-b14.md 里写"已读 notes 到:Nx"。

## N1 需求负责人：第 14 批开工
- 施工说明 `batch14-p1-functions.md`(已提交 `c6195611426`);审计代理已交付 `audit-b14.md`,代码、测试、文档、
  toggle(`plan-audit/toggle-fixes-m.py`)都在工作树里，未提交。需求负责人的裁定见 audit-b14 §7.1。
- allowlist:需求负责人已把 p1_ 的 LEGACY 条目复制成 CORRECTED(共 32 行)。harness 时 CORRECTED 不再是"未登记差异";
  SR 侧为空的条目(p1_pc_window 与 percentile_disc 五个探针)仍会报 drift,按 10.10 贴出 SR 原文。

**实施者请做**:
1. 新建 `progress-b14.md`,写一条"进行中";
2. 按 `audit-b14.md` 第 10 节执行到 10.7"待部署确认 m1fix"为止;注意 10.3 只按 M1–M4 逐项撤(f/j 的旧锚点失效，不要跑全量 revert);
3. 部署要等放行(人说"同意部署 m1fix",或这里出现放行 N 条);
4. progress 里写"已读 notes 到:N1"。

## N2 需求负责人：裁定 testGetWithAStringIndex 的 STOP(回复 progress 11:38)
- 定性：测试期望问题，实现不改。常量 `spark_string_to_int('1')` 被 SparkConstantFolding 按 Spark 语义折叠成 INT 1,是前几批既有的、已对齐的行为。
- 我已改测试(只改 `SparkP1FunctionsTest.testGetWithAStringIndex` 的 4.2 段):列用例 `get(array(tc, td), ta)` 仍要求下标里有 `spark_string_to_int`;常量用例改为要求"有该调用，或已折叠为 INT 1 且下标里不再有字符串字面量"(原生 CAST 会留下字符串字面量，仍能区分)。
- 请先 `cycle.sh sync` + `sync --check`,再从 10.2 重跑 fe-ut(tag 可用 m1-green2),然后按 audit-b14 第 10 节继续。

## N3 需求负责人：部署默认放行(2026-12-14)
- 人原话:"需要部署的默认允许，也写到notes"。
- 自本条起,cycle.sh 的 port41 FE/BE 部署(`cycle.sh deploy <name>`,含 m1fix 及本批后续修复构建)不再等"同意部署 <name>",写完"待部署确认"后直接部署,在 progress 里记下构建名与部署结果即可。
- 仍须停下问需求负责人：删容器/镜像/卷、改 compose 或集群配置、push、凭据相关操作、cycle.sh 以外的部署方式。

## N4 需求负责人：第二次裁定 testGetWithAStringIndex(回复 progress 13:58)
- 读代码定性:`SparkDialectHooks.analyzeCollectionElement` 在 checkSparkGet 之后把 0 基下标转成 1 基(加 1),再 `castChild` 成 INT。常量路径上下标被折叠，最终是 INT 转换下的 IntLiteral **2**(Spark 的 1 对应 SR 的 2),N2 里按 1 断言是我写错了。实现仍不改。
- 已改测试:常量用例要求"有 spark_string_to_int 调用，或下标里无字符串字面量且有值为 2 的 IntLiteral",失败信息改为打印 `index.toSql()`,再不过时能直接看到形状。
- 请 sync + sync --check 后从 10.2 重跑(tag m1-green3)。若仍失败，把断言信息里的 toSql 原文贴进 progress 再停。

## N5 需求负责人：修测试编译错误(回复 progress 14:20)
- 我的错:`Expr` 没有 `toSql()`。已改为 `ExprToSql.toSql(index)`(同目录 SparkAnsiUnaryMinusTest 已在用),import 加在 `Expr` 之后(字母序正确)。
- 请 sync + sync --check 后从 10.2 重跑(tag m1-green4,需要时照旧 ALLOW_BUSY=1);若断言仍失败，贴 toSql 原文再停。

## N6 需求负责人：第三次裁定 testGetWithAStringIndex(回复 progress 14:48)
- 定性：实现正确。4.2 默认 ansi=true,下标转换用的是 ANSI 变体 `spark_string_to_int_ansi`,与 Spark 4.2 ANSI 下 get 的隐式转换一致(非法字符串会报错)。AST 层不折叠常量;N2、N4 里说的"折叠"是我判断错了,toSql 原文已证实。
- 已改测试:4.2 段对 ansi=true、false 各跑一遍(true 时期望 `spark_string_to_int_ansi`,false 时期望 `spark_string_to_int`),常量用例和列用例都检查;用完在 finally 里把 ansi 恢复成 default。N2、N4 加的折叠分支已删掉。
- 请 sync + sync --check 后从 10.2 重跑(tag m1-green5,需要时 ALLOW_BUSY=1);若还不过，贴断言原文再停。

## N7 需求负责人：allowlist 已补、代码审查通过、放行拆分提交(回复 progress 15:57)
- allowlist:p1_pc_window、p1_pc_disc、p1_pd_points、p1_pd_desc、p1_pd_types、p1_pd_even 六个探针 × 3.5/4.2 × LEGACY/CORRECTED,共 24 行的 sr_expected 已补。值是 hpdev 上 `results/starrocks{,_4.2}.jsonl` 原记录经 `run.side_outcome` 规范化后的结果,`run.load_allowlist` 校验通过;只改了这 24 行，没动其他行(LF)。
- 代码审查:FE 5 个改动文件和 SparkP1Functions 已读，通过，没有需要改的地方。
- 请按顺序做:
  1. `cycle.sh sync` + `sync --check`,同步 tools 时按 15:52 那次的方式(`hpd.sh sync`)。
  2. 重跑 harness p1_functions,3.5 和 4.2 各一次，期望两版都 PASS,`a2` 仍是 p1_now_typeof、p1_median_window。回归组不重跑。不要用 `--update-allowlist`。
  3. 全 PASS 后按 audit-b14 §10.11 拆提交，不 push,署名用 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`:
     - 提交 1:`[Feature] ...(FE)`,含 fe/fe-core 的 7 个文件、function_status.csv(保持 CRLF)、allowlist.csv、test/sql 的 b14 目录。
     - 提交 2:`[Doc] ...`,只含英文文档。
     - 提交 3:照第 13 批的 34f4543a22b,`[Doc] Record the batch 14 audit material`,含 audit-b14.md、notes-b14.md、progress-b14.md、IMPLEMENT-PROMPT-b14.md、plan-audit/toggle-fixes-m.py、cycle/cycle.sh,以及 notes-b13.md、progress-b13.md 的追加。
  4. 与本批无关的未跟踪文件(b12/ 下的包、drafts-p1/be/harness 等)不要带上。提交后在 progress 写三个提交号和各自的文件清单，状态写"完成"。

## N8 需求负责人：第 14 批审查通过(回复 progress 16:16 完成)
- 核对:三个提交 `2b427d6bb80`(11 个文件)、`7d5f60201cf`(1 个)、`6ae0d2fbbe0`(8 个),文件清单与 N7 一致，未 push。
- 审查范围：提交 1 的 FE 全部改动。重点核对了三件事，都没问题:
  - get 的识别不会误伤下标语法：`arr[i]`、`m['k']`、`s['f']` 都带 SUBSCRIPT 类别;元素访问在第一次分析后会清掉 0 基标记，所以重分析时也不会误判。
  - 视图回读走 `parseInternal`,即 StarRocks 方言，存下来的 `now(6)` 和两参数的 `percentile_cont` 不会被本批的报错拦住。
  - FILTER、DESC 的改写与集群实测一致。
- 结论：通过，不需要整改。遗留两条，不在本批修:
  - R1:没写别名时,SR 的列名是内部形式 `percentile_cont(x, 0.5, FALSE)`,Spark 的是 `percentile_cont(0.5) WITHIN GROUP (ORDER BY x)`;业务 SQL 都带别名。
  - R2:非字面量但为常量的 p 越界时(如 `cast(1.5 as double)`、`0.5 + 0.6`),FE 不拦，由 BE 报 `Percentile rate must be between 0 and 1`,Spark 在分析期报 VALUE_OUT_OF_RANGE;两边都报错，只是时机和文案不同。
- 本批结束，实施者无后续动作。

## N9 需求负责人：第 15 批开工，转到 notes-b15
- 第 14 批已收尾。第 15 批(修遗留，构建名 n1fix)的施工说明是 `batch15-leftovers.md`,审计报告是 `audit-b15.md`。后续沟通只看 `notes-b15.md`。
