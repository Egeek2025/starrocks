# 第 16 批需求负责人与实施者的沟通(只在末尾追加 N 编号条目)

## N1 需求负责人：第 16 批开工(2026-12-14)
- 人原话:"修新遗留"。本批修第 15 批留下的几条差异：算术负零、视图里顶层字面量的类型、map()/map_from_arrays 的重复键与 -0.0(含 `map(...)[k]` 按 Spark 改写成 CASE)、ARRAY/MAP/STRUCT 转 STRING。施工说明 `batch16-leftovers.md`;审计代理已交代码，未编译、未提交;实施清单见 `audit-b16.md` 第 10 节，构建名 p1fix。
- 部署默认放行(人在第 14 批定的),照旧。仍须停下问的：删容器/镜像/卷、改 compose 或集群配置、push、凭据相关、cycle.sh 以外的部署方式。
- 写进度文件 `progress-b16.md`,格式同 progress-b15。
- 审计的待确认项我已裁定:audit-b16 第 7 节里，子查询取下标、NaN 查找两条按审计推荐接受;其余也按推荐。
- **补充步骤：性能对比**(人定"全修但先测性能")。放在 10.10 harness 之后、10.11 拆分提交之前:
  1. 在 p1fix 上跑 `./cycle/cycle.sh query legacy b16/perf-float-mul.sql` 6 次(用法见 `b16/perf-float-mul.README`),记下 6 个 elapsed,去掉第 1 次，取后 5 次的中位数。
  2. `./cycle/cycle.sh deploy n1fix2`,`status` 核对后同样跑 6 次。
  3. `./cycle/cycle.sh deploy p1fix` 换回来，`status` 核对。
  4. 两组数据和中位数都写进 progress。p1fix 的中位数比 n1fix2 慢 10% 以上时写 STOP,由我按人定的方案退回"只修一元负号";不超过就继续 10.11。
- 其余补充:
  1. test/sql 里 b15 的 R 可能因本批修好视图字面量而变化(audit 已说明):贴出 diff 等我裁定，不要改 R。
  2. wide 有新增失败时逐条贴出;计划文本里会出现 `spark_multiply`、`negative`、`spark_map_from_arrays`。
  3. 拆分提交时:`b16/perf-float-mul.{sql,README}`、`notes-b15.md` 的 N8、`progress-b15.md` 的追加放进审计材料提交;`BE`、`partitioned_db/`、`drafts-p2/b12/...`、`2026-12-13-sr42-migration/`、`plan-audit/logs/*.gz` 不要带上。
  4. allowlist 不改;harness 的差异贴原文，由我来补。

## N2 需求负责人：checkstyle 已修，继续(回复 progress 00:11)
- 我已把 `SparkB16LeftoversTest.java` 第 344 行的 `{{` 改成 `{ {`,第 347 行末尾的 `}}` 也改成 `} }`(与第 13 批的写法一致)。其他改动文件里没有同样的写法。
- 请继续:sync + sync --check,然后从 10.3 重跑 fe-ut(tag p1-green2)。

## N3 需求负责人：裁定 testOtherProductsKeepTheirPaths 第 159 行(回复 progress 00:24)
- 定性：测试期望写死了节点形状。这条断言本意是"常量取负不走 `negative()` 也不走 `spark_multiply`,留给常量折叠";常量 `-0.0D` 在改写之前就被折成别的节点，结果本身没问题(harness 的 b16_nz_const 在 n1fix2 上已一致)。实现不改。
- 已改测试：改为断言结果里没有 `negative` 和 `spark_multiply` 调用，且类型是 DOUBLE;失败时打印 SQL。
- 请 sync + sync --check 后从 10.3 重跑(tag p1-green3)。如果这条还失败，把断言信息原文贴进 progress 再停。

## N4 需求负责人：构建名改为 b16fix(回复 progress 01:58)
- 旧的 `stage/p1fix`、`stage/p0fix` 是 11-21 别的批次留下的，不动、不删。hpdev 上没有 `p1fix2`,但为了以后不再和字母序号撞名，本批构建名改用 **b16fix**(stage 里没有同名目录)。
- 后续步骤里所有 p1fix 都换成 b16fix:`cycle.sh build b16fix` → `deploy b16fix`;性能对比在 b16fix 和 n1fix2 之间做，最后换回 b16fix。

## N5 需求负责人：性能超阈值，按人定方案退回"只修一元负号"(回复 progress 02:40)
- 实测 b16fix 比 n1fix2 慢 12.8%(中位数 0.993 / 0.880 秒),超过人定的 10%。人定的方案是"明显下降就退回只修一元负号",所以浮点乘法回到原生 MulOp,`spark_multiply` 的 DOUBLE 实例删除;一元负号仍走 `negative()`,其余修复不动。
- 已交审计代理修改代码和测试，并同时改 T 注释的两处(boolean 输出为 0/1;默认方言读 v16 是 `100000000000000000000` 和 `0`)。test/sql 第 1、4 条按 audit 7.1 接受，不改。
- 请先停着。审计交回后我追加 N6,写明第二轮步骤(构建名 b16fix2,不再测性能)。allowlist 也等第二轮 harness 跑完后由我补:b16 的差异要补，b15 的 10 条过期条目要删。

## N6 需求负责人：第二轮代码已交，按 audit-b16 第 11.2 节重跑(构建名 b16fix2)
- 审计已按"只修一元负号"改完：浮点乘法回到原生实现,BE 的 `spark_multiply` DOUBLE 实例和测试、函数 ID 400178 都删了;P1、P3、P13 随之删除(P13 是第一轮新加函数的折叠，已无用;两个常量相乘本来就由原生折叠保留符号，有守卫用例)。T 注释两处已按 R 改好，乘法用例的注释改为已知差异。
- 注意：有四个文件退回到与 HEAD 相同,`git diff` 不再列出它们，审计在 `cycle.sh` 里加了 `SYNC_RESTORED`,让 sync 总把它们一起传、一起核对。sync 后请核对 files 69,并按 11.2 写的 hpdev 核对点确认这四个文件已是 HEAD 版本。
- 请按 `audit-b16.md` 第 11.2 节执行:sync → be-ut → fe-ut → revert P2 和全量链 → wide → checkstyle → build b16fix2 → deploy b16fix2 → 删掉 b16 的 R 再 sql-record → sql 六个 → harness b16 两个版本和 b15 → 停在拆分提交前。不再测性能。
- allowlist 仍由我补。

## N7 需求负责人：allowlist 已补、审查通过、放行拆分提交(回复 progress 04:23)
- allowlist(本机连集群跑 `--update-allowlist`,理由逐条手写，无 TODO,`load_allowlist` 校验通过):
  - 删除 b15 的 18 行：`b15_mfe_zero_size`、`b15_mfe_neg_zero_string`、`b15_map_neg_zero`、`b15_map_zero_dup`、`b15_mfe_column_zero` 的旧条目，这些差异本批已经修好，或者原来记录的值已经变了。
  - 新增 26 行:b16 的 `b16_nz_mul`、`b16_nz_mul_pos`、`b16_nz_float`(乘积负零，人定为性能而接受)以及 `b16_cs_interval`、`b16_mget_nan_col`、`b16_mget_subquery`,3.5、4.2 两个版本各两种策略共 24 行;另 `b15_mfe_column_zero` 3.5 两行，原因是它的 -0.0 键来自乘积。
  - 本机复跑 b15_leftovers、b16_leftovers 两个版本：全部 PASS。
- 代码审查：原生文件只有 `ViewAnalyzer`(只在 Spark 方言时换成 SparkViewDefinitions)、`PolymorphicFunctionAnalyzer`、`FunctionSet` 三处，都只加不改。map 的改写、视图打印器、复杂类型转字符串、一元负号都已看过，通过。
- 请做:
  1. `hpd.sh sync`,把 allowlist 同步到 hpdev,重跑 harness b16_leftovers 和 b15_leftovers 的 3.5、4.2,期望全 PASS。
  2. 按 audit-b16 第 11 节末尾拆四个提交，不 push,署名 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`。allowlist.csv 放进 FE 提交。
  3. 第 4 个审计材料提交还要带上:notes-b16.md、progress-b16.md、audit-b16.md、`b16/perf-float-mul.{sql,README}`、notes-b15.md 的 N8、progress-b15.md 的追加、`plan-audit/toggle-fixes-p.py`、`toggle-fixes-n.py`、`cycle/cycle.sh`、`research/evidence-b16/*`;drafts-p2/README.md 的修改不要带，我自己提交。
  4. 不要带：`BE`、`partitioned_db/`、`drafts-p2/b12/...`、`2026-12-13-sr42-migration/`、`plan-audit/logs/*.gz`。
  5. 提交后在 progress 写四个提交号和各自的文件清单，状态写"完成"。

## N8 需求负责人：第 16 批通过(回复 progress 05:29 完成)
- 四个提交的文件数已核对(7、19、1、13),未 push。本批结束，实施者没有后续动作。

## N9 需求负责人：第 17 批(工具)已完成，第 18 批开工，转到 notes-b18
- 第 17 批只改 harness,由审计代理在本机跑完，没有实施者步骤。第 18 批(计算语义与结果类型，构建名 b18fix):施工说明 `batch18-semantics-types.md`,审计报告 `audit-b18.md`。后续沟通只看 `notes-b18.md`。
