# 二期第 2 批审查(第 1 轮,2026-11-13,需求负责人)

**通过。** HEAD `216ff3f5205`,在第 1 批之上新增两个提交:`f51d5a1e88e` [Feature](24 个文件，其中包括 conv 修复)和 `216ff3f5205` [Tool]。没有 push,第 1 批的提交没有改写，工作区只剩他人的文件。

## 已核实

- 过程:notes-b2 的 N2–N17 都已处理。中途出过几个问题，都在本批内修好了:
  - 快照是在分析期推断的，改为在构造节点时就设好;
  - greatest/least 误伤了用户写的 `array_max`,已修;
  - CastExpr 构造方式引起空指针，已修;
  - 字面量改成 INT 后带出了 conv 回归，已修;
  - allowlist 一开始只在汇报里登记，后来真正改了文件。
- 部署：线上 jar 的 sha256 是 `235165cb…`,里面有 `SparkTypeCoercion`;FE 进程 10:40:08 启动，晚于 jar 的 10:39:55。
- 我在已部署的 SR 上抽测，以下与两版 Spark 的实测(`evidence-p2/out-t2-*`)一致:
  - 非 ANSI:`typeof('1'+1)`=double,`nvl('1',1)`=string,`1='1.5'`=true,`1 in ('x')`=false,`true='true'`=true,`true=1`=true,`true=2`=false,`typeof(1)`=int,`typeof(10 div 3)`=bigint,`array(1,'1')`=`array<string>`,`case 1/1.5`=decimal(11,1),`date_add('2026-01-01','1')`=2026-01-02,`greatest(1,'2')` 报 `DATA_DIFF_TYPES`。
  - ANSI:`'1'+1`、`nvl('1',1)`、`if(true,'1',2)` 都是 bigint,`array(1,'1')`=`array<bigint>`,`coalesce(1,2L,1.5)`=decimal(21,1),`true = 1` 报 `BINARY_OP_DIFF_TYPES`。
  - 3.5 快照与 4.2 相同。
  - 默认方言不变:`typeof(1)`=tinyint,`'1'+1`=double,`nvl` 是 varchar,`1='1.5'`=false。
- 视图：在 ANSI 会话里建 `nvl('1',1) c, '1'+1 d`,到非 ANSI 会话查,`typeof` 两列都是 bigint。
- 测试与 harness:按记录,完整编译的 fe-core 全量 512/512,checkstyle 0;`ansi=false` 两版都 PASS;`ansi=true` 的失败数比基线少(3.5 是 154/321,基线 161/328;4.2 是 159/325,基线 167/333)。`phase2-T2:` 已经清零。

## 留到后面几批

- **视图固化**:视图正文保存的是原始 SQL(`SHOW CREATE VIEW`、`information_schema.views` 里都是 `select nvl('1',1) c, '1'+1 d`),重新解析时按 StarRocks 方言。现在类型对得上，靠的是视图列的类型。规格 §7 T2 第 6 条"`SHOW CREATE VIEW` 含显式转换"没有达成。另外，到第 3 批 ANSI 下会报错之后，跨会话查视图时的报错语义也保留不下来。**这一项交给第 5 批的视图双向固化，并在第 5 批开工前重新设计**(方向是保存分析后的 SQL,或者保存方言标记)。
- `phase2-later: decimal precision` 4 条(`1+1.5`、`1.5*2.25`、`round` 等),二期结束时交人决定。
- 视图里裸字面量重新解析后是 tinyint,和上一条视图固化一起处理。
- 部署事故(10:30:25–10:31:20,9030 中断约 55 秒)已如实记录，新的部署步骤从第 3 批起写进施工说明。
- 附带的事实:fe-core 的 pom 在 initialize 阶段会自动 clean,所以 N12 的增量编译开关对 fe-core 没有作用;不带 `-am`、中途不跑 checkstyle 这两条仍然有效。
