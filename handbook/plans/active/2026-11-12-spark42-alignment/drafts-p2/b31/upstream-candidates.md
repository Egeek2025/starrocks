# 原生引擎修复清单:上游 PR / issue 候选(第 31 批)

复现、根因、处理见 `open-native.md` 与 `../audit-b31-native-up.md`。本表只记提交号和能否提上游。"origin/main 同样"指读代码或此前记录确认,**没有在上游原版集群上跑过**;提 PR/issue 前要先在 origin/main 上复现。

| 编号 | 一句话 | 原生提交 | origin/main | 提上游注意 |
|---|---|---|---|---|
| P31-89 | lambda 体根节点改写丢失 | `aa1fc5dc8cc` | 没有此缺陷(仅 fork) | 不提 |
| P31-90 | 外连接 ON 子查询过滤掉保留侧行 | `07b70caae3a` | 待核 | 错结果 |
| P31-91 | EXISTS + UNION 丢关联列 | `9fbe73975c3` | 待核 | 内部错误改为明确报错 |
| P31-92 | 标量 count + HAVING 结果错 | `e4fc612ee0a` | 待核 | 错结果 |
| - | VARBINARY 常量比较 | `f439a8dde10` | 已修(上游 #86435 摘取) | 不提 |
| P31-93 | USING/NATURAL 后限定名解析不到 | `0fe3b66a45c` 等 | 同样(审计记录) | 提交里混有方言改动和文档,需剥离;改了上游 R 的预期 |
| P31-94 | 相关标量子查询 HAVING 被窗口改写丢掉 | `9a511ffd1d9` | 同样 | 错结果,最适合先提 |
| P31-95 | 同名输出 + ORDER BY 报歧义 | `df59c9cff3b` | 待核 | |
| P31-96 | semi/anti 连接 ON 相关子查询报下标越界 | `30e251b049a` | 待核 | 提交里删方言文件的部分需剥离 |
| P31-98 | 改名列占用同表列名,ORDER BY t.k 排错 | `3e18c40b938` | 同样(读代码) | 错结果;改了上游 `OrderByTest` #50546 的断言,要在 PR 里说明;存量默认方言视图保存分析后文本,升级后语义可能变(项 J) |
| P31-99 | STRUCT→STRUCT 的 cast 丢常量包装,后续取子字段越界读 | `0674f7aed07` | 已修(`c84d4dfd401`,#82535;branch-4.2 也有) | 上游 branch-4.1 缺 backport;只需请上游补 backport,不用新 PR |
| P31-100 | `ReduceCastRule` 消掉会改变取值的中间 cast | `e3077917b81` | 已修(#78238;branch-4.2 为 `f9d4d76bb8e`) | 上游 branch-4.1 缺 backport;同上。错结果 |

P31-97 只在 Spark 方言生效,不提。上游 R 里两处过期/错误记录(`test_join_using_comprehensive`、`test_not_in`)随对应 PR 或单独提 issue。
