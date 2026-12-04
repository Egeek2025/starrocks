# 第 12 批 12.P 补丁移植审查 r1(需求负责人，2026-11-21 23:20):通过

- 提交:在 `0dc9fc8bdf5` 之后共 6 个。其中 `f267244108a` 是 [Doc] PORT-NOTES 的改动;另外 5 个是补丁 0001–0005,用 `git am --3way --keep-non-patch` 应用，标题保留了 [Enhancement] 前缀:b9d34535892、3f713578643、c02ac4cbff8、b493e1bce1a、910457dd2bd。未 push。
- fe/ 改了 10 个文件(+916/−26),全部来自补丁(D1208、D1210)。`git diff 2c296fa2cec b493e1bce1a` 为空，所以按前缀重做后内容不变。

| 项 | 结果 | 核对方式 |
|---|---|---|
| 7 个基线测试类(p1b-green) | ExecuteAsStmtTest 10/0、ExecuteAsExecutorTest 20/0、LDAPMemberOfDirectoryTest 25/0、LDAPAuthProviderTest 25/0、PrivilegeCheckerTest 73/0(跳过 1)、SecurityIntegrationPermissionTest 17/0、VariablePriorityTest 7/0 | 我亲自看了 hpdev `fe-ut-p1b-green.log` |
| 本机复测 | 打补丁 0001–0004 后，前 6 个类 170/0 | N14 |
| wide | 288 个类中 287 个全绿;VariablePriorityTest 当时失败，查明是 ISSUE-037,已由 0005 修复 | N16、N17 |
| checkstyle | 0 violations | progress |
| Spark test/sql 回归 | 4 个全部 OK | progress |
| 部署 p1fix | fe-core `a7d5c5f0235211e3`,BE 不变，进程是新启动的 | progress、status |

- 过程问题：我在 N15 里把 VariablePriorityTest 的失败误判为环境问题，后在 N16 更正。实施者坚持追查，定位到了真正的根因(ISSUE-037)。教训：下"环境缺失"的结论之前，要先在本机干净的树上单独复跑一次。
- 结论：通过。ISSUE-037 由主会话负责关闭，0005 并入平台 e2e 也由主会话负责。
