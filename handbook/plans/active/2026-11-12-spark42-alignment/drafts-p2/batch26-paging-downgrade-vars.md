# 第 26 批施工说明：分页准确性、不降级的端到端测试、参数文档

需求负责人 2026-12-17 写。人原话:"验证limit offset实现分页是否准确，spark方言不自动降级为原生方言的测试是否已经有了，
port41方言对齐以来增加的所有参数设置使用也补充到文档，日文文档不更新。"

发布里程碑的全量门禁顺延为第 27 批。

## 1 分页准确性(LIMIT / OFFSET)

现状：有 FE 计划层测试 `SparkOffsetTest`、`SparkParserTest` 第 118 行，没有对数据结果的端到端测试，harness 也没有分页探针。

1. 在集群(当前部署 b24fix2)与本机 Spark 3.5.2/4.2.0 上实测对比，覆盖:
   - `ORDER BY` 全序键下 `LIMIT n OFFSET m`:m=0、m 在中间、m 恰好等于行数、m 超过行数、`LIMIT 0`、只有 `OFFSET`(Spark 3.4+);
   - 逐页取完再拼接，必须等于不分页的完整有序结果(无重复、无遗漏),包括跨多个 tablet/bucket、多 BE 实例并行排序的数据量
     (行数要大到触发多段归并与 exchange,例如数万行、多桶);
   - 排序键有重复值时：只在全序键上断言结果，非全序只断言行数;
   - `NULLS FIRST/LAST`、`DESC`;子查询里的 OFFSET、OFFSET 后再 JOIN、UNION ALL、GROUP BY/DISTINCT、窗口函数之后的分页;
   - 大 OFFSET(接近总行数)与 `LIMIT` 很大时的结果;
   - Spark 不接受的写法(`LIMIT m, n`、`OFFSET m LIMIT n` 等)在 Spark 方言下必须报 Spark 的语法错，不能静默按原生执行。
2. 发现不准确就定性(FE 计划或 BE 执行),给修法;本批先报需求负责人，不擅自改原生代码。
3. 固化：test/sql 新用例 `test_spark_b26_paging`(建多桶表，数据量足以多段归并)与 harness 探针 `b26_paging.sql`
   (只放结果确定的查询)。

## 2 不降级的端到端测试

现状：有 FE 单测 `SparkDowngradeTest`(8)、`SparkDowngradeScopeTest`(26)、`SparkDowngradeScopeCompletenessTest`(2),
对应提交 `9233e60b2cb`、`20ffdcb772c`;test/sql 里没有端到端用例。

1. 核对 FE 单测覆盖的场景，列出缺口(对照 onedata 仓库 `.scratch/sr-dialect-downgrade/README.md` 的复现:`limit 0,100`、
   `/*+ SET_VAR(...) */` 提示、`'a'||'b'`、`length('中文')`、数组下标等)。
2. 新增 test/sql `test_spark_b26_no_downgrade`:在默认 `enable_dialect_downgrade=true` 下，Spark 解析不了的查询、写入、
   CTAS、视图、EXPLAIN 报 Spark 的错误;管理语句(SET 系统变量为字面量、SHOW 等)仍可执行;`/*+ SET_VAR */` 提示的处理按现状
   实测后写期望。FE 单测缺口一并补。

## 3 参数文档

列出 port41 方言对齐以来(一期基线 `3e81995c7c7` 之前的 Spark 方言改动也算，从 Spark 方言首次引入起)新增或改变语义的全部
会话变量与配置项(`SessionVariable`、`Config`、BE 配置等，含 `spark_*`、`sql_dialect` 取值、`enable_dialect_downgrade`
在 Spark 方言下的新语义、`spark_allow_auto_generated_alias_for_view` 等):名称、默认值、取值、作用、何时需要改、示例。
写进 `docs/en/sql-reference/Spark_sql_dialect.md` 与 `docs/zh/sql-reference/Spark_sql_dialect.md`(新增一节"会话变量与配置";
中文同时把与英文不一致的已有段落标注出来，只报不改)。**日文文档不更新。**

## 4 交接前先实测预期(README「减少返工」)

Spark 侧本机实测(命令加 timeout,两版串行，加 driver.host/bindAddress=127.0.0.1);SR 现状集群实测，临时库用完删;
依赖新代码的标"未实测";不用 run.py。

## 5 约束与产出

不编译、不提交、不碰 hpdev;集群只读(临时库除外)。产出 `audit-b26.md`:实测结论、缺口、改动明细、实施者清单(构建名 b26fix;
若本批无 FE/BE 代码改动则只跑 fe-ut 与 test/sql、harness,不构建)、拆分提交建议。报告与回报一律用中文。

## 6 需求负责人处理审计回报(2026-12-17)

- 分页结果准确(6 万行 16 桶逐页拼接 218 组全过，边界与子查询 28 条与 Spark 两版一致)。偏差在 LIMIT/OFFSET 取值检查(负数、超 INT、和溢出、非 INT 字面量),Spark 方言专属，已修(Y1、Y2)。
- `spark_unsupported_behavior` 无代码读取：先保留，文档写明不起作用，发布里程碑之后再定删留。
- `OFFSET 2 + 3` 常量表达式：报错对报错，不做。
- 中文文档与英文的落差：并入发布里程碑第 5 条(中文补齐),日文按人定不更新。
