# cycle:修复轮的固定入口

`cycle.sh` 汇总一轮修复从同步到部署的全部动作(N71)。在 dev03 上执行,除 `sync` 外都通过 ssh 在 hpdev 上跑,日志在 `hpdev:/usr/local/devstack/tpcds-ab/cycle/`。用法见脚本头部注释(`cycle.sh` 不带参数会打印)。

约定:
- 不在脚本外自己拼 mvn、rsync、run-be-ut、docker 命令;缺动作先加进脚本。
- `build` 不写集群正在用的 `port41/output`;`deploy` 只在需求负责人同意后执行,用 `tpcds/02-swap.sh`(docker restart,不删容器)。
- 同步超过 50MB 自动停下(hpdev 带宽小)。
