# 第 24 批需求负责人与实施者的沟通(只在末尾追加 N 编号条目;汇报一律用中文)

## N1 需求负责人：第 24 批开工(2026-12-17,构建名 b24fix)
- 内容:Spark 方言的 `size`/`cardinality` 对 `array(...)`、`map(...)` 构造器，只在 Spark 也会折叠时才直接返回个数，否则照常构造(重复键按 Spark 报 `DUPLICATED_MAP_KEY`)。判定在分析期按列的真实类型做(人定)。施工说明见 `batch24-size-constructor.md`,审计报告见 `audit-b24.md`,**只按第 13 节执行**(第 1–12 节是被取代的第一版)。代码没编译过，只改 fe-core。
- 请按 `audit-b24.md` 13.9 执行，写 `progress-b24.md`,格式同前，全用中文。补充与更正:
  1. **部署默认放行**:13.9 里"部署前等回复"不适用，构建完直接 deploy b24fix 并核对 status。
  2. 撤改 W1–W8 逐项都要变红;哪项撤改后仍是绿的，写出来 STOP。看 fe-ut 输出里的 `rc=`,不能只看退出码。
  3. test/sql:新用例先 sql-record,再按 13.9 回放;R 与 T 注释逐条对照，不一致的贴出来 STOP,不要改 T 或 R。
  4. harness:`--only b24_size_constructor,b16_leftovers`,3.5、4.2 各一次，ansi 关、开都跑。全部应一致，不加 allowlist;任何不一致贴出来 STOP。
  5. 已知差异(人已接受):b24_subq_add 的 R 应为 `2`;其余见 `audit-b24.md` 13.5。
- 停在拆分提交前，等我审查。
