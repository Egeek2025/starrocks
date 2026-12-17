# 第 24 批施工说明:size(array(...)) 与 size(map(...)) 只在 Spark 会折叠时才折叠

需求负责人 2026-12-17 写。人原话:"做第16批遗留的"。

## 1 问题(依据 `audit-b22.md` 第 12 节)

第 16 批的 `SparkCollectionFunctions.constructorSize` 对任何 `array(...)`、`map(...)` 构造器都直接返回元素个数。Spark 3.5.2
和 4.2.0 只在 `ConstantFolding` 的规则里折叠:

```scala
case Size(c: CreateArray | CreateMap, _) if c.children.forall(hasNoSideEffect) => Literal(...)
```

键或值里只要有一个可能抛错的计算表达式(如 `d + 0`),Spark 就照常建 map,重复键报 `DUPLICATED_MAP_KEY`;SR 仍返回个数。

## 2 范围

- 只改 Spark 方言的 `size`/`cardinality` 对构造器的折叠条件，与 Spark 的 `hasNoSideEffect` 一致:列引用、常量、非 ANSI 下的
  CAST(子节点也满足)、确定性且不会抛错的表达式(子节点也满足)。具体哪些 SR 表达式算"不会抛错",以 Spark 源码里实现
  `NoThrow` 的表达式为准，拿不准的一律不折叠(不折叠时结果仍正确，只是多建一次构造器;折叠错了才是缺陷)。
- 不折叠时走现有路径：数组照常建再取 size;map 走 Spark 方言的 map 构造(重复键按 `spark.sql.mapKeyDedupPolicy`
  的现有处理，第 15、16 批已对齐),再取 size。
- ANSI 开、关两种情况都要覆盖;3.5 与 4.2 规则相同(audit-b22 第 12 节已核对源码)。
- 原生方言不动。

## 3 第 1 步：调查 + 实现(合在一次，审计代理做)

1. 读 Spark 3.5.2、4.2.0 源码确认 `hasNoSideEffect` 与 `NoThrow` 的范围，列出 SR 侧对应的判定(表达式类 → 是否算无副作用)。
2. 改 `constructorSize`;FE 单测覆盖：列、常量、CAST、`d + 0`、函数调用、嵌套构造器、ANSI 开关。
3. test/sql 新用例 `test_spark_b24_size_constructor`(T 里写期望),harness 探针补进现有 `b16_size_constructor` 所在组或新建
   `b24_size_constructor.sql`;撤改脚本 `plan-audit/toggle-fixes-w.py`(W1…);cycle.sh 若需要改则改;docs/en 相关段落。
4. 产出 `audit-b24.md`:Spark 侧规则与源码位置、SR 侧判定表、改动明细、实施者清单(构建名 b24fix,停在拆分提交前)、
   拆分提交建议。

## 4 交接前先实测预期(README「减少返工」第 1 条，本批起执行)

- Spark 侧期望用本机 spark-sql 实测(命令见 `audit-b22.md` 附录 A),3.5 与 4.2 各跑。
- 不依赖新代码的 SR 行(原生对照、Spark 方言现状)用本机 mysql 连 200.100.152.126:9030 实测，在临时库里建表、用完删库。
- 依赖新代码、本机测不了的期望，在 audit 里标"未实测"。
- T 文件不写 `--` 注释行以外会被测试框架误读的内容;Java 改动自查 checkstyle 常见项(未用 import、重复 javadoc、行长、
  import 顺序)。

## 5 约束

不编译、不提交、不碰 hpdev;集群只读(临时库除外，用完删);报告与回报一律用中文。

## 6 人定(2026-12-17)

审计代理的第一版(解析期判定，见 `audit-b24.md`)在"拿不准"时不折叠，会让 ANSI 下列旁边有其他类型常量、多段列名、
`current_date()`/`coalesce` 等情况在键重复或为 NULL 时报错(Spark 返回个数),b16 两个探针随之不一致。人在三个方案里选了
**"分析期按真实类型精确判断"**:判定挪到分析期，拿到列的真实类型、已解析的列引用与函数后再按 Spark 的 hasNoSideEffect、
NullPropagation 与常量折叠顺序判断，目标是消掉 D1–D4、D6、D7;D5(子查询列被 CollapseProject 并入)若仍做不到，单列为已知
差异。现有 b16 探针必须保持一致，不加 allowlist。`golden/function_status.csv` 的 size 行说明同步更新(需求负责人定)。

人再定(2026-12-17,返工后):剩余差异**都接受为已知差异**,即 `audit-b24.md` 13.5 的 D5(子查询/视图计算列被 CollapseProject
并入)与第 2 条的小差异(列旁边可常量折叠的函数、ANSI 下字符串常量的 CAST、lambda 里的 size、解析后被复制的 size 调用)。
