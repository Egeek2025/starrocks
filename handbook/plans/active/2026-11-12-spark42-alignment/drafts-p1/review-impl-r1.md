# 一期实施审查(第 1 轮,2026-11-12,需求负责人)

审查对象:07b0d41c 在 `sr-worktrees/port41`(`feature/spark-sql-dialect-4.1`,HEAD `c5197cf0f02`)上的实施。工作区 71 个文件已暂存、21 个有暂存后改动,**尚无提交**。证据取自该会话记录、`tools/spark-compat/diff/results*`、容器日志,以及审查时在已部署的 SR 上补测。

## 1. 结论

**没有完成**。构建、单测、对拍、部署、3.5 全量 harness 都已做完且证据可靠。4.2 harness 卡在 3 个"需改语义"项,实施者按约停下来提问,正确。docs/en 和拆分提交都还没做。

## 2. 已核实属实

| 项 | 证据 |
|---|---|
| 补丁应用与 2 处冲突 | 与在 `c5197cf0f02` 上 `git apply --3way` 后的参考结果逐文件比对:只差下面 §3 列的改动,冲突处理符合 README |
| FE 构建、checkstyle | `build.sh --fe` 成功,修了 6 处风格问题 |
| FE 测试 | `mvn -pl fe-core -am -Dtest='com.starrocks.connector.parser.spark.*Test'`:**412/412**,`BUILD SUCCESS`(`/tmp/p1-fe-full3.log`) |
| BE 构建与 gtest | `build.sh --be` 成功;gtest 子集首轮 16/20,修 4 处后 **20/20**(`/tmp/p1-be-ut3.log`) |
| 宿主机对拍 | 13/13 OK |
| 权限 | 用容器、部署共享 SR 前,都用 AskUserQuestion 问过人,得到许可 |
| 部署核对 | FE/BE 进程启动时间晚于新制品;`build.sh` 覆盖了集群配置,`meta_dir`、`storage_root_path`、`http_port` 已恢复 |
| 3.5 harness | 753 探针 PASS;新增 18 条 allowlist(9 探针 × 2 policy),都对应 spec §7.5 的已知局限 |
| 实机抽查(审查时) | 3.5:`collect_set(NaN,NaN,0.0,-0.0)` 为 `[nan,nan,0]`,±0 为 `[-0]`;4.2:`[nan,0]`、`[0]`、时间戳转 int 为 NULL、`split('abcd','',2)` 为 `["a","bcd"]`、`5<<1`=10、`shiftrightunsigned(-8,1)`=2147483644、`date-7`=2026-11-05、`session_user`=current_user,全部与 expected.md 一致 |

## 3. 实施者对草稿的改动(逐条审过,均可接受)

- BE:`Buffer<bool>` 改为 `Buffer<uint8_t>`。`std::vector<bool>` 特化没有 `data()`,是草稿的编译错误。
- `timestamp_to_integral` 的行数改为按输入列计算。修正正确:原写法常量输入只出 1 行。
- `spark_split`:非空正则对空字符串返回 `['']`,与 Spark `split('', ',')` 一致。
- 测试修正:`create_test_context(std::move(...))`;`debug_item` 断言改为 `CONST:` 前缀;`collect_set` 合并路径的期望顺序由 `{0,NaN}` 改为 `{NaN,0}`。Spark 不保证 collect_set 的输出顺序,可以接受。
- FE:只调了 import 顺序和大括号空格。
- harness:修 3 个既有缺陷(`at line N` 归一化、`eof` 误判为连接错误、无前缀 jsonl);SR 预置补 `spark_ansi_enabled=false` 与 `spark_time_parser_policy='LEGACY'`,和 Spark 侧口径一致。
- 探针:去掉 `typeof`(SR Spark 方言不支持,见下面 §4.3);`v42_gs_10` 加了 ORDER BY。

## 4. 问题

### 4.1 `dt_date_format_quoted` 的根因判断错了:真正的差异是 4.2 改了字符串字面量里 `''` 的含义(新的 V 类差异,静默错值)

实施者把这条归为"4.2 date_format 支持引号字面量"。审查时实测,原因不在 date_format:

| SQL | Spark 3.5.2 | Spark 4.2.0 | SR(spark_version=4.2) |
|---|---|---|---|
| `select 'a''b', length('a''b'), 'a' 'b'` | `ab`、2、`ab`(两个相邻字面量拼接) | `a'b`、3、`ab`(`''` 是转义的单引号) | `ab`、2、`ab` |
| `date_format(ts, 'yyyy''T''HH')` | Illegal pattern character 'T'(格式串是 `yyyyTHH`) | `2024T13`(格式串是 `yyyy'T'HH`) | 报错 |

来源:SPARK-52545 "Standardize double-quote escaping to follow SQL specification"(Spark 提交 `c5ed408ee3c`);v4.2.0 `SqlBaseLexer.g4` 第 592–593 行,`STRING_LITERAL` 多了 `('\'' '\'')` 分支。双引号字符串里的 `""` 也同样变了,细节以该提交为准。

影响:只要字符串里写了 `''`(例如 `'it''s'`),4.2 下 SR 就静默得到不同的值。**必须在一期修**。做法:按 SparkSemantics 版本在 lexer 里区分。参照 FE-B 的 `isShiftRightOperator` 写法,给 lexer 加版本成员;或者在 `SparkParser` 分词后、按版本把相邻的 `STRING_LITERAL` 拆开或合并。另外 `SparkParserUtils` 里去引号、反转义的地方也要跟着改。expected.md 补 V10。

### 4.2 另外两个"需改语义"项的建议

- **`to_char(DATE/TIMESTAMP, fmt)`(4.2 有值)**:建议一期实现。3.5 报错,4.2 有值,属于"超集",做了也不影响 3.5。映射到现有的 `spark_date_format`,方案见 `../../2026-11-09-spark-function-alignment-research/to-char-date-format-alignment.md` §2。`to_char(binary, 'hex'|'base64'|'utf-8')`(4.2 有值)也一起做,分别映射到 `hex`、`base64`、CAST;做不了的话,报错文本至少不能再写 "in Spark 3.5"。
- **`date ± NULL`(未定型 NULL 字面量)**:建议登记为已知差异,不实现。4.2 下 Spark 返回 NULL,类型是 TIMESTAMP 或 interval;SR 一个报 "interval not supported"、一个按日期 NULL。只有直接写裸 `NULL` 字面量才会遇到,实用价值低。在 allowlist 和 docs/en 里写明即可。

### 4.3 探针覆盖缺口

- **V9b(collect_set 的 NaN)在 SR 侧没有被验证**。`v42_collect_set_nan_*`、`v42_collect_set_grouped` 用 `cast('NaN' as double)` 构造 NaN,SR 的 CAST 结果是 NULL(既有缺口),所以 3.5 和 4.2 都只能进 allowlist,实际什么也没测到。改用 `sqrt(-1)` 构造 NaN:Spark 两版都是 NaN,SR Spark 方言也保留 NaN,审查时已实测。改完后这三条应能去掉 allowlist,4.2 下应 PASS。注意 3.5 的 `sort_array` 对 NaN 的排序与 Spark 不同:SR `[nan,nan,0]`,Spark `[0.0,NaN,NaN]`。不要用 sort_array,改用 `size()` 加 `array_contains`,或者用 `size(array_distinct(...))` 断言。
- **结果类型没有端到端验证**。去掉 `typeof` 后,移位与 `::` 的结果类型只剩 FE 单测在测。可以接受,但要在汇报里写明;二期 T0 补 `typeof` 后,再恢复这些探针。

### 4.4 4.2 已知局限要一条条核对再登记

4.2 LEGACY 共 75 条失败,其中 55 条在 3.5 的 allowlist 里有同名探针。不能整组复制 3.5 的条目。按我核对的结果,两种 policy 合计有 172 条的 Spark 侧结果与 3.5 不同,大多只是错误文本变了,但也有 `doc_version`、`natural_join`、`collect_set` 这类真正的值差异。登记规则:
1. Spark 侧结果与 3.5 完全相同,SR 侧也相同的,才可以直接按 4.2 实测值登记。
2. 其余每条都看一眼 Spark 4.2 的值,确认属于 spec §6/§7.5 的范围外项或已知局限。说不清的列出来报给需求负责人。

### 4.5 证据缺口(轻微)

- FE 的"先红"用的是 HEAD 引擎上的 SQL 实测,不是"新测试在 HEAD 上跑红"。BE 写的是"用撤改证明补足",但记录里没有找到撤改的输出。补一组即可:回退 `null_on_overflow`、`legacy_truncate` 两处,各跑一次 gtest,贴出失败输出。

## 5. 完成还差

1. 修 §4.1,补 V10 的测试与探针。
2. 实现 to_char 的日期和二进制输入(§4.2)。
3. 按 §4.3 改 NaN 探针;按 §4.4 登记 4.2 条目,`date ± NULL` 登记为已知差异。
4. 重编并重新部署(人已给过部署许可,但这次重部署仍应告知人),跑 3.5 与 4.2 全量,两版都 PASS。
5. 补 §4.5 的撤改证明。
6. 写 docs/en。
7. 按 工具 / BE / FE 快照与会话变量 / FE 映射 / FE 解析器 / 文档 拆分提交,不 push。
8. 按 IMPLEMENT-PROMPT 的"完成汇报"回报。
