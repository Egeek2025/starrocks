# 二期(Spark 4.2 对齐·ANSI)验收清单

需求负责人 2026-11-18 整理。每项给出：看什么、怎么查、期望结果。命令在 dev03 上执行;`M` 指本机 SR:

```bash
M="mysql -h127.0.0.1 -P9030 -uroot -N"
```

## A 提交与范围
- [ ] **A1 提交清单**:`git -C /home/app/workspaces/starrocks/sr-worktrees/port41 log --oneline 19dcb0cfb24..HEAD | head -20`。5b 最上面 5 个提交依次是 `0d00fd86370` [Doc]、`2493a91284a` [UT]、`7dbcb3949c0`、`28bd20ac4f9`、`1dcb6ad6f92` [BugFix];再往下是 5a 的 `86116f0b415`、`1a7470c1fb9`、`d5ca6741aeb`。
- [ ] **A2 没有 push**:`git -C .../port41 status -sb | head -1`,应该显示本地领先远端，或者没有上游。
- [ ] **A3 提交里没夹带不该提交的文件**:`git -C .../port41 diff --stat 86116f0b415..HEAD | tail -3`。不应出现 docs/zh、docs/ja、`BE/`、`partitioned_db/` 和 handbook 下的文件。
- [ ] **A4 原生文件改动很小**:`git -C .../port41 diff --stat 86116f0b415..HEAD -- fe/fe-core/src/main/java/com/starrocks/catalog/FunctionSet.java fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rule/tree/exprreuse/ScalarOperatorsReuse.java`。应该是 FunctionSet +2、ScalarOperatorsReuse 约 9 行。

## B 功能(在已部署的 SR 上抽测;期望值已在 Spark 3.5.2 和 4.2.0 上实测过)
先建测试表:
```bash
$M -e "create database if not exists acc; use acc; drop table if exists r5a; create table r5a(id int, a int, s string) duplicate key(id) distributed by hash(id) buckets 1 properties('replication_num'='1'); insert into r5a values (1,0,'x'),(2,5,'7'),(3,2,'abc'),(4,NULL,'9');"
```
- [ ] **B1 ANSI 报错**:`$M -e "set sql_dialect='spark'; set spark_ansi_enabled=true; select 10 div 0"`,应报 `[DIVIDE_BY_ZERO]`。`cast('abc' as int)` 应报 `[CAST_INVALID_INPUT]`;`cast(300 as tinyint)` 应报 `[CAST_OVERFLOW]`。
- [ ] **B2 LEGACY 模式**:同样三条，在 `spark_ansi_enabled=false` 下都返回 NULL,不报错。
- [ ] **B3 try_ 函数**:`select try_divide(10,0), try_add(300,300)`,应返回 `NULL`、`600`。
- [ ] **B4 短路(R6)**:先在 ANSI 下建视图:
  ```bash
  $M -e "use acc; set sql_dialect='spark'; set spark_ansi_enabled=true; create view v1 as select id, case when a <> 0 then 10 div a + 1 end c1, case when a <> 0 then 10 div a + 1 else 0 end c2 from r5a"
  ```
  然后分别在 LEGACY 会话和原生方言下 `select * from acc.v1 order by id`,都应返回 `(1,NULL,0)(2,3,3)(3,6,6)(4,NULL,0)`,不报错。
- [ ] **B5 typeof(WP3)**:`$M -e "set sql_dialect='spark'; set spark_ansi_enabled=false; select typeof(nvl('1',1)), typeof('1'+1), typeof(cast('abc' as int))"`,应返回 `string double int`;同一条语句在 ANSI 下，前两个都是 `bigint`。
- [ ] **B6 视图固化**:在 LEGACY 下建 `create view v3 as select 10 div a d, cast('abc' as int) e from r5a`,再到 ANSI 会话查，应返回 `d = NULL,2,5,NULL`、`e = NULL`,不报错;`typeof(e)` = `int`。
- [ ] **B7 物化视图固化**:在 ANSI 下建 `create materialized view mv1 refresh deferred manual as select id, sum(case when a <> 0 then 10 div a + 1 else 0 end) s2 from r5a group by id`,切到 LEGACY 后执行 `refresh materialized view mv1 with sync mode`,再 `select * from mv1 order by id`。`s2` 应为 `0,3,6,0`。
- [ ] **B8 内部聚合(N59)**:Spark 方言下 `select collect_list(a), collect_set(a) from acc.r5a` 正常返回;原生方言下 `select spark_collect_list_state(1)` 报 `No matching function`,不报内部错误。
- [ ] **B9 原生方言不受影响**:不设方言，执行 `select 10 div 0, cast('abc' as int)`,结果和 StarRocks 原来的行为一样(NULL,不报错)。
- [ ] 测完清理:`$M -e "drop database acc force"`

## C 回归与性能门禁(看报告)
- [ ] **C1 BE 全量**:`ssh hpdev sed -n 1,20p /tmp/r5b-final/report.md`。`branch only (0)`;新增 339 条全部通过。
- [ ] **C2 FE 全量**:`ssh hpdev sed -n 1,30p /tmp/r5b-final/fe/report.md`。`branch only (1)` 只有 `IcebergPartitionUtilsTest`,两侧单独跑都失败;new tests not ok 为 0;Trino 一表两侧都是 0 失败;类路径两侧分别是 `/workspace/...` 和 `/up/...`。
- [ ] **C3 test/sql**:`tail -15 /tmp/r5b-final-sql/report.md`,最后一行是 `branch only: 0`。
- [ ] **C4 性能**:`progress-b5b.md` 里搜"性能门禁通过"。原生 14 格和 cfdbe59aff5 比在 2% 以内;和上游 19dcb0cfb24 比，用 ABBA 测得无真实退化。`ansi:gsum` 约为 1.10 倍(你之前已接受)。
- [ ] **C5 部署一致**:`sha256sum /home/app/workspaces/starrocks/sr-worktrees/port41/output/fe/lib/fe-core-4.1.jar | cut -c1-16`,应为 `a8162f0331734d09`。hpdev 上同一路径下的这个文件也应是这个值。

## D 文档
- [ ] **D1 docs/en**:`git -C .../port41 show 0d00fd86370 | less`。新增 `## ANSI mode` 一节，含开关和默认值、报错清单、`try_*`、短路承诺、视图和 MV 固化，以及已知边界;两处过期说法(ANSI 未实现、严格 cast 按 chunk 报错)已经改掉。

## E 接受已知边界(逐条确认)
- [ ] E1 可空列上的 NULL 守卫会被存储层先去掉，依赖其他列的报错可能不报(只会少报)。
- [ ] E2 WHERE 末尾的合取项可能吞掉报错(`10 div a > 1 and b > 3`)。
- [ ] E3 `ansi:gsum` 约为 1.10 倍。
- [ ] E4 `TABLE(generate_series(...))` 在 Spark 方言下降级为原生解析。
- [ ] E5 溢出的报错文本不带 `try_*` 提示(错误类一致)。
- [ ] E6 外表的单个报错项**未实测**,登记到 phase 2。
- [ ] E7 `SHOW CREATE VIEW` 显示原文;修复前建的视图 `typeof` 仍是 `void`,要重建。
- [ ] E8 内部 `spark_*` 聚合不再提供 `_state` 等组合子，不另写发布说明。

## F 待你决定
- [ ] F1 是否 push / 合入，以及合入到哪个分支。
- [ ] F2 hpdev 上的 `r5b-ut-branch`、`r5b-ut-base` 两个容器和 `/tmp/r5b-*` 结果目录，验收后是否清理。
- [ ] F3 本机 `_statistics_` 库有 124 个 tablet 丢了副本：删掉让系统重新收集，还是保持不动。
- [ ] F4 phase2-later 清单(`progress-b5b.md` 07:05 那条的第 4 节):是否排期。

验收结论(写 ✅ 或要改的内容):
