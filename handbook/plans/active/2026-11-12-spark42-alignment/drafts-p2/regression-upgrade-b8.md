# 全量回归与升级兼容验证(第 8 批最终代码，2026-11-19 至 11-20)

人原话:"先做全量回归和升级兼容验证"。

- **代码**:HEAD `816c3ff363c`(集群上是 g1fix:fe-core `9ea863b540734650`,BE `97d7043306eb9a2e`)。
- **基线**:上游 `19dcb0cfb24`。基线一侧沿用 5b(2026-11-17)的结果，上游代码没有变。
- **执行**:沿用 5b 的固定脚本(`wp7-fe/`、`wp7/`),升级部分用新写的 `upgrade/run.sh`。FE 复核收尾和 BE 全量由 sonnet 子 agent 执行，明细见 `regression-b8-ut.md`。

**结论：分支引入的失败为 0;升级兼容 6 步全部 PASS。**

## 1 全量回归
| 项 | 分支 | 基线 | 分支独有 |
|---|---|---|---|
| FE 全量单测(整个 fe 反应堆) | 22283 条，失败 2、报错 3、无结果 9 | 失败 1、报错 1、无结果 9 | **0**(见下) |
| BE 全量 gtest(2252 个套件) | ok 10703,失败 2,崩溃 1 | ok 10346,失败 10,崩溃 9;分支新增的 341 例在基线上不存在 | **0**;分支新增的 341 例全部通过 |
| test/sql 原生子集(19 个目录) | 3 个文件失败 | 同样 3 个文件失败 | **0** |

FE 有 3 个类只在分支一侧失败，两侧单独复核后都已排除:
- `IcebergPartitionUtilsTest`:两侧单独跑都失败,5b 时已有;
- `ProcProfileCollectorTest`:分支单独跑通过，基线单独跑反而失败，是不稳定用例;
- `StmtExecutorTest`:两侧单独跑都通过，只在全量里不稳定。

BE 有 3 项两侧都失败，基线同样失败:`KVStoreTest`、`LakeDataSourceTest`,以及 `ParquetCLIReaderTest.SLOW_ReadArrowFuzzingParquetFiles` 崩溃(rc=139)。

test/sql 两侧都失败的 3 个文件:`test_jodatime_format`(时区)、`test_named_argments`、`test_invalid_json`。另外 `test_extract_range...` 在全量里没有结果，按 5b 的方式顺序单独补跑，通过。

Spark 相关的 test/sql(b6、b7、b8、view_freeze)和 harness 都在部署 g1fix 后通过(`progress-b8`)。

**脚本修正(需求负责人)**:
- `wp7-fe/20-sql-check.sh`:构建来源改为核对 hpdev stage 的 MANIFEST 和 `cycle.sh sync --check`;
- `wp7/02-build.sh`:java-extensions 的 maven 改用 nexus 的 settings,容器连不上外网;
- 这几天 root 容器在 BE 编译输出目录里留下了一些 root 属主的文件，用 `00b-chown` 改回了 app(只改属主)。

## 2 升级兼容(`upgrade/run.sh all`,集群换版本只用 docker restart,FE 元数据保留)
开始前，FE 元数据已备份到 hpdev 的 `/usr/local/devstack/tpcds-ab/upgrade/meta-backup-20261119-224407`(204M)。

| 步骤 | 内容 | 结果 |
|---|---|---|
| u1 | 在上游 v0 上建原生对象:4 种表、分区表、2 个视图、1 个异步物化视图;记下期望值 | 完成 |
| u2 | 升级到 g1fix | PASS:原生对象逐值不变、SHOW CREATE 不变、物化视图改写仍命中、写入和刷新正常;新建 Spark 视图和物化视图的类型与 Spark 一致 |
| u3 | 原地重启 g1fix,FE 回放元数据日志 | PASS:原生和 Spark 对象都不变 |
| u4 | 回退到 v0 | PASS:原生对象不变,FE 和 BE 正常。Spark 视图报 `No matching function spark_decimal_divide`,没有崩溃(只记录，不判);Spark 物化视图里已有的数据仍能读到 |
| u5 | 再升级到 g1fix | PASS:原生和 Spark 对象恢复,Spark 物化视图能刷新 |
| u6 | 第 7 批 f1fix 上建的旧视图升级到 g1fix | PASS:重建前保持旧类型(`v % 3` 是 double、`round` 是 decimal(38,1)、`-v` 是 decimal(16,2)、`ceil(i)` 是 int),和 docs/en 写的一致;重建后与新建视图相同 |

TPC-DS 库的行数和库的数量在每一步都不变。完整日志见 `upgrade/out/all.log`。

## 3 没有覆盖的
- 多 FE、多 BE 的滚动升级，分布式执行，并发和长时间稳定性。hpdev 只有一个 FE 和一个 BE,需要多节点环境。
- FE 生成元数据镜像(checkpoint)后的加载。对象太少，编辑日志不会触发 checkpoint,只验证了日志回放。
- 上游 CI(本次没有 PR)。
