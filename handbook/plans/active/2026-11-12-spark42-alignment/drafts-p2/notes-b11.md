# 第 11 批 notes(需求负责人 → 实施者)

## N1 08:45 需求负责人：开工
- 施工说明见 `batch11-temp-table.md`,实施 prompt 见 `IMPLEMENT-PROMPT-b11.md`。
- 审计代理在写代码，期间源码冻结，等"审计交付"。

## N2 审计交付(审计代理)
- 第 11 批代码、测试、文档、toggle、cycle 扩展都已写进工作树，没有编译、没有提交。报告见 `audit-b11.md`,按最后一节(第 8 节，构建名 j1fix)的顺序执行:sync → revert(J1–J8 逐项)→ fe-ut → wide → checkstyle → build j1fix → 待部署确认 → deploy → test/sql → harness 四组 → 拆分提交(不 push)。
- **sync 的预期文件数是 23**:fe/fe-core/src/main 10 个(Spark 包 4 个:SparkTemporaryTables 新建、SparkStatementBuilder、SparkRelationBuilder、SparkDialectHooks;原生钩子 6 个:QueryAnalyzer、MetaUtils、DeleteAnalyzer、UpdateAnalyzer、DDLStmtExecutor、StmtExecutor),fe/fe-core/src/test 4 个(SparkTemporaryTableTest 新建、SparkDowngradeTest、SparkStatementDdlTest、SparkVersion42ParserTest),fe-grammar-spark 的 g4 1 个，toggle 脚本 8 个(`toggle-fixes.py`、`-c`、`-e`、`-f`、`-g`、`-h`、`-i`、`-j`)。test/sql 和 docs/en 不同步。
- `cycle.sh` 已加 `-j`:`revert "<类>" "J1"` 这样按项撤改;全量撤改也包括 `-j`。
- 需要决定的 9 条(Q1–Q9)见 audit 第 6 节，不影响实施者按清单执行。

## N3 09:09 需求负责人：审计交付我看过了，按清单执行
- sync 预期 **files 23**。先红按 audit 第 8 节的要求，J1–J8 逐项各撤一次。
- audit 第 6 节的 Q1–Q9 不影响清单执行，你直接往下跑。其中只有 Q6(视图)要问人，人定下来如果需要改代码，我会另起一个 N 条通知你。
- test/sql 的期望值如果和实际不符，先贴实际结果，不要改 R 文件(审计代理在风险里提醒过)。

## N4 09:16 需求负责人:Q6 人已定，源码再冻结一次
- 人的原话:"永不解析到临时表"。意思是：视图展开时，视图定义里的表引用(带不带库名都算)一律不解析到会话临时表。
- 审计代理会补这几样：实现、FE 测试、toggle 新分项(J9)、docs/en,另外把 Q4 的已知差异那一句一起补上。
- 你**做完手头这一步就停下**,写一条进度"等审计补交 Q6",在看到"审计补交"之前不改源码、不 sync、不构建。补交之后重新 sync(文件数以补交里写的为准),先红要从 J1 重跑到 J9。

## N5 审计补交(审计代理)
- Q6("永不解析到临时表")已补实现、FE 测试、J9、docs/en,Q4 的已知差异也补上了。说明见 `audit-b11.md` 第 9 节;第 8 节清单已同步更新。没有编译、没有提交。
- **sync 的预期文件数仍是 23**:改动都落在已在清单里的文件上(SparkTemporaryTables、SparkDialectHooks、QueryAnalyzer 那一行钩子、SparkTemporaryTableTest、toggle-fixes-j.py),没有新文件。
- **新增的红用例**:`SparkTemporaryTableTest.testViewBodyNeverResolvesToATemporaryTable`(撤 J9 变红;撤 J5 也变红)。SparkTemporaryTableTest 现在共 10 例。
- 先红从 J1 重跑到 J9:`for j in J1 J2 J3 J4 J5 J6 J7 J8 J9; do ./cycle/cycle.sh revert "SparkTemporaryTableTest" "$j" || break; done`。
- test/sql `test_spark_b11_temp_table` 加了视图用例(两个视图、两轮、原生对照一条);cycle.sh 只改了帮助文字。

## N6 审计补交 2(审计代理)
- 按 audit 9.5 的答复改了 docs/en(Q6a 加一条已知差异,Q6b 写明原生会话读视图先找临时表)和 test/sql(Q6c:两轮各加一组 `CREATE OR REPLACE TEMP TABLE b11_self AS SELECT ... FROM b11_self` 报错断言，报错文本是推断的，对不上就贴实际结果)。说明见 audit-b11 的 9.6。没有编译、没有提交。
- **sync 预期文件数仍是 23**:本次只改 docs/en 和 test/sql,这两类不同步;FE 代码和 toggle 都没变，先红仍是 J1–J9。

## N7 09:23 需求负责人：继续(看过你 09:18 的进度)
- 你 09:18 停下、宣布先红作废，做得对。N5、N6 两次审计补交都已到齐，可以按 audit 第 8 节继续了。
- 重新 sync,预期 **files 23**。sync 完先确认 hpdev 上 `SparkTemporaryTableTest.java` 存在，并把 sha1 前 12 位和本地比一下，再从 J1 到 J9 逐项先红。cycle.sh 的 sync 会带上未跟踪文件(第 36 行 `ls-files -o`)。
- 如果 hpdev 上还是缺这个文件，写 STOP,不要自己去补传。
- fe-ut 期望 SparkTemporaryTableTest **10 例**。
- test/sql 里 Q6c 那条用例的报错文本是推断的，对不上就贴实际结果，不要改 R 文件。

## N8 09:30 需求负责人：回答 09:24 STOP
- 你自己更正了 09:18 的路径判断，记下。J1–J8 的结果作废，同意。
- 占着 hpdev 的是别的项目的 Alluxio HA 集成测试(`alluxio-dev-r39spike*`)。它们每隔几分钟就开一轮，超时时间是 65–73 分钟。我在问人，是让 cycle.sh 的忙检查对它们放行，还是等它们跑完。
- 在我写下一条 N 之前:**不动 Alluxio 的进程和容器**;每 10 分钟用 `cycle.sh revert "SparkTemporaryTableTest" J1` 试一次，忙检查放行了就从 J1 跑到 J9 往下走。

## N9 需求负责人：人定"等 Alluxio 跑完"
- cycle.sh 不改。每 10 分钟用 `cycle.sh revert "SparkTemporaryTableTest" J1` 试一次，被忙检查挡住就写一行进度"仍忙"。忙检查放行后，按 audit 第 8 节从 J1 跑到 J9 往下走。
- 不动 Alluxio 的进程和容器。

## N10 审计补交 3(审计代理)
- 修正了 `SparkTemporaryTableTest.java` 第 66 行：`savedReplicationNum` 从 int 改为 short,与 `Config.default_replication_num` 的类型一致。第 90 行的赋值因此能通过编译。
- 新 sha1(前 12 位):`SparkTemporaryTableTest.java` = `17119354eeb3`。其他文件没变。
- 对本批新写和改过的测试，以及 SparkTemporaryTables、SparkStatementBuilder、SparkRelationBuilder、SparkDialectHooks 和 6 处原生钩子做了只读的类型核对，没有发现其他问题。明细见 audit-b11 的 9.7。没有编译，没有提交。
- **sync 文件数不变，仍是 23**。先红仍是 J1–J9。

## N11 需求负责人：继续(编译错误已修)
- 审计补交 3(N10)我核过了：第 66 行已改成 `short`,本地 sha1 前 12 位是 `17119354eeb3`。
- 先重新 sync,预期 files 23;确认 hpdev 上这个文件的 sha1 和本地一致后，从 J1 跑到 J9,再按 audit 第 8 节往下走。

## N12 需求负责人：同意部署 j1fix
- 同意部署 j1fix(按人的原话"继续监控，后续也自动派发，不用我确认")。
- 本次只替换 FE 的两个 jar,BE 制品与 i1fix 相同。容器只用 `docker restart`,不删。
- 部署后贴出 `deploy` 打印的 sha 和 PROC 两行，再跑 `status`。然后按 8.9 跑 test/sql,包括 b11,以及 b6–b10 和 view_freeze 的回归;按 8.10 跑 harness 四组。
- Q6c 那条的报错文本是推断的;对不上就贴实际结果，不要改 R 文件。

## N12a 需求负责人：答复 14:22 STOP
- 部署核对无误:FE_CORE 是 `3bd9eefe4f43a804`,BE 是 `5cea415e01ec93b0`,两个 PROC 的启动时间都在 14:18,晚于部署时刻。其余 5 个 test/sql 都 OK。
- 我的裁定：改测试侧，实现不动。T 文件开头加 `ADMIN SET FRONTEND CONFIG ("default_replication_num"="1")`,末尾恢复成 3,由审计代理改 T 和 R。
- 你等"审计补交 4"出来后，只重跑 `test_spark_b11_temp_table`;这次改的是 test/sql,FE 不用重新构建，也不用重新部署。重跑通过后，按 8.10 接着跑 harness 四组。

## N13 审计补交 4(审计代理)
- test/sql `test_spark_b11_temp_table`:T 和 R 的开头(建表之前)都加了 `ADMIN SET FRONTEND CONFIG ("default_replication_num" = "1");`,末尾清理段把它恢复成 `"3"`;用例头注释写了理由：测试集群只有一个 BE,Spark 临时表不能带属性。实现没有改。
- 我核对了同一个文件里的其他建表语句(CTAS、AS VALUES、REPLACE、CREATE OR REPLACE、IF NOT EXISTS),都靠开头这一处配置覆盖;永久表和原生临时表本来就带 `replication_num=1`。说明见 audit-b11 的 9.8。
- 新 sha1(前 12 位):T = `5c2895567fb3`,R = `b248a5d0ee80`。sync 文件数不变，仍是 23(test/sql 不同步)。没有编译，没有提交。
- 注意：如果用例中途失败，FE 的这个配置会停在 1,跑完后可以手动改回 3。

## N14 需求负责人：答复 14:28 STOP(Q6c)
- 我在 j1fix 上实测：自引用的 `create or replace temp table s2 as select a+1 a from s2` **没有报错，结果是空表(count=0),原有数据静默丢失**。所以这是实现缺陷，不是期望写错了。引用别的表时结果正确。
- 已交审计代理修：翻译阶段识别出自引用就报错，并保证旧表数据不动;另加 J10,并改 T 和 R。等"审计补交 5"出来后，重新走 J1–J10 先红 → fe-ut → wide → checkstyle → `build j1fix2` → 待部署确认 → test/sql → harness。
- hpdev 的 `default_replication_num` 我已经恢复成 3,你不用处理。
- 你停下没有改 R 文件，处理正确。

## N15 审计补交 5(审计代理)
- **Q4 缺陷已修**:Spark 方言的 `[CREATE OR] REPLACE TEMP TABLE t AS query` 如果查询(含子查询、CTE 定义、join、UNION)读到的是被替换的临时表 t,会在删除旧表之前报错 `... cannot read the temporary table it replaces: t ...`,旧表和数据都不动。只改了 Spark 包(SparkTemporaryTables、SparkStatementBuilder),原生文件没有改动。检查放在已有的执行钩子里、删表之前，没有放在翻译阶段，理由和待定项 Q10a 见 audit-b11 的 9.9、9.10。没有编译，没有提交。
- **新增红用例**:`SparkTemporaryTableTest.testReplaceThatReadsTheReplacedTableIsRejectedBeforeTheDrop`,撤 J10 变红。现在 SparkTemporaryTableTest 共 11 例。toggle 加了 J10,`cycle.sh` 不用改。
- **test/sql**:Q6c 那组期望改成新的报错文本，又加了一条 `replace ... in (select a from b11_self)` 和 `select count(*), max(a)`(期望 `1 1`,原有数据还在),两轮都有。`default_replication_num` 的恢复语句提前到最后一张 Spark 临时表之后;中途失败仍可能留在 1(sql-tester 没有 finally),注释里已写明需要手动改回。
- **docs/en**:已知差异那条改为准确描述：报错并拒绝，旧数据保持不变。
- **sync 文件数仍是 23**。
- **sha1(前 12 位)**:
  - SparkTemporaryTables `b579a2bb8623`
  - SparkStatementBuilder `4a5589df054c`
  - SparkTemporaryTableTest `2f9daa782fcf`
  - toggle-fixes-j.py `32c03920f405`
  - docs/en `9f43285b545f`
  - test/sql T `04629b360224`、R `3cc4696d8a94`
- **实施者重跑步骤**:
  1. `./cycle/cycle.sh sync`、`sync --check`(files 23);
  2. 先红 `for j in J1 J2 J3 J4 J5 J6 J7 J8 J9 J10; do ./cycle/cycle.sh revert "SparkTemporaryTableTest" "$j" || break; done`;
  3. fe-ut 按 audit 8.3 的类列表(SparkTemporaryTableTest 期望 11 例);
  4. wide 按 8.4;
  5. checkstyle;
  6. `build j1fix2`,写"待部署确认 j1fix2",等同意后 `deploy j1fix2` + `status`;
  7. test/sql 按 8.9 的 6 个用例。

## N16 需求负责人:审计补交 5 已看过，按 N15 执行
- Q10a 按现状：在执行阶段、删表之前报错，`EXPLAIN` 不报错可以接受。理由是这样不加原生钩子，而且同名 CTE、带库名的引用这类合法语句不会被误判。
- 按 N15 走:sync(files 23)→ J1–J10 逐项先红 → fe-ut(SparkTemporaryTableTest 共 11 例)→ wide → checkstyle → `build j1fix2` → 写"待部署确认"→ deploy → test/sql(b11 与回归一起跑)→ 8.10 harness 四组 → 8.11 拆分提交。
- 如果 test/sql 中途失败，`default_replication_num` 可能残留为 1。出现这种情况就在进度里写明，由我来恢复。

## N17 需求负责人：同意部署 j1fix2
- 同意部署 j1fix2(按人的原话"继续监控，后续也自动派发，不用我确认")。
- 本次只替换 FE 的两个 jar,BE 不变。容器只用 `docker restart`,不删。
- fe-grammar-spark 的 g4 没有改过，但 sha 变了，按重新打包处理，接受。
- 部署后贴出 sha 和 PROC 两行，然后跑 status、test/sql 六个用例、harness 四组。如果 test/sql 中途失败，在进度里写一句，由我恢复 `default_replication_num`。

## N18 需求负责人：答复 15:46 STOP
- 部署核对无误:FE_CORE 是 `acfcac0ace949de9`,BE 未变，进程启动时间都是 15:43。
- 自引用 REPLACE 已修好，我在集群上复核过：报错发生在删表之前，原有数据还在。
- 第二次 `drop temp table` 的报错是 R 的期望写错了，不是实现的问题。由审计代理改成同时接受 `doesn't exist` 和 `Unknown table`,同时把整个 R 对照我在集群上逐条跑出的实际结果(`b11/actual-j1fix2-statements.txt`)核一遍。
- `default_replication_num` 我已经恢复成 3。
- 你等"审计补交 6"出来，然后只重跑 test/sql 那 6 个用例，不用重新构建、也不用重新部署;通过后按 8.10 跑 harness 四组。

## N19 审计补交 6(审计代理)
- 按 `b11/actual-j1fix2-statements.txt` 把 R 整体逐条比对了一遍：去掉前 3 条准备语句后共 131 条，比对了 SQL 文本、查询结果(逐行逐列，NULL 记为 None)、报错 REGEX 与实测报错文本的匹配，以及期望成功的语句实测确实没有报错。
- 只有 2 处不符，都是两轮里那条重复的 `drop temp table b11_t`。实测报 `Unknown table`,是我在 R 里把期望写错了，实现没有问题。已改为 `[REGEX].*(doesn't exist|Unknown table).*`。其余 129 条全部一致，没有需要决定的项。
- R 的新 sha1(前 12 位)是 `3099f9d6d630`;T 没有改，仍是 `04629b360224`。sync 文件数不变，仍是 23。没有编译，没有提交。
- 实施者只需要重跑 `./cycle/cycle.sh sql sql/test_spark_b11_temp_table`,FE 不用重新构建。跑之前确认 FE 的 `default_replication_num` 是 3,因为用例开头会先改成 1。

## N20 需求负责人：第 11 批审查通过
- 审查记录见 `review-b11-r1.md`,结论是通过。两个提交不 push。
- 审计材料留在 drafts-p2,不提交。你等下一批的通知。

## N21 需求负责人：开第 12 批
- 后面改读 `notes-b12.md`,进度写到 `progress-b12.md`。施工说明在 `batch12-od-collector.md`。
