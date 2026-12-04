# 第 12 批 12.0 阶段审查 r1(需求负责人，2026-11-21 19:50):通过

| 项 | 结果 | 核对 |
|---|---|---|
| sync | files 24:contrib 下 15 个，toggle 9 个 | progress |
| plugin-deps | 通过，nexus 可用，不缺依赖 | progress,`plugin-deps-exe.log` |
| 先红 | K1–K8 逐项各撤一次，全部 RED,失败的都是断言 | progress |
| plugin-ut | 22/0 | 我亲自看了 hpdev `plugin-ut-k0-green.log`:`Tests run: 22, Failures: 0` |
| plugin-build k0 | zip 里 3 个文件;unrelocated 0、fe classes 0;sha256 `78a29e01e9f022d5…` | progress |
| status | 插件未安装 | progress |
| 范围 | fe/、be/、gensrc/ 无改动;contrib/od-runtime-collector/ 未跟踪(本阶段不提交) | 我亲自看了 `git status` |

- proto:sha256 `d7f4662c14535d2389d2a96bf494730b1371c1d4055810b54287deb6e0b9b1e4`,协议版本 1。
- 结论：通过。本阶段不提交，等 K0 的探针代码写好之后，和它一起作为第一个 [Feature] od-runtime-collector 提交。
