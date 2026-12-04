# 升级兼容验证(需求负责人，2026-11-19)

人原话:"先做全量回归和升级兼容验证"。

- **入口**:`run.sh`,步骤说明见脚本头部注释。脚本在 hpdev 上运行，换版本用 tpcds 套件的 `02-swap.sh`。
- **前提**:hpdev 上没有别的集群测试在跑。WP7 的 test/sql 回归也用这套集群，所以要等它跑完再开始。
- **步骤**:
  1. 从 dev03 发送脚本：`scp -r run.sh sql hpdev:/usr/local/devstack/tpcds-ab/upgrade/`(要先在 hpdev 上 `mkdir -p` 这个目录,`sql` 下就是这几个文件);
  2. 在 hpdev 上执行 `nohup /usr/local/devstack/tpcds-ab/upgrade/run.sh all > /usr/local/devstack/tpcds-ab/upgrade/all.log 2>&1 &`。
- **判定**:每一步打印 PASS、DIFF 或 NOTE。NOTE 只做记录，不判对错，包括:
  - SHOW CREATE 的文本差异;
  - 回退到 v0 后 Spark 对象的表现;
  - 旧视图在重建前的表现。
- **脚本已知不覆盖的**:
  - 一次 FE 镜像检查点。对象太少，编辑日志不会触发 checkpoint,u3 只验证了日志回放;
  - 多 FE、多 BE 的滚动升级;
  - 从二期之前的 Spark 方言发布版直接升级。二期之前没有对外发布 Spark 方言，u6 用第 7 批的 f1fix 代替。
