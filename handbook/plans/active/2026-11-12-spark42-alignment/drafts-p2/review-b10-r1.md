# 第 10 批正式审查 r1(需求负责人，2026-11-21)

**结论：通过。**

- **提交**:两个，在 `ed0583bc69c`(`spark-p2-b9-done`)之后，都未 push。
  - `6777338ff1c` [BugFix]:`selective_eval.h` 和对应的 BE 单测;
  - `37ce02b04bb` [Doc]:`docs/en`。
- **部署**:集群上是 i1fix,fe-core `92deda850683fbfd`、BE `5cea415e01ec93b0`。
  - FE 两个 jar 解开比对过:`.class` 0 处差异，只有 17 个 `.proto` 资源因重新生成而不同，见 notes-b10 的 N4。

## 1 范围

- `git diff --name-only ed0583bc69c..HEAD` 只有 3 个文件:`be/src/exprs/selective_eval.h`、`be/test/exprs/spark_selective_eval_test.cpp`、`docs/en/...Spark_sql_dialect.md`。
- `selective_eval.h` 是二期新增的，只供 Spark 方言用，原生文件 0 行改动。
- 没有夹带 docs/zh、docs/ja,也没有夹带别人的 handbook 改动。工作区里这些文件原本就是修改状态，没有动。

## 2 门禁证据(都核对过原始日志)

| 项 | 结果 |
|---|---|
| 先红 | 只撤 I1 时,`SparkSelectiveEvalTest` 恰好有 4 例失败，名单和审计预期一一对应;其余 73 例通过;REVERT-BE OK |
| BE 单测 | 7 组共 146 条全部通过(hpdev 上的 `cycle/be-ut-i1-be.log`) |
| test/sql | ansi_scan_pushdown、split_part、b9 两个、ansi_view_freeze,全部 OK |
| harness 四组 | 3.5/false、4.2/false:21 项 pass;3.5/true、4.2/true:20 项 pass + 1 项 allowlist;四组全 PASS |

## 3 外表端到端(需求负责人亲自跑)

- **环境**:按 `research-ext/README.md` 的做法临时补上 Java 库，再用同一套 Iceberg 元数据和真 Spark 生成的 parquet 文件建 `extb_ice`。
- **结果**:
  - 4.2 ANSI 下，**A3 `k = 1 and cast(s as int) > 1` 从报错变为 200**,和 Spark 一致;
  - 其余 20 条和第一次实测完全相同,B1、B4 仍然多报错，已按人的决定写成已知边界;
  - 3.5 LEGACY 下 21 条全部一致。
- **补测**:上次报 `slot_id 2 not found` 的 `k = 1 and cast(s as int) > cast(k as int)`,还有 `k = 1 and (cast(s as int) > 1 or s = 'q')`,现在都返回 200。
- **清理**:
  - 已 `drop catalog`,删掉两个容器里的数据文件;
  - Java 库目录已清空或删除;
  - 17:00 重启过 BE,`cycle.sh status` 仍是 i1fix 的 sha。

## 4 不跑 TPC-DS 的理由

修改只在"列不在 chunk 里、但 provider 能给"时才生效，这种情况只出现在外表的懒读列上。内表扫描、TPC-DS 用的是内表，都走不到这段代码。

## 5 遗留

- 审计材料在 `drafts-p2/` 下，和前几批一样不提交。
- push 仍要问人。
