# 第 28 批需求负责人与实施者的沟通(只在末尾追加 N 编号条目;汇报一律用中文)

## N1 需求负责人：第 28 批开工(2026-12-17,构建名 b28fix)
- 内容:B0(Spark 方言 percentile 的非字面量百分比在 FE 折叠或拒绝，不再交给 BE;此前曾致 BE 段错误)与 B1–B7(bool_or 等全 NULL 组、整数转 BINARY、contains 等参数、split、mod、count()、窗口里的 any_value)。施工说明 `batch28-replay-defects.md`,审计报告 `audit-b28.md`,**按第 5 节执行**。另含发布里程碑的文档(docs/en、docs/zh 的已知差异与中文补齐)与探针 `known_diffs.sql`。代码已由需求负责人从并行 worktree 移到 port41,没编译过;cycle.sh 已支持 B 项(含 B0a 这类名字)。
- 补充:
  1. 部署默认放行。
  2. B0a–B0d、B1–B7 逐项撤改都要变红，且失败方法吻合;看 `rc=`。
  3. **安全**:只在 b28fix 部署并核对制品之后，才可跑 `percentile_cont(pi() / 2)` 这一条(应在 FE 报 VALUE_OUT_OF_RANGE);不要跑其他非字面量百分比写法，原生方言一律不跑。
  4. 回放子集结果另存 `b28/replay/`,一致条数不得低于 b27fix 基线(3.5 1040、4.2 1205),下降就贴差异 STOP。
  5. harness:`--only known_diffs,b28_replay_defects`,3.5、4.2 × ansi 关/开。`nz_nan_mul_zero` 是已知差异(Spark NaN、SR 0.0),用 `--update-allowlist` 补，diff 只应新增该探针的行，reason 写:`NaN * 0 and inf * 0 are 0.0 in StarRocks (the native multiplication returns 0 for a zero operand), NaN in Spark: accepted, documented in Known differences (release milestone, audit-b25.md section 6)`;`b28_replay_defects` 应全部一致，不加 allowlist。补完各再跑一次应全 PASS。
  6. 拆分：按 audit-b28 第 6 节，但提交 1、2 拆不开就合并为一个(不能用 `git add -p`);另加一个提交 `[Doc] Spark dialect: known differences and the Chinese page`:docs/en、docs/zh 两个文件与 `probes/known_diffs.sql`、allowlist.csv。全部用显式路径 `git add`。
- 停在拆分提交前，等我审查。
