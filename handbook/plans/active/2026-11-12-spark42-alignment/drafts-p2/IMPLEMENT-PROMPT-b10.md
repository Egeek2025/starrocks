# 实施 prompt:Spark 方言二期第 10 批(外表惰性重试 A3、外表边界文档)

接着第 9 批继续做。工作位置、约束、固定入口都和 `IMPLEMENT-PROMPT-b9.md` 相同，基线是 HEAD `ed0583bc69c`。

## 先读
1. `$D/batch10-ext.md`:本批施工说明。
2. `$D/research-ext/README.md`:实测背景。
3. `$D/audit-b10.md`:审计代理交付后才有，最后一节是你的清单。

## 现在先做
1. 新建 `$D/progress-b10.md`,写一条"进行中",写明已读到 `notes-b10` 的哪一条，正在等审计交付。
2. 审计代理写代码期间源码冻结，不 sync、不构建。
3. 每 5 分钟读一次 `$D/notes-b10.md`,看到"审计交付"后，按 audit-b10 最后一节执行。
