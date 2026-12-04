# 第 11 批审查 r1(需求负责人，2026-11-21 16:10):通过

- 提交:`292ec99a2fa` [Feature](17 个文件，+1618/−15)、`0dc9fc8bdf5` [Doc](只改 docs/en)。未 push。
- 集群:j1fix2(fe-core `acfcac0ace949de9`,BE `5cea415e01ec93b0` 与 i1fix 相同)。

## 1 门禁(对照原始日志)

| 项 | 结果 | 核对方式 |
|---|---|---|
| 先红 | J1–J10 逐项各撤一次，全部 RED,每轮 `Tests run: 11` | 实施者日志 `/tmp/b11-reverts3.log` 中有 10 条 RED |
| fe-ut | 9 个类,162/0 | 实施者日志 |
| wide | 5878 条，0 失败，跳过 5 条 | hpdev `fe-ut-j1-wide2.log`,我亲自查看 |
| checkstyle | 0 条违规 | progress |
| 部署 | sha 与 PROC 时间都在部署之后 | progress、`status` |
| test/sql | b11、b9×2、scan_pushdown、split_part、view_freeze,共 6 个全部 OK | progress;b11 的 R 已按集群实测逐条比对过(131 条，见 N19) |
| harness | 四组全部 PASS(954 条探针,schema 检查 0 fail) | progress |

## 2 diff 检查

- 原生文件 6 处，每处只有一行钩子并附理由注释:QueryAnalyzer、MetaUtils、DeleteAnalyzer、UpdateAnalyzer、DDLStmtExecutor、StmtExecutor。逻辑都在 Spark 包里，符合 5a 的规定。
- 两个提交都没有带进 docs/zh、docs/ja、`BE/` 或别人的 handbook 文件。

## 3 集群抽测(j1fix2,pymysql,两条连接)

3.5 和 4.2 两种版本的结果逐条相同:

| 场景 | 结果 | 期望(依据) |
|---|---|---|
| 永久表 p=100,同名临时表 p=1,查 `p` | 1 | 先找临时表(D1171) |
| 查 `rv11.p` | 100 | 带库名时取永久表(D1171) |
| 查视图 v(定义是 `select k from p`) | 100 | 视图展开不解析到临时表(Q6,人定"永不解析到临时表") |
| 临时表 p 与视图 v 做 join | 1 行 | 同一条语句里，直接引用解析到临时表，视图展开取永久表 |
| 临时表上执行 DELETE、UPDATE | 报错 | D1167、D1168 |
| 自引用的 `create or replace temp table p as ... from p` | 删表之前就报错，之后 p 仍为 1 | Q4、Q10a;旧数据不丢 |
| 非自引用的 REPLACE CTAS | 101 | 正确 |
| `USING parquet` CTAS | 报错 | D1166 |
| DROP 之后再查 `p` | 100(回到永久表) | 正确 |
| 第二条连接建同名临时表 | 只能看到自己的空表 | 会话隔离 |
| 原生方言:临时表 p=7,查 `p`、`rv11.p` 和视图 v | 都返回 7 | 原生规则不变(Q6b) |

- 真 Spark 对照：开源版 Spark 3.5 和 4.2 都不支持临时表(research/temp-table-dbr.md 中有实测),所以期望值按 D1172 以 Databricks 文档为准。其他 Spark 语义的回归已由四组 harness 覆盖。
- 抽测结束后,`default_replication_num` 已恢复成 3,探测库已删除。

## 4 过程问题(已在本批内闭环)

- 审计交付里有三处缺陷，都在先红或 test/sql 阶段被拦下:
  1. 测试类的 short/int 编译错误(N10);
  2. 测试的副本数环境问题(N13);
  3. **自引用 REPLACE 会静默丢数据**。审计报告写的是"会报错",但实测结果是得到空表。我在集群上复现后让审计修复(N14、N15),这是本批最重要的一处拦截。
- 教训：审计里"这样会报错、不会写错数据"一类推断，要先在集群上实测，再写进已知差异。
- hpdev 被 Alluxio 占用约 3 小时。人定的是等它跑完，没有改忙检查。

## 5 结论

**通过**。审计材料(`toggle-fixes-j.py`、`cycle.sh`、`audit-b11.md`)按惯例留在 `drafts-p2/`,不提交。
