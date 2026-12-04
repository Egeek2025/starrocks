# 第 5a 批审查 r2(需求负责人,2026-11-17 04:40)

结论:**通过**。5a 收在 `86116f0b415`(在 `spark-p2-b34-done`/`cfdbe59aff5` 之后共 9 个提交)。

## 整改 r1(R1-1)核对
- 提交 `86116f0b415 [BugFix] Keep the raising Spark conjuncts out of the storage predicate pushdown`:原生文件 `olap_scan_prepare.cpp` 只加 4 行(include、注释、构造、`restore()`),判断在 `spark_dialect_hooks.h`。
- 证据(progress 03:18–04:14):
  - 新 UT 13/13;§2.5 过滤器 441;`FileReaderTest` 90/90;
  - 撤改 4 项按交付 §3.2 失败;no_hook(等于修复前)时 ANSI 6 红、LEGACY 对照 6 绿;
  - 每项撤改后源码逐字节回到快照;
  - harness 四组本机 954 探针 PASS。
- 我在本机重部署后的 SR 上复测(Spark 方言 ANSI,`zz_tmp.r5a`):
  - `a <> 0 and 10 div a > 1` 得 2、3;`a = 0 or 10 div a > 1` 得 1、2、3;`a = 0 and 10 div a > 1` 报 `DIVIDE_BY_ZERO`;`count(*)` 形式同样报错;
  - `spark_t3_perf.big` 上 `a <> 0 and 10 div a > 1` 计数 500;
  - 字典探针 `s <> 'abc' and cast(s as int) > 1` 报 `CAST_INVALID_INPUT`。
  - 上面的期望值与 Spark 3.5.2(JDK17)、4.2.0(JDK21)实测一致。
  - 原生方言下同一条 `count(*)` 得 2,`1/0` 得 NULL。
- 实施者提到 group_concat 形式返回空集:那条 SQL 在 Spark 方言下分析就失败(`group_concat should have output expressions before [ORDER BY]`),不能说明问题;不另立缺陷。

## 环境事故(告知人)
- 11-16 09:50 起,本机 BE 的 `be.conf` 丢了 `storage_root_path`,改用 `output/be/storage`。期间 FE 把读不到的旧 tablet 副本回收了,`/tmp/sr41-be-storage` 只剩 58 个 tablet。
- `spark_t3_perf.big`/`.t` 还在,可以读;`sparkdb.t`、`benchdb.bench` 等旧表的元数据还在,但没有数据。
- 4.04 起 `storage_root_path` 已写回,写在 `deploy-local-be.sh` 里。
- 旧表是否重建或删除,由人决定;5b 用到的表由用例自己建。

## 遗留,转 5b
1. **R6(review-b3-r1-independent)确认是真实缺陷**:
   - 复现:ANSI 会话建 `create view zz_tmp.v5b2 as select id, case when a <> 0 then 10 div a + 1 end c1, case when a <> 0 then 10 div a + 1 else 0 end c2 from zz_tmp.r5a`。
   - ANSI 会话查询得 (1,NULL,0)(2,3,3)(3,6,6)(4,NULL,0),与 Spark 两版一致。
   - 但在 LEGACY 会话或原生方言下查询报 `DIVIDE_BY_ZERO`。原因是 `ScalarOperatorsReuse.allowThrowException` 按会话判断(`SparkRaisingFunctions.skipConditionalReuse`)。
   - 同一查询做成物化视图,在 LEGACY 会话里刷新结果正确(刷新走的是另一条路径)。
2. **`typeof` 丢类型**:Spark 方言 LEGACY 下 `typeof(cast('abc' as int))` 得 `void`,Spark 两版都得 `int`;视图列也一样。在 5b 定位。
3. 已知边界(写进 docs/en):
   - NULL 守卫;
   - 尾部合取项可能吞掉报错(规则 4);
   - `ansi:gsum` 约 1.10;
   - `TABLE(generate_series)` 会降级;
   - 溢出报错的文本没有 `try_*` 提示;
   - 外表的单个报错项可能对读不到的值报错(R1-1 交付 §5,尚未核实);
   - 第 3 批"内表短路"结论依赖数据,r1 之后才与数据无关。
4. phase2-later:
   - 删除 `visitedNodes`;
   - Hive 分区列上的报错项;
   - DeltaLake 的 EXPLAIN;
   - `spark_split_part` 注释与代码不一致;
   - 简单 CASE 急切路径的行数;
   - Join 的 other conjuncts 和 MV 维护计划;
   - 默认 EXPLAIN 等级;
   - decimal precision;
   - `sequence` 步长为 0。
