# 第 5a 批搬家清单 · 流水线 S3(FE ExpressionAnalyzer 简单项)

2026-11-15 写，所有行号都是 HEAD `cfdbe59aff5` 上的行号。依据是 `batch5a-isolation.md` 的 §1.3、§2.3、§4、§9,以及 `audit-b5a-hooks.md` 的 §1(钩子签名以 §1 为准;R1–R6 优先于施工说明)。工作树为 `/home/app/workspaces/starrocks/sr-worktrees/port41`,下文的相对路径都从这里算起。

本清单里的每一步，都已经在 scratchpad 的 HEAD 副本上演练过：锚点全部命中，改完后行长不超过 130,没有残留引用。没有编译。

记号:
- `EA` = `fe/fe-core/src/main/java/com/starrocks/sql/analyzer/ExpressionAnalyzer.java`
- `SP` = `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark`

## 0. 总览

| 项 | 类 | 本流水线做什么 | 提交(§4) |
|---|---|---|---|
| F13c | a | **不做**(R2)。三个方法已经并入 `SparkDialectHooks.beforeVisit/afterVisit`,WP3 由审计代理从 EA 删掉 | — |
| F13d | b(已就位) | 8 处调用改成调 `SparkExpressionAnalysis.analyzeX(...)`,门控行不动 | 1 |
| F13f | a | EA 887-1298 整块搬进新类 `SP/SparkExpressionAnalysis.java`;删掉 EA 里因此不再使用的 3 个 import | 1 |
| F13g | b | **S3 不做，待对齐**。调用点要用 F13k 的 `sparkBridge(...)`,这个工厂由审计代理在 WP3 才建，S3 单独做会编译不过。目标代码见 §6,接线归审计代理 | 3 |
| F13l | b | 2048-2051 恢复成基线的一行;2055-2061 改成一行 `SparkAggregateAnalysis.checkCollect(...)`;新建 `SP/SparkAggregateAnalysis.java` | 3 |
| F13m | b | 2088-2095 改成 `SparkDialectHooks.decorateMessage(...)`,共 3 行 | 3 |
| F13n | b | 2303-2312 改成一行 `SparkDialectHooks.beforeAnalytic(node);` | 3 |

审计代理负责、本流水线**不碰**的位置(HEAD 行号 → S3 改完后的行号):

| 项 | HEAD | S3 改完后 | 说明 |
|---|---|---|---|
| F13b | EA 450-492(`bottomUpAnalyze` 的 Spark 分支;子节点替换循环 450-456 属于 F13a) | 449-492(在 F13f 删除段上方，行号不变) | 不动 |
| F13c | EA 494-543(`sparkFallback`、`rewriteAfterAnalyze`、`rewriteSparkStructSubscript`) | 494-543 | 不动，WP3 由审计代理删掉 |
| F13e | EA 721-816(`visitCollectionElementExpr`) | 721-816 | 不动 |
| F13j | EA 1717-1771 | 1305-1359 | **只改 1721 这一行**(F13d 的调用改名，否则 F13f 搬走后编译不过)。1747、1755 两处 `FunctionAnalyzer.getPinnedSparkFunction/bindPinnedSparkDecimalArgs` 不动，F15d 的改名归 S4(见 §8 第 3 条) |
| F13k | EA 1781-1825(`isCollectSetWithDedupNan`、`sparkRewriteContext`、`analyzeTree`) | 1369-1413 | 不动。F13l 做完后，Visitor 里的 `isCollectSetWithDedupNan` 不再被调用(未使用的 private 方法,javac 不报错),WP3 由审计代理删掉 |

## 1. 改动的全部文件

| 文件 | 动作 |
|---|---|
| `EA` | 修改:+17 / −452(演练结果，见 §7 第 1 条) |
| `SP/SparkExpressionAnalysis.java` | 新建,469 行 |
| `SP/SparkAggregateAnalysis.java` | 新建(只含 `checkCollect`;和 S4 的 F15c 同名文件，见 §8 第 2 条) |

只读依赖:`SP/SparkDialectHooks.java`(审计代理已经放在工作树里，未跟踪)。S3 调用其中的 `decorateMessage`、`beforeAnalytic`、`isCollectSetWithDedupNan`。

## 2. 执行顺序

1. 先建两个新文件(§3、§4.1)。
2. 再改 EA,**从文件底部往上**,严格按 §4 的顺序:2303 → 2243 → 2088 → 2055 → 2048 → 1721 → 1403 → 1364 → 1340 → 1302 → 887-1298 → 661 → 629 → import。每步都以"原文锚点"为准，行号只作参考。
3. 分两段留补丁，方便需求负责人拆提交:
   - 先只做提交 1 的部分:§3、§4.6–§4.11 里标了"提交 1"的步骤，以及 §4.12 的 `SparkExpressionAnalysis` import。做完运行 `git diff > /tmp/claude-1026/-home-app-workspaces-onedata-platform/6cae51dc-9fd1-4a7d-b713-b04c174d76e5/scratchpad/s3-wp1.patch`,新文件另外复制一份。
   - 再做提交 3 的部分(§4.1–§4.5,以及 `SparkAggregateAnalysis`、`SparkDialectHooks` 两个 import)。
   - 如果嫌分两段麻烦，也可以一次改完，最后在报告里写明哪些 hunk 属于提交 3。不 commit。
4. 跑 §7 的验证命令和 §9 的编译命令。

## 3. F13f(a,提交 1):整块搬进 `SparkExpressionAnalysis`

**源**:`EA` 第 887-1298 行，都在 `Visitor` 内部，共 412 行，包括:
- 887 行的段落注释;
- 889-1297 行，从 `analyzeSparkArithmetic` 到 `sparkDataDiffTypes` 的 21 个方法;
- 1298 行的空行。

- 起始行(887),逐字:`        // ------------------------------------------------ Spark type coercion (phase 2, T2)`
- 889 行，逐字:`        /**`
- 结束行(1296-1297),逐字:
  ```
                      types.stream().map(Visitor::sparkTypeName).collect(Collectors.joining(", ")));
          }
  ```
- 1298 行是空行;1299 行是 `        @Override`,它属于 `visitCompoundPredicate`,保留。

**目标**:新建 `SP/SparkExpressionAnalysis.java`。文件由三部分组成:§3.1 的骨架(59 行，原样写入，最后一行是空行)、§3.2 管道生成的正文(409 行)、最后一行 `}`。

### 3.1 骨架(逐字)

```java
// Copyright 2021-present StarRocks, Inc. All rights reserved.
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     https://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.starrocks.connector.parser.spark;

import com.google.common.collect.Lists;
import com.starrocks.catalog.Function;
import com.starrocks.connector.parser.spark.function.SparkFunctionRewriter;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.ArrayExpr;
import com.starrocks.sql.ast.expression.BinaryPredicate;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.CaseExpr;
import com.starrocks.sql.ast.expression.CompoundPredicate;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.ExprUtils;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.InPredicate;
import com.starrocks.sql.ast.expression.MapExpr;
import com.starrocks.sql.ast.expression.Subquery;
import com.starrocks.type.ArrayType;
import com.starrocks.type.BooleanType;
import com.starrocks.type.DateType;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.MapType;
import com.starrocks.type.NullType;
import com.starrocks.type.Type;
import com.starrocks.type.VarcharType;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The Spark type coercion of the expression analysis (phase 2, T2), moved verbatim out of
 * {@code ExpressionAnalyzer.Visitor} in batch 5a (batch5a-isolation.md F13f). The native visitor calls the
 * {@code analyze*} entry points behind its {@code SparkSemantics.of(node) != null} gates (F13d); none of these
 * methods reads the visitor state.
 */
public final class SparkExpressionAnalysis {

    private SparkExpressionAnalysis() {
    }

```

- `SparkSemantics`、`SparkTypeCoercion` 和本类在同一个包里，不需要 import。
- `SparkFunctionRewriter` 只在 javadoc 的 `{@link}` 里用到，import 要保留，否则 javadoc 链接解析不了。
- 887 行的段落注释不进新类，类的 javadoc 已经替代了它。

### 3.2 生成正文并组装(在工作树根目录执行)

```bash
cd /home/app/workspaces/starrocks/sr-worktrees/port41
EA=fe/fe-core/src/main/java/com/starrocks/sql/analyzer/ExpressionAnalyzer.java
NEW=fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkExpressionAnalysis.java
# 先把 §3.1 的骨架原样存成 /tmp/claude-1026/-home-app-workspaces-onedata-platform/6cae51dc-9fd1-4a7d-b713-b04c174d76e5/scratchpad/s3-head.txt(59 行,最后一行是空行)
{ cat /tmp/claude-1026/-home-app-workspaces-onedata-platform/6cae51dc-9fd1-4a7d-b713-b04c174d76e5/scratchpad/s3-head.txt
  git show cfdbe59aff5:$EA | sed -n '889,1297p' | sed 's/^    //' | sed \
    -e 's/^    private void analyzeSparkArithmetic(/    public static void analyzeArithmetic(/' \
    -e 's/^    private void analyzeSparkComparison(/    public static void analyzeComparison(/' \
    -e 's/^    private void analyzeSparkInPredicate(/    public static void analyzeInPredicate(/' \
    -e 's/^    private void analyzeSparkCompoundPredicate(/    public static void analyzeCompoundPredicate(/' \
    -e 's/^    private void analyzeSparkFunctionArguments(/    public static void analyzeFunctionArguments(/' \
    -e 's/^    private void analyzeSparkArray(/    public static void analyzeArray(/' \
    -e 's/^    private void analyzeSparkMap(/    public static void analyzeMap(/' \
    -e 's/^    private void analyzeSparkCaseWhenResult(/    public static void analyzeCaseWhenResult(/' \
    -e 's/^    private void analyzeSpark/    private static void analyzeSpark/' \
    -e 's/Visitor::sparkTypeName/SparkExpressionAnalysis::sparkTypeName/' \
    -e 's/{@link #visitArrayExpr}/{@code ExpressionAnalyzer.Visitor#visitArrayExpr}/' \
    -e 's/{@link #visitCaseWhenExpr}/{@code ExpressionAnalyzer.Visitor#visitCaseWhenExpr}/'
  echo '}'
} > $NEW
wc -l $NEW   # 期望 469
```

### 3.3 机械替换清单(管道里已经包含，逐条列出)

整块先去掉 4 个空格的缩进，因为原来是 `Visitor` 的成员，现在是顶层类的成员。

| HEAD 行 | 原文 | 改成 | 原因 |
|---|---|---|---|
| 895 | `private void analyzeSparkArithmetic(ArithmeticExpr node) {` | `public static void analyzeArithmetic(ArithmeticExpr node) {` | 入口;改名按 §4 示例 |
| 963 | `private void analyzeSparkComparison(BinaryPredicate node) {` | `public static void analyzeComparison(...)` | 入口 |
| 996 | `private void analyzeSparkInPredicate(InPredicate node, SparkSemantics semantics) {` | `public static void analyzeInPredicate(...)` | 入口 |
| 1042 | `private void analyzeSparkCompoundPredicate(CompoundPredicate node) {` | `public static void analyzeCompoundPredicate(...)` | 入口 |
| 1072 | `private void analyzeSparkFunctionArguments(FunctionCallExpr node) {` | `public static void analyzeFunctionArguments(...)` | 入口;名字是契约 §1.1 定的，WP3 的 `rewriteFunctionCall` 会转调它 |
| 1183 | `private void analyzeSparkArray(ArrayExpr node) {` | `public static void analyzeArray(...)` | 入口 |
| 1201 | `private void analyzeSparkMap(MapExpr node) {` | `public static void analyzeMap(...)` | 入口 |
| 1234 | `private void analyzeSparkCaseWhenResult(CaseExpr node, int start, int end, Expr elseExpr) {` | `public static void analyzeCaseWhenResult(...)` | 入口 |
| 1102、1118、1127、1144、1165 | `private void analyzeSparkCoalesce/Abs/If/Concat/DateArithmetic(` | `private static void analyzeSpark...(`,不改名 | 只在类内调用，保留原名可以少改调用行 |
| 1181 | `{@link #visitArrayExpr}` | `{@code ExpressionAnalyzer.Visitor#visitArrayExpr}` | 原链接指向 Visitor 的方法，搬走后解析不了 |
| 1232 | `{@link #visitCaseWhenExpr}` | `{@code ExpressionAnalyzer.Visitor#visitCaseWhenExpr}` | 同上 |
| 1296 | `Visitor::sparkTypeName` | `SparkExpressionAnalysis::sparkTypeName` | 方法所在类变了 |

`sparkCastToBigint`、`sparkCast`、`sparkTypeName`、`sparkBinaryOpDiffTypes`、`sparkBinaryOpWrongType`、`sparkDataDiffTypes` 原来就是 `private static`,保持不动。块内没有访问 `session`、`analyzeState`,也没有调用 `visit(`,已用 grep 核对。

**源处留下什么**:EA 887-1298 整段删除。删除后 886 行(空行)的下一行就是 `        @Override` / `public Void visitCompoundPredicate`,和基线一致。

**配套改动**:F13d 的 8 处调用改名(§4.6–§4.11),以及 §4.12 的 import 调整。

## 4. `ExpressionAnalyzer.java` 的逐处修改(从底部往上)

缩进以空格计，代码块中的缩进就是逐字缩进。

### 4.1 F13n(b,提交 3)· HEAD 2303-2312

起始锚点(2303):`            if (node.getFnCall().getFn() == null`
结束锚点(2312):`            }`。它的下一行 2313 是 `            visit(node.getFnCall(), context);`,保留。

整段 10 行替换成:
```java
            SparkDialectHooks.beforeAnalytic(node);
```
等价性：契约 §1.3 F13n 已论证。门控收在钩子内部，原生方言不会调用 `syncWithChildren`。

### 4.2 F13d(提交 1)· HEAD 2243

原文:`                analyzeSparkCaseWhenResult(node, start, end, elseExpr);`
改成:`                SparkExpressionAnalysis.analyzeCaseWhenResult(node, start, end, elseExpr);`
2242 行和 2244 行的门控 `if (SparkSemantics.of(node) != null) {` / `}` 不动。

### 4.3 F13m(b,提交 3)· HEAD 2088-2095

起始锚点(2088):`                            String message = "named_struct contains duplicate subfield name: "`
结束锚点(2095):`                            throw new SemanticException(message, node.getPos());`

8 行替换成 3 行:
```java
                            throw new SemanticException(SparkDialectHooks.decorateMessage(node,
                                    "named_struct contains duplicate subfield name: " + name + " at " + (i + 1) + "-th input"),
                                    node.getPos());
```
消息文本和基线逐字相同。第 2 行 125 列，没有超过 130。

### 4.4 F13l 第二段(b,提交 3)· HEAD 2055-2061

起始锚点(2055):`                    // Spark collect_list/collect_set do not support ORDER BY, and the native implementation`
结束锚点(2061):`                    }`。它的下一行 2062 是 `                    for (int i = start; i < argumentTypes.length; ++i) {`,保留。

7 行替换成:
```java
                    SparkAggregateAnalysis.checkCollect(fnName, node, start);
```

### 4.5 F13l 第一段(b,提交 3)· HEAD 2048-2051

原文 4 行，逐字:
```java
                    } else if ((fnName.equals(FunctionSet.ARRAY_AGG) ||
                                fnName.equals(FunctionSet.SPARK_COLLECT_LIST) ||
                                fnName.equals(FunctionSet.SPARK_COLLECT_SET)) && start != 1 &&
                               !isCollectSetWithDedupNan(fnName, start, node)) {
```
替换成基线原文 1 行:
```java
                    } else if (fnName.equals(FunctionSet.ARRAY_AGG) && start != 1) {
```
2052-2054 行(`throw ... exact one output ...` 和 `}`)不动。2033-2034 行的两个 `case FunctionSet.SPARK_COLLECT_*:` 标签留在原生，属于 (c)。

等价性:
- 对 `ARRAY_AGG`,`isCollectSetWithDedupNan` 的第一个比较 `fnName.equals(SPARK_COLLECT_SET)` 为假，所以 HEAD 的条件就是基线的 `start != 1`;
- 对 `GROUP_CONCAT`,走的是前一个分支，不受影响;
- 对两个 Spark 名字，先检查"恰好一个输出表达式"，再检查 ORDER BY,顺序和 HEAD 相同，都在 `checkCollect` 里。

### 4.6 F13d(提交 1)· HEAD 1721(位于 F13j 区段内，只改这一行)

原文:`                analyzeSparkFunctionArguments(node);`
改成:`                SparkExpressionAnalysis.analyzeFunctionArguments(node);`

### 4.7 F13g:S3 不做

HEAD 1533-1541 保持原样，见 §6。

### 4.8 F13d(提交 1)· HEAD 1403

`                analyzeSparkInPredicate(node, sparkSemantics);` → `                SparkExpressionAnalysis.analyzeInPredicate(node, sparkSemantics);`

### 4.9 F13d(提交 1)· HEAD 1364、1340、1302

- 1364:`                analyzeSparkArithmetic(node);` → `                SparkExpressionAnalysis.analyzeArithmetic(node);`
- 1340:`                analyzeSparkComparison(node);` → `                SparkExpressionAnalysis.analyzeComparison(node);`
- 1302:`                analyzeSparkCompoundPredicate(node);` → `                SparkExpressionAnalysis.analyzeCompoundPredicate(node);`

### 4.10 F13f(提交 1)· 删除 HEAD 887-1298

见 §3。

### 4.11 F13d(提交 1)· HEAD 661、629

- 661:`                analyzeSparkMap(node);` → `                SparkExpressionAnalysis.analyzeMap(node);`
- 629:`                analyzeSparkArray(node);` → `                SparkExpressionAnalysis.analyzeArray(node);`

### 4.12 import(最后做)

删除 3 行，F13f 搬走后这三个 import 不再使用，已用 grep 核对:
- 138:`import java.util.Locale;`
- 63:`import com.starrocks.sql.ast.expression.BinaryType;`
- 43:`import com.starrocks.connector.parser.spark.SparkTypeCoercion;`。1199 行附近剩下的 `SparkTypeCoercion#castTo` 只出现在 `//` 注释里，不需要 import。

在 42 行 `import com.starrocks.connector.parser.spark.SparkSemantics;` 之前插入下面 3 行，按字母序:
```java
import com.starrocks.connector.parser.spark.SparkAggregateAnalysis;     // 提交 3
import com.starrocks.connector.parser.spark.SparkDialectHooks;          // 提交 3
import com.starrocks.connector.parser.spark.SparkExpressionAnalysis;    // 提交 1
```
行尾的注释不要写进代码。

其余 import 保持不动，它们在 F13b、F13e、F13j、F13k 区段里还有引用，WP3 由审计代理清理:`SparkSemantics`、`SparkFunctionAlignment`、`SparkFunctionRewriter`、`BoolLiteral`、`Optional` 等。

## 5. F13l 的新文件 `SP/SparkAggregateAnalysis.java`(提交 3)

**目标**:新建。签名按契约 §1.4:`checkCollect(fnName, node, start)`,内部调 `SparkDialectHooks.isCollectSetWithDedupNan`,不另外复制一份。完整文件，逐字:

```java
// Copyright 2021-present StarRocks, Inc. All rights reserved.
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     https://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.starrocks.connector.parser.spark;

import com.starrocks.catalog.FunctionSet;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.expression.FunctionCallExpr;

/**
 * The Spark checks of the aggregate analysis (batch5a-isolation.md F13l, F15c). The native analyzers call these
 * methods unconditionally; each one returns at once for a function name that is not a Spark aggregate.
 */
public final class SparkAggregateAnalysis {

    private SparkAggregateAnalysis() {
    }

    /**
     * The argument checks of spark_collect_list/spark_collect_set in {@code ExpressionAnalyzer.Visitor}'s aggregate
     * check (former ExpressionAnalyzer HEAD cfdbe59aff5 lines 2048-2061): exactly one collected value, except the
     * constant dedup_nan BOOLEAN of spark_collect_set, and no ORDER BY.
     *
     * @param start the index of the first ORDER BY argument ({@code argumentTypes.length - orderByElemNum})
     */
    public static void checkCollect(String fnName, FunctionCallExpr node, int start) {
        if (!fnName.equals(FunctionSet.SPARK_COLLECT_LIST) && !fnName.equals(FunctionSet.SPARK_COLLECT_SET)) {
            return;
        }
        if (start != 1 && !SparkDialectHooks.isCollectSetWithDedupNan(fnName, start, node)) {
            throw new SemanticException(fnName + " should have exact one output expressions before" +
                    " [ORDER BY]", node.getPos());
        }
        // Spark collect_list/collect_set do not support ORDER BY, and the native implementation
        // would otherwise treat the ordering expressions as additional collected values.
        if (node.getParams().getOrderByElemNum() > 0) {
            throw new SemanticException(fnName + " does not support [ORDER BY]", node.getPos());
        }
    }
}
```

两条 `throw` 的消息和注释是从 HEAD 2052-2053、2055-2056、2060 行逐字搬来的。

如果 S4 已经先建了这个文件(F15c),就不新建，把上面的 `checkCollect` 方法(含 javadoc)插到 `private SparkAggregateAnalysis() {` 构造函数的 `}` 之后，import 按需合并。

## 6. F13g:目标代码(S3 不做，待对齐)

位置在 HEAD 1533-1541,起止锚点:
- 起始:`            SparkSemantics likeSemantics = SparkSemantics.of(node);`
- 结束:`            }`。它的下一行 1542 是空行，再下一行 1543 是 `            Type type1 = node.getChild(0).getType();`。

按契约 §1.3 F13g,替换成:
```java
            if (node.getDialectContext() != null) {
                SparkDialectHooks.analyzeLike(node, sparkBridge(scope, null));
            }
```

`sparkBridge(Scope, UnaryOperator<Expr>)` 是 F13k 的工厂，WP3 才由审计代理加进 Visitor。所以这一项应和 F13k 一起由审计代理接线;如果仍由 S3 做，只能排在审计代理的 F13k 之后。

## 7. 验证(都在工作树根目录执行)

```bash
cd /home/app/workspaces/starrocks/sr-worktrees/port41
EA=fe/fe-core/src/main/java/com/starrocks/sql/analyzer/ExpressionAnalyzer.java
SP=fe/fe-core/src/main/java/com/starrocks/connector/parser/spark
```

1. EA 的规模。期望输出 `17	452	...`;如果 F13g 也做了，则是 `20	461`。
   ```bash
   git diff --numstat cfdbe59aff5 -- $EA
   ```
2. EA 新增的行只有下面这些。期望恰好 17 行:3 行 import、8 行 `SparkExpressionAnalysis.analyze*`、1 行基线的 `} else if (fnName.equals(FunctionSet.ARRAY_AGG) && start != 1) {`、1 行 `checkCollect`、3 行 F13m、1 行 `beforeAnalytic`。
   ```bash
   git diff -U0 cfdbe59aff5 -- $EA | grep '^+[^+]'
   ```
3. EA 里没有残留:
   ```bash
   grep -n 'analyzeSpark\|Visitor::sparkTypeName\|SparkTypeCoercion;\|import java.util.Locale;\|ast.expression.BinaryType;' $EA   # 期望无输出
   grep -n 'isCollectSetWithDedupNan' $EA   # 期望只剩 Visitor 里的声明一处(HEAD 1783 → 新 1371),WP3 删
   ```
4. 新类的正文和原段逐字一致，只差机械替换。期望输出 16 组 `NcN`,依次为 7、75、108、154、184、214、230、239、256、277、293、295、313、344、346、408,正好是 §3.3 表里的 16 行。
   ```bash
   diff <(git show cfdbe59aff5:$EA | sed -n '889,1297p' | sed 's/^    //') <(sed -n '60,468p' $SP/SparkExpressionAnalysis.java)
   ```
5. 和基线比，聚合检查和 `visitAnalyticExpr` 已经回到基线。期望 `GROUP_CONCAT`…`NAMED_STRUCT` 一段只差两个 `case` 标签和一行 `checkCollect`;`visitAnalyticExpr` 只差一行 `beforeAnalytic`。
   ```bash
   diff <(git show 19dcb0cfb24:$EA | sed -n '/case FunctionSet.GROUP_CONCAT:/,/case FunctionSet.NAMED_STRUCT/p') \
        <(sed -n '/case FunctionSet.GROUP_CONCAT:/,/case FunctionSet.NAMED_STRUCT/p' $EA)
   git diff --numstat 19dcb0cfb24 -- $EA   # 演练结果:333 29(HEAD 是 769 30)
   ```
6. 看移动着色。新文件未跟踪，要先用 intent-to-add 登记;这只改 index,不 commit。
   ```bash
   git add -N $SP/SparkExpressionAnalysis.java $SP/SparkAggregateAnalysis.java
   git diff --color-moved=zebra --color-moved-ws=allow-indentation-change cfdbe59aff5 -- $EA $SP/SparkExpressionAnalysis.java $SP/SparkAggregateAnalysis.java
   ```
   期望 887-1298 的 `-` 和新类正文的 `+` 都着"移动"色;未着色的只剩第 2 条的 17 行、§3.3 的 16 行、两个新文件的骨架，以及 `checkCollect` 方法体(它不是整段平移，而是由两段条件重组成的)。
7. 行长:
   ```bash
   awk 'length>130{print FILENAME":"FNR}' $EA $SP/SparkExpressionAnalysis.java $SP/SparkAggregateAnalysis.java   # 期望无输出
   ```

## 8. 待与契约或需求负责人核对的事

1. **F13g 的归属**:F13g 依赖 F13k 的 `sparkBridge`,S3 单独做会编译不过。推荐改由审计代理在 WP3 和 F13k 一起接线(目标代码见 §6)。另外，契约 §1.8 写的是"WP3 接上 F13b/e/g/j/k/m/n 的调用点"，而本简报把 m、n 派给了 S3。按本清单,S3 做 m、n、l(它们不依赖 bridge),需要转告审计代理不要重做。
2. **`SparkAggregateAnalysis.java` 两条流水线都要新建**:S3 的 F13l `checkCollect` 和 S4 的 F15c `rectifyCollect`、`rectifyPercentileApprox` 都在这个文件里，并行建会产生 add/add 冲突。推荐由一方建文件，另一方在合入时追加方法(冲突是纯机械的，取两边方法的并集)。如果想完全避免冲突，可以把 `checkCollect` 改放进 `SparkExpressionAnalysis`,但这和契约 §1.4 的名字不同，要通知审计代理。
3. **EA 1747、1755(F15d 的调用点)**:S4 把 `getPinnedSparkFunction`、`bindPinnedSparkDecimalArgs` 搬进 `SparkFunctionResolution` 之后，EA 里这两行要改名。S3 不碰它们，否则 S3 单独编译会失败。这两行离 S3 最近的 hunk(1721)有 26 行,git 合并不会冲突;但 S4 的清单里要写明它改 EA 这两行。
4. **F13f 改名的范围**:只给 8 个入口改名(去掉 `Spark` 前缀，加上 `public static`)。5 个类内私有方法保留 `analyzeSpark*` 原名，只加 `static`,这样移动着色最多。如果需求负责人希望统一去掉前缀，要多改 5 个声明和 5 个调用行。契约 §1.1 只固定了 `analyzeFunctionArguments` 这一个名字，其余 7 个入口名需要审计代理确认 WP3 不依赖它们(目前只在 F13d 的调用点用到)。
5. **SparkDialectHooks.java 能否编译**:S3 的提交 3 部分调用了 `decorateMessage`、`beforeAnalytic`、`isCollectSetWithDedupNan`,三个方法都已经有方法体。S3 单独编译时会连带编译这个未跟踪文件(它引用 `SparkRaisingFunctions.skipConditionalReuse`、`ExecPlan.getConnectContext` 等)。如果这个文件编译不过，不归 S3,回报给审计代理。

## 9. 单独编译(只写命令，本清单没有执行)

```bash
cd /home/app/workspaces/starrocks/sr-worktrees/port41/fe
mvn -o -pl fe-core compile -Dcheckstyle.skip
```
