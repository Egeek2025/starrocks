# 准确性方案 B:TPC-DS SF1 官方答案集比对(2026-11-20,需求负责人)

**结论：三种模式(原生、Spark LEGACY 3.5、Spark ANSI 4.2)对 TPC-DS 官方答案集都是 DIFF 0、ERR 0。**
Spark 两种模式和原生在全部 99 条查询上的结论相同。唯一的区别是 q58:原生的 decimal 除法中间结果被截断，只在规范容差内相等;Spark 两种模式逐值一致。

- 集群:hpdev 上已部署的 port41(g1fix:fe-core `9ea863b540734650`、BE `97d7043306eb9a2e`),和 run5 是同一套制品。
- 运行时间：三种模式各约 17–18 秒(SF1)。
- 逐查询结果见 `report.md`(从 hpdev `/usr/local/devstack/tpcds-ab/planb/report.md` 复制)。

## 结果

| 模式 | same | same-set | spec-tol | DIFF | ERR |
|---|---|---|---|---|---|
| native | 94 | 2 | 3 | **0** | **0** |
| legacy(3.5,非 ANSI) | 95 | 2 | 2 | **0** | **0** |
| ansi(4.2) | 95 | 2 | 2 | **0** | **0** |

类别说明:

- **same**:逐行逐值一致，顺序也一致。
- **same-set**:值一致，只是顺序不同(q34、q79,都是排序键相同的行)。规范 7.3.4.1 允许这种顺序差异。
- **spec-tol**:严格档不相等，但在规范 7.5.3 的精度要求内相等。7.5.3 的要求是:
  - 比率、AVG:按 0.01 取整后差不超过 1%;
  - SUM 金额：差不超过 100;
  - COUNT 和单值：必须相等。

只在规范容差内相等的三条查询:

| 查询 | 模式 | 差在哪里 |
|---|---|---|
| q18 | 三种都是 | 只有总计行(ROLLUP 的全 NULL 行)不同。7 个 avg 最多差 0.5%(agg5:-240.16 对 -238.90);其余 99 行逐值一致。**已查明(2026-11-20):答案集的问题，不是 StarRocks 的问题。** 答案集的总计行不是对全部 1318 行求 AVG,而是把 1317 个最细分组(i_item_id, ca_country, ca_state, ca_county)各自的 AVG 再做一次不加权平均。按这个口径，在集群上重算 7 列，到 6 位小数都与答案逐位相同。我们按 SQL 标准对全部行重新聚合，用 python 直接读 dsdgen 的原始 dat 文件也算出同样的值。数据与 dsdgen v1.4.0 和 2.13 的输出逐字节相同 |
| q39 | 三种都是 | cov = stddev_samp/mean 是 double 运算，有 39 行在第 10 位有效数字上不同(如 1.2717809002 对 1.2717809018) |
| q58 | 仅 native | 原生 decimal 除法的中间结果被截断(11.149957000000,精确值是 11.1499568413…);Spark 两种模式和答案逐值一致 |

另外拿 Spark 两种模式的输出直接和原生逐值比，99 条里只有 q58 有差别，就是上表这一项。

## 方法(都是 `planb/` 下的脚本，在 hpdev 的 `/usr/local/devstack/tpcds-ab/planb/bin` 运行)

1. **数据**(`01-data.sh`):
   - 用 kit 2.13 的 dsdgen 生成 SF1,只建 `tpcds_sf1` 一个库(不碰 SF100)。
   - 24 张表的行数都等于 TPC 规范值(`expected-rows-sf1.tsv`),导入后跑了 analyze full。
2. **查询**(`02-queries.py`、`qualspec.py`):
   - 用 kit 2.13 自带的 query_templates,代入规范 2.13 附录 B 列出的资格认证参数，按规范 7.3.3 第 2 步生成，答案集就是按这些参数生成的。
   - 规范没列的参数，只在模板里只有一个可能值时取用，否则脚本停下报错;这次 99 条全部代入。
   - 对文本只做 `REWRITES.tsv` 里的三类改写，都不改语义:
     - `+ N days` → `+ interval N day`;
     - 给没有别名的派生表补别名;
     - q30 的列名对齐。
3. **执行**(`03-run.py`):
   - 每条语句单独执行，三种模式的会话设置和 TPC-DS 套件相同。
   - 原生模式另加 `PIPES_AS_CONCAT`:官方模板用 `||` 拼接字符串(q05、q66、q80、q84),原生默认把 `||` 当 OR。规范 4.2.3.4 允许改用厂商自己的拼接写法，这里只在会话里设置。
4. **比对**(`ans.py`、`04-compare.py`):
   - 解析规则和比对规则写在 `ans.py` 头部。
   - 有 33 条单元测试(`test_ans.py`、`test_qual.py`),样本都是 `samples/` 下真实的答案文件、规范原文和模板。

## 过程中排除的两种查询来源(实测)

- **`dsqgen -QUALIFY Y`**:没有代入资格认证参数。q96 生成的是 t_hour = 8,规范要求是 20。
- **spark-sql-perf 的 tpcds_2_4**(run1–run5 用的文本)和官方模板不一致:
  - q34、q73 把 `'Unknown'` 写成了 `'unknown'`,行数少一半多;
  - q58 把 `/((a+b+c)/3)` 写成了 `/(a+b+c)/3`,结果是答案的 1/9;
  - q84 用 `+` 代替 `||`,所以 ANSI 模式报 DATATYPE_MISMATCH。
  - 这些不影响 run1–run5 的结论：那里比的是同一份文本在原生与 Spark 模式之间、以及和真 Spark 之间的结果。但这套文本不能用来对官方答案集。用它跑出的结果留在 hpdev 的 `out-sparksqlperf/` 和 `report-sparksqlperf.md`。

## 答案集格式上的处理(都有真样本测试)

答案集来自多个数据库，格式不统一，比对器按下面的方式处理:

- 段尾标记:Oracle 的 "N rows selected."、DB2 的 "N record(s) selected."、SQL Server 的 "(N rows affected)"。
- 跳过的杂行:psql 的 "INSERT 0 n"、Oracle 的 "Warning: ..." 和 SQL*Plus 横幅。
- NULL 的四种写法：文本 `NULL`、SQL*Plus 的 `%`、DB2 的 `-`、`[NULL]`。规范 7.5.2 的注释承认答案集的 NULL 写法不统一。
- 数字：没有前导 0 的写法(`.84`)。
- 答案的小数位比我们多时，按答案的精度比;我们的 scale ≥ 6(Spark avg 和除法的结果 scale)但比答案粗时，两边各让半个单位。
- 被 Oracle 折成两行的定宽行(17.ans)会接回去。
- 重复出现、但没有横线行的表头(39.ans 第二段)会跳过。
- CHAR 定长补空格后再拼接的字符串(84.ans 的 `Carter   , Rodney`):切词时逗号单独成一个词。规范 7.5.2 f 允许前后有空白。

## 未做

- 方案 C 按人的决定另立项。
- 本方案只覆盖 SF1 单节点;多节点验证环境仍在等人安排。
