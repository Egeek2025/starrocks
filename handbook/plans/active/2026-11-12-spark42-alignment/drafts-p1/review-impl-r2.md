# 一期实施审查(第 2 轮,2026-11-12,需求负责人)

审查对象:07b0d41c 的完成汇报,分支 `feature/spark-sql-dialect-4.1`,HEAD `daeb7ae471c`(在 `c5197cf0f02` 之上 6 个提交,未 push)。证据取自该会话记录、提交内容,以及审查时在已部署的 SR(FE 进程 20:41:44 启动)和 Spark 4.2.0 上的实测。

## 1. 结论

**基本完成,还差 3 处小缺陷和 1 个误提交的文件,修完即可交付**。第 1 轮 §5 的 8 步都做了,证据可靠。下面 §3 的 3 个缺陷都是 4.2 下的静默错值或错误报错,改动量小,但需要重编 FE 并重新部署一次。

## 2. 已核实

| 项 | 结果 |
|---|---|
| 提交拆分 | 工具 / BE / FE 快照与变量 / FE 映射 / FE 解析器 / 文档,共 6 个;`docs/zh`、`docs/ja`、`handbook/` 均未进入提交;未 push |
| BE 撤改证明 | 记录里有原始输出:回退 `null_on_overflow` 后 `SparkDateFunctionsTest` 2 条失败(期望 NULL,实际是回绕后的值);回退 `legacy_truncate` 后 `SparkSplitTest` 3 条失败(期望 `['abcd']`,实际 `['a']`)。之后两处都已恢复 |
| 部署 | FE 新 jar 20:41 部署,进程启动更晚。BE 制品 16:23、进程 16:29,之后 BE 源码只做过撤改与恢复,运行中的 BE 与提交一致 |
| V10 主路径 | 4.2:`'a''b'`→`a'b`/3,`'a' 'b'`→`ab`,`"a""b"`→`a"b`,`''''`→`'`,`'a''b''c'`→`a'b'c`,`'a'"b"`→`ab`,`date_format(…,'yyyy''T''HH')`→`2024T13`;3.5 仍是 `ab`/2。都与 Spark 实测一致 |
| to_char(列) | 4.2 下 DATE、TIMESTAMP 列和 `cast(… as date)` 都有值;binary 列的 `hex`/`base64` 正确;非法格式报错;3.5 仍拒绝 |
| NaN 探针 | 已改用 `sqrt(-1)` 和 `size(...)`,原来的 3 条 allowlist 已删除 |
| 4.2 allowlist(311 条) | 按 3.5 同名条目逐条比对:105 条两侧值完全相同;162 条两侧 Spark 都是报错(只是错误文本不同);36 条有值差异;8 条是新增。值差异和新增的 44 条我都看过,均属于范围外或已知局限(如 version、NATURAL JOIN、拒绝清单、CORRECTED 模式、`session_user` 的登录名、`date ± NULL`、`|>`、`EXCEPT`),理由成立 |
| docs/en | 覆盖了版本开关、4.2 须显式关 ANSI,以及各项差异 |

## 3. 问题

### 3.1 V10:4.2 下 `\'` 转义的引号被误合并(静默错值)

| SQL | Spark 4.2.0 | SR(4.2) |
|---|---|---|
| `select 'a\'\'b', length('a\'\'b')` | `a''b`, 4 | `a'b`, 3 |

原因:`SparkParserUtils.stringTokenValue` 在**反转义之后**,把整个字符串里的 `''` 替换成 `'`,于是 `\'\'` 反转义得到的两个引号也被合并了。应当只在 `mergeContiguousStringLiterals` 合并的接缝处插入一个引号:例如合并时记下各段,对每段分别求值,再用单个引号连接;或者在反转义之前、只对原文里两个相邻的引号字符做替换,同时保证不吃掉 `\'` 后面的引号。补测试:`'a\'\'b'`、`'a\\''b'`(Spark 4.2 实测期望先跑出来再写)、`"a\"\"b"`。

### 3.2 to_char:4.2 下对**字面量**输入仍报 "in Spark 3.5"

`select to_char(date'2026-01-02','yyyy/MM/dd')` 在 4.2 下报 `to_char does not accept a DATE or TIMESTAMP input in Spark 3.5`,`to_char(x'4142','hex')` 同样报错;Spark 4.2 分别返回 `2026/01/02`、`4142`。原因:`SparkNumberFormatFunctions.toChar` 在解析期已经知道字面量的类型,不看版本就直接拒绝。只有类型未知(列、CAST)时才会走到分析期的 `rewriteToChar`。修法:解析期的这两个拒绝分支只在 `!SparkSemantics.current().isV42()` 时生效,4.2 下保留调用,交给分析期改写。FE 单测补字面量用例,探针补一条 4.2 的 `to_char(date'…')` 和 `to_char(x'…', …)`。

### 3.3 to_char(binary, 'utf-8') 返回十六进制(静默错值)

| SQL | Spark 4.2.0 | SR(4.2) |
|---|---|---|
| `to_char(b, 'utf-8')`,b = `x'4142'` | `AB` | `4142` |

原因:SR 的 `from_binary` 只认 `'utf8'`,`'utf-8'` 不认识,就按默认的 hex 输出(`from_binary(x'4142','utf8')`=`AB`,`'utf-8'`=`4142`,已实测)。改写时把第二个参数换成常量 `'utf8'`。格式参数按 Spark 规则不区分大小写,测试同时覆盖 `'UTF-8'`。

### 3.4 误提交的临时文件

`af917e078d3` 里带进了 `tools/spark-compat/diff/probes_adhoc/x.sql`(6 条 `to_date` 的临时查询,和本期无关,`run.py`、README 都没有引用它)。从该提交中去掉。

### 3.5 小问题(顺手改,不阻塞)

- docs/en 里写了 "recorded in `research/evidence-p1/expected.md` of the plan directory"。handbook 不随文档发布,删掉这句。
- docs/en 的小标题 "User names without parentheses" 实际还包括 `current_date` 等,改成 "Names without parentheses" 之类。
- 4.2 allowlist 理由末尾统一加了 "(the Spark 4.2 result text differs from 3.5)",但其中不少条目 Spark 两版的值完全相同,只是 SR 侧的报错文本变了。改成只在 Spark 侧确实不同时才加,或者换个说法。
- 提交说明没有按 IMPLEMENT-PROMPT 的要求引用 `$PLAN`。下次改写这几个提交时补上。

## 4. 完成还差

1. 修 §3.1–§3.3,测试先红后绿,贴出输出;Spark 4.2 的期望值先实测再写(`/opt/cluster/spark/oss-4.2.0`,JDK 21)。
2. 去掉 §3.4 的文件,顺手改 §3.5。
3. 重编 FE(只动了 FE),重新部署前告知人;部署后核对制品与进程启动时间,跑 3.5 和 4.2 全量,两版都 PASS。
4. 用 `git commit --fixup` 加 `rebase --autosquash` 并入对应的提交(工具 / FE 映射 / FE 解析器 / 文档),不 push。完成后按 IMPLEMENT-PROMPT 的"完成汇报"回报,只写增量。
