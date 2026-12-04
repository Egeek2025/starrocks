# 第 5a 批搬家清单：总览与对齐记录(需求负责人)

- 基点:HEAD `cfdbe59aff5`,标签 `spark-p2-b34-done`。契约见 `audit-b5a-hooks.md` §1。
- 5 条流水线的清单是 `move-5a-S1.md` 到 `move-5a-S5.md`,文件归属互不重叠。

## 对齐记录
- S2 新建的 `spark_native_math_functions.cpp` 由 S1 登记进 CMake,登记在第 95 行之后。
- S2 有两处是复制，不是移动:B14 的宏和结构体放进匿名命名空间;B17 的 `split_index` 复制一份，改名为 `spark_split_index`。审查时按"允许的复制"处理。
- S3:
  - F13c 不在 WP1 做(R2);
  - F13g 依赖 F13k 的 `sparkBridge`,交审计代理在 WP3 接线;
  - F13l、F13m、F13n 由 S3 做，审计代理不重做;
  - F13f 新增的 7 个入口名由 S3 自定，审计代理在 WP3 复核。
- `SparkAggregateAnalysis.java` 归 S3 新建。S4 的 F15c 换一个新类名，避免 add/add 冲突。
- EA 1747、1755 两处是 F15d 的调用点，归 S4。
- F18b 按人的决定只对 Spark 生效，归 S4(见 batch5a §9)。
- S1:
  - B3c 放进新文件 `agg/spark_collect_set.h`,不放进 `spark_dialect_kernels.h`。后者必须保持不依赖 StarRocks,harness 要单独用 g++ 编译它。同意。
  - B3b 的行号在 WP1 之后变为 657-665(HEAD 上是 656-664),审计代理做 WP2 时以这个为准。
  - G2b 实际是 147 条，施工说明写的 156 条不对，以清单为准。
  - CMake:`spark_native_math_functions.cpp` 随提交 1 登记;WP2 的三个 .cpp 随提交 2 登记。
- S4(清单 §13 的 A1–A6,均按推荐处理):
  - A1:新加 `bindAnalysis`,`bind` 不改，以免别名标志进入 Spark 规划和鉴权;
  - A2:契约 §1.4 里 F15c 的类名改成 `SparkFunctionResolution`,S4 不新建 `SparkAggregateAnalysis`;
  - A3:F12c 的 `handles` 只比较 `spark_` 前缀，由审计代理在 WP3 复核;
  - A4:F12b 和 F12c 都进提交 1(按调整后的拆分，搬家和简单钩子合成一个提交);
  - A5:collect_set 去重那一行恢复基线写法，后面加一行钩子;
  - A6:F18b 按会话方言判断，判据与 D2 相同。
- S5:
  1. F4d 改用 `Consumer<AggregateFunction>`,施工说明里写的是 `Consumer<Function>`,那样会漏注册组合子。同意清单的写法。
  2. F4b:在读取点 `isNotAlwaysNullResultWithNullParamFunctions` 里加一行 `|| SparkFunctionNames.NULL_ARG_NO_FOLD.contains(...)`,不用 `.addAll`。同意。
  3. **`SparkCaseInsensitiveNames.java` 由 S4、S5 共用**。规定 S5 先改，S4 后改。S4 的方法和 import 要在 S5 改完的版本上合并：新方法放在类的末尾，import 去重。执行时这个文件不能两条流水线同时改。
  4. F1-T 改用 `isRelationAliasCaseInsensitive()` 区分 Trino 语句，由审计代理在 WP3 修订契约 §1.5。
  5. F42a 在新类里复制字面量 `"Type check failed."`,原生的 `TypeChecker.PREFIX` 可见性不改。
  6. `CallOperator.java:58` 注释里的类名，归 S5 一并改掉，只改这一行注释。
  7. F31 搬走后，扫描守卫会漏掉新类。在 5a 补一个**新**测试：同样的"double/float 转字符串不在前端折叠"断言，扫描 `SparkConstantFunctions`。归 S5,现有测试不改。

## 执行顺序
1. 5 条流水线同时开工，每条一个执行者，全部在 port41 主工作树里改。各自只碰自己清单列出的文件;唯一例外是 S4 改 `SparkCaseInsensitiveNames.java` 要等 S5 改完这个文件。执行者不编译。
2. 5 条都改完之后，实施者一次性编译 FE 和 BE,跑清单里的验证命令和测试，再由需求负责人审查。
3. 然后审计代理在这个基础上做 WP2(BE 疑难钩子，含 B3b,行号 657-665)和 WP3(FE 疑难钩子 F13b/e/g/j/k,复核 A3、F13f 入口名、F1-T)。
4. 最后做 WP4(解法 A)和 VALUES 探针。

## 提交拆分(按并行做法调整，原 §4 的 1–3 合并了两项)
1. `[Refactor] Move the Spark dialect code out of the native backend and frontend files`:5 条流水线的全部改动(搬家加简单钩子)，包括 D2、F18b 和新增的两个单测;
2. `[Refactor] Route the Spark conditional evaluation and array access through backend hooks`:WP2;
3. `[Refactor] Route the remaining Spark analysis through SparkDialectHooks in the frontend`:WP3;
4. 解法 A;
5. VALUES 探针([Tool])。
