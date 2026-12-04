# 第 5a 批 搬家清单 S4:FE 其余 analyzer

清单作者:S4 清单代理，2026-11-15。只读代码写成，没有改源码、没有编译。依据：`batch5a-isolation.md` §1.3、§2.3、§9(含 F18b 一条),`audit-b5a-hooks.md` §1.1(R1–R6)、§1.3、§1.4、§1.7。行号全部是 HEAD `cfdbe59aff5` 上的行号。

本流水线 11 项:F11、F12b、F12c、F15c、F15d、F16a、F16b、F18b、F18e、F19b、F20。

## 0. 约定

所有命令在工作树根目录执行，先设好变量:

```bash
cd /home/app/workspaces/starrocks/sr-worktrees/port41
H=cfdbe59aff5
A=fe/fe-core/src/main/java/com/starrocks/sql/analyzer
SP=fe/fe-core/src/main/java/com/starrocks/connector/parser/spark
Q=fe/fe-core/src/main/java/com/starrocks/qe
```

- "逐字粘贴 HEAD 第 a–b 行"的意思：用 `git show $H:<文件> | sed -n 'a,bp'` 取出原文贴进去，不改一个字;注明"缩进 -N"的，整段每行去掉 N 个前导空格，别的不动。
- **同一文件内多处修改，一律从文件底部往上改**(每个文件的小节已经按从下到上排好序),这样上面各项的 HEAD 行号不会漂移。
- 新类都放在 `connector/parser/spark`,license 头统一用下面这段(和仓库现有文件一致):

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
```

- 提交归属(batch5a §4):(a) 项 F12b、F15d、F16a 进提交 1;其余 (b) 项进提交 3。F12c 和 F12b 改同一个新文件：提交 1 先建 `SparkDecimalFunctions` 只放两个集合(F12b),提交 3 再加方法(F12c)。如果需求负责人决定 S4 一次性落地再拆提交，按本清单顺序做完后用 `git add -p` 拆。
- 和施工说明、契约不同的地方，统一列在第 13 节"待对齐"。

## 1. 本流水线改动的全部文件

| 文件 | 状态 | 项 |
|---|---|---|
| `$A/Analyzer.java` | 改 | F11 |
| `$A/DecimalV3FunctionAnalyzer.java` | 改 | F12b、F12c |
| `$A/FunctionAnalyzer.java` | 改 | F15c、F15d |
| `$A/ExpressionAnalyzer.java` | 改 2 行 + 1 个 import(人定：归 S4,S3 不动这两处) | F15d 调用点 |
| `$A/InsertAnalyzer.java` | 改 | F16a、F16b |
| `$A/QueryAnalyzer.java` | 改 | F18b、F18e |
| `$A/SelectAnalyzer.java` | 改 | F19b |
| `$A/SetStmtAnalyzer.java` | 改 | F20 |
| `$SP/SparkCaseInsensitiveNames.java` | 改 | F11、F16a |
| `$SP/SparkOutputNaming.java` | 改 | F19b |
| `$SP/SparkTemporalClause.java` | 改(类改为 public) | F18b |
| `$Q/SparkConfMapper.java` | 改 | F20 |
| `$SP/SparkDecimalFunctions.java` | **新建** | F12b、F12c |
| `$SP/SparkFunctionResolution.java` | **新建** | F15d、F15c |
| `fe/fe-core/src/test/java/com/starrocks/connector/parser/trino/TrinoTemporalClauseBaselineTest.java` | **新建**(单测) | F18b |

不新建 `SparkAggregateAnalysis.java`:按主会话对齐，这个文件归 S3(F13l)。施工说明里 F15c 的 `SparkAggregateAnalysis.rectifyCollect/rectifyPercentileApprox` 改放进 `SparkFunctionResolution`(第 13 节 A2)。

S4 不碰 `SparkDialectHooks.java`(审计代理的文件),F18e 只调用它已有的 `pivotArguments`。

---

## 2. F11 — 类别 b — S4

### 源
- 文件:`$A/Analyzer.java`
- 行号:114(import)、201-218(方法)
- 起始行原文(202):`        // Relation aliases of a Spark statement are case-insensitive. The parser does not touch the session, so the`
- 结束行原文(217):`        }`(`finally` 块的右括号;218 是方法的 `    }`)
- 搬走的：别名标志的保存、设置、恢复(205-209、213-217)。

### 目标
`$SP/SparkCaseInsensitiveNames.java`(已有)。三处改动，**从下往上**:

**(1) 在 `bind` 方法之后(第 82 行 `    }` 之后、第 84 行 `    /** Whether lookups for the session` 之前)插入新方法:**

```java

    /**
     * The binding of {@code Analyzer.analyze}: for a statement parsed by the Spark dialect, relation aliases are
     * case-insensitive, and database and table names fall back to other cases as in {@link #bind}. The parser does
     * not touch the session, so both flags are bound here from the dialect that parsed the statement and restored
     * when the scope is closed. Statements of other dialects keep whatever the session already has (the Trino dialect
     * sets the alias flag while parsing).
     */
    public static Scope bindAnalysis(ConnectContext context, StatementBase statement) {
        if (context == null || statement.getParsedDialect() != ParsedDialect.SPARK) {
            return Scope.NOOP;
        }
        boolean bindNames = !SparkSemantics.of(context.getSessionVariable()).caseSensitive();
        boolean previousNames = context.isMetadataNameCaseInsensitive();
        boolean previousAlias = context.isRelationAliasCaseInsensitive();
        context.setRelationAliasCaseInSensitive(true);
        if (bindNames) {
            context.setMetadataNameCaseInsensitive(true);
        }
        return new Scope(context, bindNames, previousNames, true, previousAlias);
    }
```

**(2) `bind` 里第 81 行** `        return new Scope(context, previous);` 改为:

```java
        return new Scope(context, true, previous, false, false);
```

**(3) 第 48-66 行(`    /** Restores the session when closed. */` 到 Scope 类的 `    }`)整段替换为:**

```java
    /** Restores the session when closed. */
    public static final class Scope implements AutoCloseable {
        private static final Scope NOOP = new Scope(null, false, false, false, false);

        private final ConnectContext context;
        private final boolean restoreNames;
        private final boolean previous;
        private final boolean restoreAlias;
        private final boolean previousAlias;

        private Scope(ConnectContext context, boolean restoreNames, boolean previous, boolean restoreAlias,
                      boolean previousAlias) {
            this.context = context;
            this.restoreNames = restoreNames;
            this.previous = previous;
            this.restoreAlias = restoreAlias;
            this.previousAlias = previousAlias;
        }

        @Override
        public void close() {
            if (context == null) {
                return;
            }
            if (restoreNames) {
                context.setMetadataNameCaseInsensitive(previous);
            }
            if (restoreAlias) {
                context.setRelationAliasCaseInSensitive(previousAlias);
            }
        }
    }
```

### 源处留下什么
`Analyzer.java` 第 201-218 行整段替换为(基线那一行外面包 try-with-resources):

```java
    public static void analyze(StatementBase statement, ConnectContext context) {
        // Spark dialect: relation aliases, database and table names are case-insensitive (SparkCaseInsensitiveNames)
        try (SparkCaseInsensitiveNames.Scope ignored = SparkCaseInsensitiveNames.bindAnalysis(context, statement)) {
            GlobalStateMgr.getCurrentState().getAnalyzer().analyzerVisitor.visit(statement, context);
        }
    }
```

### 配套改动
- `Analyzer.java`:删第 114 行 `import com.starrocks.sql.ast.ParsedDialect;`(HEAD 里只在 205 行用到)。第 17 行 `SparkCaseInsensitiveNames` 的 import 保留。先改 201-218,再删 114。
- `SparkCaseInsensitiveNames.java`:import 不用加(`ParsedDialect`、`StatementBase`、`ConnectContext` 已有)。

### 等价说明(给评审)
- 非 Spark 语句和 `context == null`:返回 NOOP,和 HEAD 一样(HEAD 的 `bindSparkAlias` 为 false,`bind` 返回 NOOP)。
- Spark 语句：设置顺序是先别名、后名称;恢复顺序是先名称、后别名，和 HEAD 一样(HEAD 是 `close()` 先恢复名称,`finally` 再恢复别名)。`SparkSemantics.of` 放在任何设置之前：如果它抛异常，两边会话状态的净结果都不变。
- `spark_case_sensitive=true` 时只设别名、不动名称标志，和 HEAD 一样(HEAD 的 `bind` 返回 NOOP)。
- `bind` 的另外两个调用方(`PlannerMetaLocker:132`、`StatementPlanner:143`)行为不变：它们仍然只设名称标志。所以不能照施工说明把别名收进 `bind` 本身，理由见第 13 节 A1。
- `SparkSemanticsUsageTest` 的白名单按文件名放行 `SparkCaseInsensitiveNames.java`,新方法里的 `SparkSemantics.of(sessionVariable)` 不会触发它。

### 验证
```bash
git diff $H -- $A/Analyzer.java            # 只剩: 方法体 3 行改动 + 删掉 ParsedDialect import
grep -c "ParsedDialect\|setRelationAliasCaseInSensitive" $A/Analyzer.java    # 期望 0
git diff 19dcb0cfb24 -- $A/Analyzer.java   # 期望只有: +import SparkCaseInsensitiveNames、+注释 1 行、try 一行、右括号一行
grep -n "bindAnalysis\|new Scope(" $SP/SparkCaseInsensitiveNames.java
# 期望: NOOP 一处 5 参数、bind 里 (context, true, previous, false, false)、bindAnalysis 里 (context, bindNames, previousNames, true, previousAlias)
```

---

## 3. F12b — 类别 a — S4(提交 1)

### 源
- 文件:`$A/DecimalV3FunctionAnalyzer.java`
- 行号:109-120(109-119 是两个集合,120 是空行)
- 起始行原文(109):`    // Spark ceil/floor mapping (the functions are registered in gensrc/script/functions.py).`
- 结束行原文(119):`                    .add(FunctionSet.SPARK_DECIMAL_TO_INT).add(FunctionSet.SPARK_DECIMAL_TO_BIGINT).build();`
- 搬走的:`SPARK_CEIL_FLOOR_FUNCTIONS`、`SPARK_DECIMAL_TO_INTEGRAL_FUNCTIONS` 两个集合。

### 目标
新建 `$SP/SparkDecimalFunctions.java`,完整骨架如下;`<F12b>` 处逐字粘贴 HEAD 109-119(缩进不变)。提交 1 里只有骨架加 F12b,F12c 的方法在第 4 节加进同一个类(下面骨架里已经标出位置)。

```java
<license 头>

package com.starrocks.connector.parser.spark;

import com.google.common.collect.ImmutableSortedSet;
import com.starrocks.catalog.AggregateFunction;
import com.starrocks.catalog.Function;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.expression.ExprUtils;
import com.starrocks.type.PrimitiveType;
import com.starrocks.type.ScalarType;
import com.starrocks.type.Type;
import com.starrocks.type.TypeFactory;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The DECIMAL typing of the Spark functions, called from the native {@code DecimalV3FunctionAnalyzer} (phase 2 batch
 * 5a, F12b/F12c). Every entry returns at once for a native function name: the gates are one comparison of the
 * function name ({@code spark_} prefix or an exact Spark name).
 */
public final class SparkDecimalFunctions {
<F12b:HEAD 109-119 逐字>

    private SparkDecimalFunctions() {
    }

    // <F12c 的六个方法依次放在这里,见第 4 节>
}
```

提交 1 时 import 只保留 `ImmutableSortedSet`、`FunctionSet`、`Set`(其余在 F12c 用到时再加，否则 UnusedImports 不过)。

### 源处留下什么
HEAD 109-120 整段删除(含 120 的空行)。

### 配套改动
- 无标识符替换：两个集合在 HEAD 里只被 610、709 两行用到，这两行在 F12c 里整体搬走。
- **提交 1 单独编译时**:F12c 还没做，610、709 两行要临时写成 `SparkDecimalFunctions.SPARK_CEIL_FLOOR_FUNCTIONS`、`SparkDecimalFunctions.SPARK_DECIMAL_TO_INTEGRAL_FUNCTIONS`,调用方在 `sql.analyzer` 包，所以提交 1 里两个集合临时写成 `public static final`,并在 DecimalV3 文件里加 import;到 F12c 再改回 `private`。如果 F12b 和 F12c 一起进提交(第 13 节 A4),这一步省掉。

### 验证
```bash
# 提交 1 若临时改成 public,比对前先把目标里的 "public static final" 换回 "private static final";最终状态直接:
diff <(git show $H:$A/DecimalV3FunctionAnalyzer.java | sed -n '109,119p') \
     <(awk '/Spark ceil\/floor mapping/,/SPARK_DECIMAL_TO_BIGINT\).build\(\);/' $SP/SparkDecimalFunctions.java)   # 期望无输出
grep -c "SPARK_CEIL_FLOOR_FUNCTIONS\|SPARK_DECIMAL_TO_INTEGRAL_FUNCTIONS" $A/DecimalV3FunctionAnalyzer.java    # 最终期望 0
```

---

## 4. F12c — 类别 b — S4(提交 3,审计代理复核)

文件 `$A/DecimalV3FunctionAnalyzer.java` 五处，**按下列顺序从下往上改**:4.1(610-724)→ 4.2(528-531)→ 4.3(428-432)→ 4.4(316-329)→ 4.5(130-153)→ 4.6 import。目标方法全部加到 `SparkDecimalFunctions` 里构造函数之后，顺序按 4.5、4.4、4.3、4.2、4.1(和源文件顺序一致)。

门控的选取(和施工说明 §2.3 骨架的差别见第 13 节 A3):
- `rectifyFunction` 的门控是 `fnName.startsWith("spark_")`。只看前缀是安全的：链里 Spark 分支后面只有 `ARRAY_DECIMAL_FUNCTIONS` 一支，那个列表(`FunctionSet:974-993`)没有 `spark_` 开头的名字;前缀命中但内部各分支都不命中时，返回传入的 `fn`,和 HEAD 里 `newFn` 保持 522 行的初值 `fn` 相同。
- `rectifyAggReturnType` 的门控**不能**用前缀:`spark_collect_list/set`、`spark_percentile_approx` 也会进 `rectifyAggregationFunction`,HEAD 里它们要落到后面的 `DECIMAL_ARRAY_AGG_FUNCTION_SAME_TYPE` 等分支。所以用精确名 `spark_avg`/`spark_sum`。

### 4.1 rectifyFunction(HEAD 610-724)

**源**
- 行号 610-724;起始行(610):`        } else if (SPARK_CEIL_FLOOR_FUNCTIONS.contains(fnName) && argumentTypes[0].isDecimalV3()) {`
- 结束行(724):`            newFn.setArgsType(argumentTypes);`(下一行 725 是 `        } else if (FunctionSet.ARRAY_DECIMAL_FUNCTIONS.contains(fnName)) {`,保留)
- 搬走的:ceil/floor、decimal_check/decimal_div_check、pmod、remainder、cast_integral、decimal_to_*、to_char 七个分支。

**源处留下什么**:610-724 整段替换为两行:

```java
        } else if (SparkDecimalFunctions.handles(fnName)) {
            newFn = SparkDecimalFunctions.rectifyFunction(fn, fnName, argumentTypes);
```

**目标**(加到 `SparkDecimalFunctions` 末尾)。`<611-724>` 逐字粘贴，缩进不变(源和目标都在方法体第一层，都是 8/12 空格):

```java

    /** Whether {@link #rectifyFunction} owns the function: every Spark function is named {@code spark_*}. */
    public static boolean handles(String fnName) {
        return fnName.startsWith("spark_");
    }

    /**
     * The Spark branches of {@code DecimalV3FunctionAnalyzer.getDecimalV3Function}: the concrete argument and return
     * types of a resolved Spark DECIMAL function. Returns {@code fn} itself when no branch applies.
     */
    public static Function rectifyFunction(Function fn, String fnName, Type[] argumentTypes) {
        Function newFn = fn;
        if (SPARK_CEIL_FLOOR_FUNCTIONS.contains(fnName) && argumentTypes[0].isDecimalV3()) {
<611-724 逐字>
        }
        return newFn;
    }
```

**验证**
```bash
diff <(git show $H:$A/DecimalV3FunctionAnalyzer.java | sed -n '611,724p') \
     <(awk '/^    public static Function rectifyFunction/,/^    }$/' $SP/SparkDecimalFunctions.java | sed '1,3d' | head -n -3)   # 期望无输出
```

### 4.2 widerTypeAgg(HEAD 528-531)

**源**:528-531;起始行 `        // Spark avg/sum(DECIMAL) keep the Spark result type, see rectifyAggregationFunction.`,结束行 `                && argumentTypes[0].isDecimalV3();`

**源处留下什么**:528-531 替换为:

```java
        // Spark avg/sum(DECIMAL) keep the Spark result type, see SparkDecimalFunctions#rectifyAggReturnType.
        boolean widerTypeAgg = (DECIMAL_AGG_FUNCTION_WIDER_TYPE.contains(fnName)
                || SparkDecimalFunctions.isDecimalAggregate(fnName)) && argumentTypes[0].isDecimalV3();
```

**目标**:`isDecimalAggregate` 在 4.4 里定义(两处共用)。

### 4.3 argumentTypeContainDecimalV3(HEAD 428-432)

**源**:428-432;起始行 `        // Spark to_char needs the decimal handling even when the argument is not a DECIMAL yet: Spark`,结束行 `        }`(432;433 空行保留)

**源处留下什么**:

```java
        // Spark to_char takes the decimal handling before its argument is a DECIMAL (SparkDecimalFunctions)
        if (SparkDecimalFunctions.isAlwaysDecimal(fnName)) {
            return true;
        }
```

**目标**(428-429 的注释逐字搬进方法体):

```java

    public static boolean isAlwaysDecimal(String fnName) {
        // Spark to_char needs the decimal handling even when the argument is not a DECIMAL yet: Spark
        // implicitly casts a string or a non-decimal number to DECIMAL(38, 18) (see normalizeDecimalArgTypes).
        return FunctionSet.SPARK_TO_CHAR.equals(fnName);
    }
```

### 4.4 rectifyAggReturnType(HEAD 316-329)

**源**
- 316-329;起始行 `            } else if (fn.functionName().equals(FunctionSet.SPARK_AVG)) {`
- 结束行(329):`                returnType = TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, precision, scale);`(330 的 `} else if (... APPROX_TOP_K)) {` 保留)

**源处留下什么**:316-329 替换为:

```java
            } else if (SparkDecimalFunctions.isDecimalAggregate(fn.functionName())) {
                returnType = SparkDecimalFunctions.rectifyAggReturnType(fn, argType);
```

**目标**。`<317-329 缩进 -4>`:逐字粘贴 HEAD 317-329,每行去掉 4 个前导空格(324 那行 `} else if (... SPARK_SUM)) {` 也在其中):

```java

    /** spark_avg/spark_sum: the aggregates whose DECIMAL return type {@link #rectifyAggReturnType} declares. */
    public static boolean isDecimalAggregate(String fnName) {
        return FunctionSet.SPARK_AVG.equals(fnName) || FunctionSet.SPARK_SUM.equals(fnName);
    }

    /** The Spark result type of avg/sum over a DECIMAL. Precondition: {@link #isDecimalAggregate}. */
    public static Type rectifyAggReturnType(AggregateFunction fn, Type argType) {
        Type returnType = null;
        if (fn.functionName().equals(FunctionSet.SPARK_AVG)) {
<317-329 缩进 -4>
        }
        return returnType;
    }
```

等价：两个 Spark 分支只读 `argType`、不改它，只写 `returnType`;门控名字和 HEAD 分支条件相同，在链中位置不变(AVG 之后、APPROX_TOP_K 之前)。

**验证**
```bash
diff <(git show $H:$A/DecimalV3FunctionAnalyzer.java | sed -n '317,329p' | sed 's/^    //') \
     <(awk '/^    public static Type rectifyAggReturnType/,/^    }$/' $SP/SparkDecimalFunctions.java | sed -n '4,16p')   # 期望无输出
```

### 4.5 normalizeArgTypes(HEAD 130-153)

**源**
- 130-153;起始行 `        if (FunctionSet.SPARK_TO_CHAR.equals(fnName)) {`,结束行(152)`        }`,153 是空行。

**源处留下什么**:130-152 替换为下面 4 行(153 的空行保留):

```java
        Type[] sparkArgTypes = SparkDecimalFunctions.normalizeArgTypes(fnName, argTypes);
        if (sparkArgTypes != null) {
            return sparkArgTypes;
        }
```

**目标**。`<130-152>` 逐字粘贴，缩进不变:

```java

    /**
     * The argument types of spark_to_char before the resolution (former part of
     * {@code DecimalV3FunctionAnalyzer.normalizeDecimalArgTypes}). Returns null for every other function.
     */
    public static Type[] normalizeArgTypes(String fnName, Type[] argTypes) {
<130-152 逐字>
        return null;
    }
```

**验证**
```bash
diff <(git show $H:$A/DecimalV3FunctionAnalyzer.java | sed -n '130,152p') \
     <(awk '/^    public static Type\[\] normalizeArgTypes/,/^    }$/' $SP/SparkDecimalFunctions.java | sed '1d' | head -n -2)   # 期望无输出
```

### 4.6 配套改动
- `DecimalV3FunctionAnalyzer.java`:在第 24 行 `import com.starrocks.catalog.ScalarFunction;` 之后加 `import com.starrocks.connector.parser.spark.SparkDecimalFunctions;`。其余 import 不删(`Arrays`、`ExprUtils`、`List`、`Collectors`、`TypeFactory` 在原生代码里仍然用到)。
- `SparkDecimalFunctions.java`:import 用第 3 节骨架里的完整列表。

### F12 整体验证
```bash
grep -n "spark\|SPARK" $A/DecimalV3FunctionAnalyzer.java
# 期望只剩: 73-74 两行 SPARK_COLLECT_LIST/SET(F12a,c 类)、import、5 处 SparkDecimalFunctions 调用及其注释
git diff --color-moved=zebra --color-moved-ws=allow-indentation-change $H -- $A/DecimalV3FunctionAnalyzer.java $SP/SparkDecimalFunctions.java
# 除调用行、import、新方法签名/return/门控行之外，+/- 行都应着"移动"色
```

---

## 5. F15d — 类别 a — S4(提交 1)

### 源
- 文件:`$A/FunctionAnalyzer.java`
- 行号 1470-1533(1470-1532 两个方法连同 javadoc,1533 空行)
- 起始行(1470):`    /**`,下一行 `     * Resolve a Spark dialect rewrite that pinned the return type. The ordinary resolution returns the first`
- 结束行(1532):`    }`(`bindPinnedSparkDecimalArgs` 的右括号);1534 是下一个方法的 `    /**`,保留。
- 搬走的:`getPinnedSparkFunction`、`bindPinnedSparkDecimalArgs`。

### 目标
新建 `$SP/SparkFunctionResolution.java`。`<1470-1532>` 逐字粘贴后做两处改名(契约 §1.1):`getPinnedSparkFunction` → `getPinnedFunction`,`bindPinnedSparkDecimalArgs` → `bindPinnedDecimalArgs`。F15c 的四个方法(第 6 节)接在后面。

```java
<license 头>

package com.starrocks.connector.parser.spark;

import com.starrocks.catalog.AggregateFunction;
import com.starrocks.catalog.Function;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.expression.ExprUtils;
import com.starrocks.type.ArrayType;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.Type;

import java.util.Arrays;
import java.util.List;

/**
 * The resolution of Spark functions and aggregates, called from the native {@code FunctionAnalyzer} and
 * {@code ExpressionAnalyzer} (phase 2 batch 5a, F15c/F15d).
 */
public final class SparkFunctionResolution {
    private SparkFunctionResolution() {
    }

<F15d:HEAD 1470-1532 逐字,两处改名>

    // <F15c 的四个方法放在这里,见第 6 节>
}
```

提交 1 时 import 只要 `Function`、`GlobalStateMgr`、`Type`、`Arrays`、`List`;其余在 F15c 时加。

### 源处留下什么
HEAD 1470-1533 整段删除。删完后 1469 的空行直接接 1534 的 `    /**`。

### 配套改动
- `FunctionAnalyzer.java`:删第 42 行 `import com.starrocks.server.GlobalStateMgr;`(HEAD 里只有被搬走的 1483 行用它)。`Arrays` 保留(原生代码多处用到)。
- `$A/ExpressionAnalyzer.java`(人定由 S4 改,S3 不动这两处;S3 也改这个文件，两条流水线按主会话排的先后落地，后做的那条先 rebase):
  - 1755 行 `                    FunctionAnalyzer.bindPinnedSparkDecimalArgs(fn, argumentTypes);` → `                    SparkFunctionResolution.bindPinnedDecimalArgs(fn, argumentTypes);`
  - 1747 行 `                fn = FunctionAnalyzer.getPinnedSparkFunction(fnName, argumentTypes, node.getSparkPinnedReturnType());` → `                fn = SparkFunctionResolution.getPinnedFunction(fnName, argumentTypes, node.getSparkPinnedReturnType());`(118 列，不超 120)
  - import:在 `import com.starrocks.connector.parser.spark.SparkSemantics;`(HEAD 42 行)之前加 `import com.starrocks.connector.parser.spark.SparkFunctionResolution;`。
  - 先改 1755,再改 1747,最后改 import。这两行 WP3 时会随 F13j 进 `SparkDialectHooks.resolvePinned`(审计代理的 TODO 已按新名字写好)。
- 测试里没有引用这两个旧名字(已 grep `fe/fe-core/src/test`)。

### 验证
```bash
diff <(git show $H:$A/FunctionAnalyzer.java | sed -n '1470,1532p' \
        | sed 's/getPinnedSparkFunction/getPinnedFunction/; s/bindPinnedSparkDecimalArgs/bindPinnedDecimalArgs/') \
     <(awk '/^    \/\*\*$/{f=1} f' $SP/SparkFunctionResolution.java | awk '/^    public static void bindPinnedDecimalArgs/{e=1} {print} e&&/^    }$/{exit}')   # 期望无输出
grep -rn "getPinnedSparkFunction\|bindPinnedSparkDecimalArgs" fe/ --include=*.java     # 期望无输出
grep -c "GlobalStateMgr" $A/FunctionAnalyzer.java                                     # 期望 0
```

---

## 6. F15c — 类别 b — S4(提交 3)

文件 `$A/FunctionAnalyzer.java` 三处，从下往上:6.1(1403-1416)→ 6.2(1398-1402)→ 6.3(1375-1388)→ 6.4 import。目标方法加到 `SparkFunctionResolution` 的 F15d 两个方法之后，顺序 6.3、6.2、6.1。

### 6.1 percentile_approx(HEAD 1403-1416)

**源**:1403 `        } else if (fnName.equals(FunctionSet.SPARK_PERCENTILE_APPROX)) {` 保留;搬走 1404-1416,起始行 `            // Spark's percentile_approx keeps the child type, so the builtin is registered with a wildcard child`,结束行 `            fn.setRetType(arrayPercentage ? new ArrayType(argumentTypes[0]) : argumentTypes[0]);`

**源处留下什么**:1404-1416 替换为一行(门控就是保留的 1403 行的名字比较):

```java
            fn = SparkFunctionResolution.rectifyPercentileApprox(fnName, argumentTypes, argSize);
```

**目标**。`<1404-1416 缩进 -4>`,其中 1413 行开头的 `fn = ` 改为 `Function fn = `(这一行之后 117 列):

```java

    /**
     * spark_percentile_approx: the concrete argument and return types once the child type is known (former branch
     * of {@code FunctionAnalyzer.getAdjustedAnalyzedAggregateFunction}).
     */
    public static Function rectifyPercentileApprox(String fnName, Type[] argumentTypes, int argSize) {
<1404-1416 缩进 -4,1413 行加 "Function ">
        return fn;
    }
```

**验证**
```bash
diff <(git show $H:$A/FunctionAnalyzer.java | sed -n '1404,1416p' | sed 's/^    //') \
     <(awk '/^    public static Function rectifyPercentileApprox/,/^    }$/' $SP/SparkFunctionResolution.java | sed '1d' | head -n -2 \
        | sed 's/^        Function fn = /        fn = /')   # 期望无输出
```

### 6.2 collect_set 必去重(HEAD 1398-1402)

**源**:1398-1402;起始行 `            // need to distinct output columns in finalize phase`,结束行 `                    (isDistinct && (!isAscOrder.isEmpty() || outputConst)));`

**源处留下什么**:1398-1402 替换为下面 3 行(前两行就是基线原文):

```java
            // need to distinct output columns in finalize phase
            ((AggregateFunction) fn).setIsDistinct(isDistinct && (!isAscOrder.isEmpty() || outputConst));
            SparkFunctionResolution.rectifyCollectDistinct(fnName, (AggregateFunction) fn);
```

**目标**(1399 的注释搬进 javadoc):

```java

    /** collect_set always deduplicates, regardless of whether the caller wrote DISTINCT. */
    public static void rectifyCollectDistinct(String fnName, AggregateFunction fn) {
        if (fnName.equals(FunctionSet.SPARK_COLLECT_SET)) {
            fn.setIsDistinct(true);
        }
    }
```

等价:HEAD 设的是 `SET || X`;新写法先设 `X`,是 collect_set 时再设 `true`,最终值相同。`AggregateFunction.setIsDistinct` 只是赋字段(`AggregateFunction:122-124`),没有副作用。

### 6.3 collect_list/collect_set 的返回类型(HEAD 1375-1388)

**源**:1375-1388;起始行 `            } else if (fnName.equals(FunctionSet.SPARK_COLLECT_LIST) ||`,结束行 `                outputConst = argumentIsConstants[0];`(1389 的 `            } else {` 保留)

**源处留下什么**:1375-1388 替换为:

```java
            } else if (SparkFunctionResolution.isCollect(fnName)) {
                outputConst = SparkFunctionResolution.rectifyCollect(fn, fnName, argsTypes, argumentIsConstants);
```

**目标**。`<1377-1387 缩进 -8>`;1388 行 `outputConst = argumentIsConstants[0];` 改成 `return argumentIsConstants[0];`:

```java

    /** spark_collect_list/spark_collect_set. */
    public static boolean isCollect(String fnName) {
        return fnName.equals(FunctionSet.SPARK_COLLECT_LIST) || fnName.equals(FunctionSet.SPARK_COLLECT_SET);
    }

    /**
     * The return type of collect_list/collect_set (former branch of
     * {@code FunctionAnalyzer.getAdjustedAnalyzedAggregateFunction}). Returns the {@code outputConst} of the caller.
     */
    public static boolean rectifyCollect(Function fn, String fnName, Type[] argsTypes, Boolean[] argumentIsConstants) {
<1377-1387 缩进 -8>
        return argumentIsConstants[0];
    }
```

**验证**
```bash
diff <(git show $H:$A/FunctionAnalyzer.java | sed -n '1377,1387p' | sed 's/^        //') \
     <(awk '/^    public static boolean rectifyCollect\(/,/^    }$/' $SP/SparkFunctionResolution.java | sed '1d' | head -n -2)   # 期望无输出
```

### 6.4 配套改动
- `FunctionAnalyzer.java`:在第 39 行 `import com.starrocks.connector.parser.spark.SparkTypeNames;` 之前加 `import com.starrocks.connector.parser.spark.SparkFunctionResolution;`(F15d 已删 42 行的话行号以实物为准)。`FloatType`、`IntegerType`、`ArrayType` 的 import 保留(基线代码在用)。
- 1343-1344(ARRAY_AGG 分支加两个名字)、1300-1308(状态布局)是 F15b(c 类),不动。

### F15 整体验证
```bash
grep -n "SPARK_\|spark" $A/FunctionAnalyzer.java
# 期望只剩: 1017 typeof 一行(F15a)、1303-1305(F15b)、1344(F15b)、1403 percentile_approx 门控、import、SparkFunctionResolution 调用 4 处
```

---

## 7. F16a — 类别 a — S4(提交 1)

### 源
- 文件:`$A/InsertAnalyzer.java`,行号 848-861(848-860 方法,861 空行)
- 起始行(848):`    private static TableRef canonicalTargetRef(ConnectContext session, TableRef ref, Table table) {`
- 结束行(860):`    }`
- 搬走的:`canonicalTargetRef`。

### 目标
`$SP/SparkCaseInsensitiveNames.java`(已有),插在文件最后一行 `}`(HEAD 第 143 行)之前，也就是 `writeBack` 方法的 `    }`(142 行)之后。848 行的 `private` 改为 `public`,849-860 逐字:

```java

    /**
     * The target of an INSERT with the names of the metadata (database and table differing only by case), so the
     * privilege check goes by the real names (former {@code InsertAnalyzer#canonicalTargetRef}). Returns {@code ref}
     * when the spelling is already the real one.
     */
    public static TableRef canonicalTargetRef(ConnectContext session, TableRef ref, Table table) {
<849-860 逐字>
```

### 源处留下什么
HEAD 848-861 整段删除。

### 配套改动
- `SparkCaseInsensitiveNames.java` 加 import(按现有排序插入):
  - `import com.starrocks.catalog.Database;` 放在 `import com.starrocks.catalog.Table;` 之前;
  - `import com.starrocks.server.GlobalStateMgr;` 放在 `import com.starrocks.qe.ConnectContext;` 之后;
  - `import com.starrocks.sql.ast.QualifiedName;` 放在 `import com.starrocks.sql.ast.ParsedDialect;` 之后;
  - `import com.starrocks.sql.ast.TableRef;` 放在 `import com.starrocks.sql.ast.StatementBase;` 之后;
  - `import java.util.Arrays;` 放在 `import java.util.Collection;` 之前。
- `InsertAnalyzer.java` 的 import 不删(`Database`、`GlobalStateMgr`、`QualifiedName`、`Arrays` 基线就有，原生代码还在用)。

### 验证
```bash
diff <(git show $H:$A/InsertAnalyzer.java | sed -n '849,860p') \
     <(awk '/^    public static TableRef canonicalTargetRef/,/^    }$/' $SP/SparkCaseInsensitiveNames.java | sed '1d')   # 期望无输出
grep -c "canonicalTargetRef" $A/InsertAnalyzer.java     # 期望 1(只剩 F16b 的调用)
```

---

## 8. F16b — 类别 b — S4(提交 1,和 F16a 同一步改调用处)

### 源
`$A/InsertAnalyzer.java` 898-901;起始行 `        if (session.isMetadataNameCaseInsensitive()) {`,结束行 `        }`

### 源处留下什么
898-901 替换为 3 行(注释移到 if 行尾，守住"钩子最多 3 行"):

```java
        if (session.isMetadataNameCaseInsensitive()) {   // Spark dialect: privilege check by the metadata names
            insertStmt.setTableRef(SparkCaseInsensitiveNames.canonicalTargetRef(session, tableRef, table));
        }
```

### 配套改动
- `InsertAnalyzer.java`:在第 43 行 `import com.starrocks.connector.iceberg.IcebergRowLineageUtils;` 之后加 `import com.starrocks.connector.parser.spark.SparkCaseInsensitiveNames;`。
- 先改 898-901,再删 848-861(F16a),最后加 import。

### 验证
```bash
git diff 19dcb0cfb24 -- $A/InsertAnalyzer.java    # 期望只有: +import 一行、+3 行门控
```

---

## 9. F18e — 类别 b — S4(提交 3)

### 源
- 文件:`$A/QueryAnalyzer.java`,行号 1812-1824
- 起始行(1812):`                    // Spark dialect only: the rewritten aggregate keeps every argument after the measure. The`
- 结束行(1824):`                            originalCall.getFnName().toString(), rewrittenArgs);`
- 搬走的：注释 4 行和 1817-1822 的参数拼装。函数体已经由审计代理写进 `SparkDialectHooks.pivotArguments`(契约 §1.3 F18e),这里不再搬代码，只换调用。

### 目标
无新代码(`SparkDialectHooks.pivotArguments(FunctionCallExpr, Expr)` 已存在)。

### 源处留下什么
1812-1824 替换为(按契约写法，拆成 3 行以免超 120 列):

```java
                    FunctionCallExpr originalCall = pivotAggregation.getFunctionCallExpr();
                    FunctionCallExpr functionCallExpr = new FunctionCallExpr(originalCall.getFnName().toString(),
                            SparkDialectHooks.pivotArguments(originalCall, caseWhen));
```

等价：原生返回 `Lists.newArrayList(caseWhen)`,和基线 1786 行相同;Spark 返回和 HEAD 1817-1822 逐条相同(契约已核对)。

### 配套改动
- `QueryAnalyzer.java`:删第 49 行 `import com.starrocks.connector.parser.spark.SparkSemantics;`(HEAD 里只有 1818 用它);在第 47 行 `import com.starrocks.connector.parser.spark.SparkCaseInsensitiveNames;` 之后加 `import com.starrocks.connector.parser.spark.SparkDialectHooks;`。`Lists` import 保留。
- 本文件还有 F18b(830 行，在上面),先改 F18e(1812),再改 F18b(830),最后改 import。

### 验证
```bash
grep -n "SparkSemantics\|rewrittenArgs" $A/QueryAnalyzer.java      # 期望无输出
grep -n "pivotArguments" $A/QueryAnalyzer.java                       # 期望 1 处
```

---

## 10. F18b — 类别 b(人 18:14 定"只对 Spark")— S4(提交 3)

### 源
- 文件:`$A/QueryAnalyzer.java`,第 830 行
- 原文:`                    if (hasTemporalClause(tableRelation) && !table.isTemporal()) {`
- 基线(`19dcb0cfb24` 808 行)原文:`                    if (tableRelation.getQueryPeriodString() != null && !table.isTemporal()) {`
- 不搬代码。`hasTemporalClause`(HEAD 656-660)保留，它还被 F18a 的 `checkNoTemporalClauseOnNonTableRelation` 用(F18a 按 D1 原样保留)。

### 目标
`$SP/SparkTemporalClause.java`(已有)。在文件最后一行 `}`(HEAD 88 行)之前加:

```java

    /**
     * The analyzer's temporal clause check on a table (QueryAnalyzer, F18b): the Spark parser sets only the period
     * object, so in a Spark session the object counts as a temporal clause too. Every other session keeps the baseline
     * check on the clause text: the Trino parser also sets only the object, and the baseline lets that through.
     */
    public static boolean isSparkPeriod(TableRelation relation, ConnectContext session) {
        return relation.getQueryPeriod() != null && session != null
                && SparkDialect.NAME.equalsIgnoreCase(session.getSessionVariable().getSqlDialect());
    }
```

### 源处留下什么
830 行替换为两行(基线条件原样放在前面，短路):

```java
                    if ((tableRelation.getQueryPeriodString() != null
                            || SparkTemporalClause.isSparkPeriod(tableRelation, session)) && !table.isTemporal()) {
```

`session` 是外层 `QueryAnalyzer` 的字段(HEAD 143 行),`Visitor`(342 行起)是非静态内部类，可以直接用。

### 配套改动
- `SparkTemporalClause.java`:第 44 行 `final class SparkTemporalClause {` 改成 `public final class SparkTemporalClause {`(调用方在 `sql.analyzer` 包;`translate` 仍是包可见，不动)。import:在第 17 行 `import com.starrocks.sql.ast.QueryPeriod;` 之前加 `import com.starrocks.qe.ConnectContext;`,之后加 `import com.starrocks.sql.ast.TableRelation;`。`SparkDialect` 同包，不用 import。
- `QueryAnalyzer.java`:在 `import com.starrocks.connector.parser.spark.SparkGenerators;`(HEAD 48 行)之后加 `import com.starrocks.connector.parser.spark.SparkTemporalClause;`。

### 等价说明
- StarRocks 方言：原生 AstBuilder 有对象必有字符串(审计 §1.7),所以基线条件已经覆盖，后半句不改变结果。
- Trino 会话:`sql_dialect=trino`,后半句恒假，回到基线判定。这正是人要的"Trino 恢复基线"。
- Spark 会话:HEAD 的判定是"对象或字符串";新判定是"字符串，或者(对象且 Spark 会话)",在 Spark 会话下两者相同。Spark 会话里的内部 SQL 按 D2 用 StarRocks 解析，有对象必有字符串，也相同。
- 门控是会话方言的一次字符串比较，和 `SparkRaisingFunctions.skipConditionalReuse`、D2 的 `parseInternal` 用的是同一个判据;按会话而不是按语句的 `ParsedDialect` 判断，是因为 `resolveTableRef` 拿不到语句(审计 §1.7 已说明)。

### 单测设计(先红后绿)
新建 `fe/fe-core/src/test/java/com/starrocks/connector/parser/trino/TrinoTemporalClauseBaselineTest.java`。`TrinoTestBase` 的 `@BeforeAll` 会被继承，它已经把 `connectContext` 设成 `sql_dialect=trino`(`TrinoTestBase:152`),并建好 OLAP 表 `t0`。

```java
<license 头>

package com.starrocks.connector.parser.trino;

import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.TableRelation;
import com.starrocks.sql.parser.SqlParser;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * Phase 2 batch 5a F18b: the Trino parser sets only the period object of a time travel clause, and the baseline
 * analyzer checks the clause text, so a Trino session does not reject a time travel clause on a native table at the
 * temporal check. The Spark-only extension of the check must not change that. The Spark side is locked by
 * SparkTemporalClauseTest#testNativeTableIsRejectedByTheAnalyzer.
 */
public class TrinoTemporalClauseBaselineTest extends TrinoTestBase {
    @Test
    public void testNativeTableIsNotRejectedAtTheTemporalCheck() {
        String sql = "select * from t0 for version as of 1";
        StatementBase statement = SqlParser.parse(sql, connectContext.getSessionVariable()).get(0);
        TableRelation relation = (TableRelation) ((SelectRelation) ((QueryStatement) statement)
                .getQueryRelation()).getRelation();
        // the precondition of the case: the Trino parser carried the clause as the object only
        Assertions.assertNotNull(relation.getQueryPeriod(), sql);
        Assertions.assertNull(relation.getQueryPeriodString(), sql);
        try {
            Analyzer.analyze(statement, connectContext);
        } catch (Exception e) {
            // whatever else the baseline reports for this statement, it is not the temporal clause check
            Assertions.assertFalse(String.valueOf(e.getMessage()).contains("Unsupported table type for temporal clauses"),
                    e.getMessage());
        }
    }
}
```

- **取红方法**:在改 830 行之前(HEAD 状态)先加这个测试并运行。HEAD 的 `hasTemporalClause` 看到对象，抛 `Unsupported table type for temporal clauses, table type: OLAP`,`assertFalse` 失败。失败原因是"行为不符",不是编译或环境问题。贴出失败输出。
- **绿**:改完 830 行和 `SparkTemporalClause.isSparkPeriod` 后再跑，通过;同时跑 `SparkTemporalClauseTest`,确认 Spark 会话照旧拒绝(它的 `testNativeTableIsRejectedByTheAnalyzer` 断言这条报错)。
- 注意：前置断言 `assertNull(getQueryPeriodString())` 如果失败，说明 Trino 解析器的行为和审计 §1.7 的结论不同，停下回报，不要改断言。
- 如果实测基线对这条语句在别处也报错(例如后面的扫描检查),`catch` 里的断言照样成立;不要为了让测试通过改成 `analyzeSuccess`。

### 验证
```bash
git diff 19dcb0cfb24 -- $A/QueryAnalyzer.java | grep -n "getQueryPeriodString() != null"   # 830 附近: 基线条件仍在(作为 + 行的一部分)
grep -n "isSparkPeriod" $A/QueryAnalyzer.java $SP/SparkTemporalClause.java                 # 各 1 处
```

---

## 11. F19b — 类别 b — S4(提交 3)

### 源
- 文件:`$A/SelectAnalyzer.java`,行号 316-329(311-315 是 F19c 与 F19b 的取值准备,保留)
- 起始行(316):`                if (originalExpr instanceof ArithmeticExpr && item.getAlias() == null`
- 结束行(329):`                }`(330 的 `                outputExpressionBuilder.add(item.getExpr());` 保留)
- 搬走的：日期算术改名、fallback 改名两段。

### 目标
`$SP/SparkOutputNaming.java`(已有)。插在最后一行 `}`(HEAD 939 行)之前，即 938 行空行之后。`<316-329 缩进 -8>`:

```java
    /**
     * The name of a select item whose root a Spark rewrite replaced (former part of {@code SelectAnalyzer}): date + 7
     * became date_add, and an unresolved column fell back to a function. Returns {@code name} otherwise.
     */
    public static String selectItemName(SelectListItem item, Expr originalExpr, SlotRef fallbackSlot, String name) {
<316-329 缩进 -8>
        return name;
    }

```

(结尾保留一个空行再接类的 `}`,和现有文件 938 行空行的格式一致。)

### 源处留下什么
316-329 替换为一行:

```java
                name = SparkOutputNaming.selectItemName(item, originalExpr, fallbackSlot, name);
```

### 配套改动
- `SelectAnalyzer.java`:删第 35 行 `import com.starrocks.sql.ast.expression.ArithmeticExpr;`(只被搬走的代码用到);加 `import com.starrocks.connector.parser.spark.SparkOutputNaming;`,放在 `com.starrocks.` 开头的 import 中按字母序的位置(`com.starrocks.common...` 之后、`com.starrocks.qe...`/`com.starrocks.sql...` 之前,以实物为准)。先改 316-329,再改 import。
- `SparkOutputNaming.java` 加 import,放在第 17 行 `import com.starrocks.sql.parser.spark.gen.SparkSqlBaseLexer;` 之前，顺序:
  `import com.starrocks.sql.ast.SelectListItem;`、`import com.starrocks.sql.ast.expression.ArithmeticExpr;`、`import com.starrocks.sql.ast.expression.Expr;`、`import com.starrocks.sql.ast.expression.SlotRef;`

### 验证
```bash
diff <(git show $H:$A/SelectAnalyzer.java | sed -n '316,329p' | sed 's/^        //') \
     <(awk '/^    public static String selectItemName/,/^    }$/' $SP/SparkOutputNaming.java | sed '1d' | head -n -2)   # 期望无输出
grep -c "ArithmeticExpr\|getSparkFallbackName" $A/SelectAnalyzer.java     # 期望 0
```

---

## 12. F20 — 类别 b — S4(提交 3)

### 源
- 文件:`$A/SetStmtAnalyzer.java`,行号 288-321(288-320 三段规范化,321 空行)
- 起始行(288):`        // Spark dialect switches: the values are stored in their canonical spelling, SparkSemantics reads them`
- 结束行(320):`        }`(322 的 `        if (variable.equalsIgnoreCase(SessionVariable.CBO_EQ_BASE_TYPE)) {` 保留)
- 搬走的:`spark_version`、`spark_ansi_enabled`、`spark_time_parser_policy` 三段。

### 目标
`$Q/SparkConfMapper.java`(已有,`com.starrocks.qe` 包)。插在最后一行 `}`(HEAD 253 行)之前，即 `unquote` 方法的 `    }`(252 行)之后。`<288-320>` 逐字粘贴，缩进不变:

```java

    /**
     * The canonical spelling of a Spark dialect switch assigned by SET (former part of
     * {@code SetStmtAnalyzer.analyzeSystemVariable}); every other variable is returned unchanged.
     */
    public static LiteralExpr normalizeSetValue(String variable, LiteralExpr resolvedExpression) {
        if (!variable.regionMatches(true, 0, "spark_", 0, "spark_".length())) {
            return resolvedExpression;
        }
<288-320 逐字>
        return resolvedExpression;
    }
```

门控：三个变量名都以 `spark_` 开头(`SessionVariable:925、927、930`),`regionMatches(true, ...)` 和 HEAD 的 `equalsIgnoreCase` 一样不区分大小写。

### 源处留下什么
288-320 替换为一行(321 的空行保留):

```java
        resolvedExpression = SparkConfMapper.normalizeSetValue(variable, resolvedExpression);
```

### 配套改动
- `SetStmtAnalyzer.java`:删第 78 行 `import java.util.Locale;` 和第 33 行 `import com.starrocks.connector.parser.spark.SparkSemantics;`(都只被搬走的代码用到);在第 41 行 `import com.starrocks.qe.SessionVariableConstants;` 之后加 `import com.starrocks.qe.SparkConfMapper;`。`EnumUtils` 保留(280、335、441 行在用)。先改 288-320,再删 78,再加 41 之后的一行，最后删 33。
- `SparkConfMapper.java` 加 import:
  - `import com.starrocks.connector.parser.spark.SparkSemantics;` 放在 `import com.starrocks.connector.parser.spark.SparkSetStmt;`(17 行)之前;
  - `import com.starrocks.sql.analyzer.SemanticException;` 放在 `import com.starrocks.sql.ast.SetType;`(19 行)之前;
  - `import com.starrocks.sql.ast.expression.LiteralExpr;` 放在 `import com.starrocks.sql.ast.expression.StringLiteral;`(21 行)之前;
  - `import org.apache.commons.lang3.EnumUtils;` 放在 `StringLiteral` 那行之后、空行之前(和 `SetStmtAnalyzer` 的分组一致)。
  - `SessionVariable` 同包;`Locale`、`StringLiteral` 已有。

### 验证
```bash
diff <(git show $H:$A/SetStmtAnalyzer.java | sed -n '288,320p') \
     <(awk '/^    public static LiteralExpr normalizeSetValue/,/^    }$/' $Q/SparkConfMapper.java | sed '1,4d' | head -n -2)   # 期望无输出
git diff 19dcb0cfb24 -- $A/SetStmtAnalyzer.java     # 期望只有: +import SparkConfMapper、+调用 1 行、+空行 1 行
```

---

## 13. 待对齐(需求负责人决定或与契约核对)

| # | 事项 | 本清单的做法 | 需要谁定 |
|---|---|---|---|
| A1 | F11:施工说明和契约 §1.4 写"别名收进 `bind` 返回的 Scope" | 新增 `bindAnalysis`,`bind` 不变。`bind` 还被 `PlannerMetaLocker:132`、`StatementPlanner:143` 调用;后者的作用域覆盖分析、规划和鉴权，把别名收进 `bind` 会让 Spark 语句在规划期和鉴权期也带上别名标志，这是 Spark 行为变化 | 需求负责人确认改名;如果坚持用 `bind`,要另证明规划和鉴权期间别名标志不起作用 |
| A2 | F15c 的类名:施工说明和契约写 `SparkAggregateAnalysis` | 按主会话对齐，这个文件归 S3;F15c 的 4 个方法(`isCollect`、`rectifyCollect`、`rectifyCollectDistinct`、`rectifyPercentileApprox`)放进 S4 新建的 `SparkFunctionResolution`,和 F15d 同类 | 契约 §1.4 的 F15c 一行要改成 `SparkFunctionResolution.*` |
| A3 | F12c 的 `handles` 签名:§2.3 骨架是 `handles(fnName, argumentTypes)` | 写成 `handles(fnName)`,只比前缀;理由见第 4 节开头(后续只有 `ARRAY_DECIMAL_FUNCTIONS` 一支，不含 `spark_` 名字，内部不命中时返回原 `fn`)。这样不用在两处重复写七个分支的条件 | 审计代理复核(F12c 本来就是"实(审复核)") |
| A4 | F12b 和 F12c 是否分进两个提交 | 分开时提交 1 要临时把两个集合放宽成 `public` 并在原生文件里引用，提交 3 再收回;一起进提交 3 则省掉这一步，但 F12b 就不在"纯搬家"提交里 | 需求负责人 |
| A5 | F15c 的 collect_set 去重写法 | 恢复基线的 `setIsDistinct` 一行，后面加一行 `rectifyCollectDistinct`(先设基线值，再对 collect_set 设 true),没有按施工说明把它并进 `rectifyCollect` | 需求负责人确认 |
| A6 | F18b 的门控按会话方言判断 | 同 D2、解法 A 的判据;按语句 `ParsedDialect` 要给 `resolveTableRef` 加参数，原生改动更多 | 需求负责人确认 |
| A7 | `ExpressionAnalyzer` 由 S3、S4 两条流水线都改 | S4 只改 1747、1755 两行和一个 import,S3 不碰这两行;合并时后落地的一条 rebase,冲突只可能在 import 区 | 主会话排先后 |

待与契约核对的钩子名：本清单用到的契约名只有 `SparkDialectHooks.pivotArguments`(F18e)、`SparkFunctionResolution.getPinnedFunction`、`bindPinnedDecimalArgs`(F15d),都已按 `audit-b5a-hooks.md` §1.1、§1.3 核对一致，没有 `/*HOOK*/` 占位。其余入口是 S4 自建类里的方法(第 1 节文件表),由审计代理在 WP3 复核时一并看。

R1–R6 和 S4 的关系：都不涉及 S4 的项(R1/R2/R4/R5/R6 是 `ExpressionAnalyzer` 的 F13 项,R3 是 S5 的 F2)。S4 只受 §1.1 末尾 F15d 改名的约束，已落实在第 5 节。

## 14. 单独编译与测试(只写命令，不在本清单阶段执行)

```bash
cd /home/app/workspaces/starrocks/sr-worktrees/port41/fe
mvn -o -pl fe-core compile -Dcheckstyle.skip
# 提交前再过一次 checkstyle(UnusedImports、LineLength、CustomImportOrder 都在规则里)
mvn -o -pl fe-core checkstyle:check
# F18b 的红绿与相关回归
mvn -o -pl fe-core test -Dcheckstyle.skip -Dtest='TrinoTemporalClauseBaselineTest,SparkTemporalClauseTest,TrinoTimeTravelTest'
```

整体 diff 审查(提交 1、提交 3 各跑一次):

```bash
cd /home/app/workspaces/starrocks/sr-worktrees/port41
git diff --color-moved=zebra --color-moved-ws=allow-indentation-change $H -- \
  $A/Analyzer.java $A/DecimalV3FunctionAnalyzer.java $A/FunctionAnalyzer.java $A/ExpressionAnalyzer.java \
  $A/InsertAnalyzer.java $A/QueryAnalyzer.java $A/SelectAnalyzer.java $A/SetStmtAnalyzer.java \
  $SP/SparkCaseInsensitiveNames.java $SP/SparkOutputNaming.java $SP/SparkTemporalClause.java $Q/SparkConfMapper.java \
  $SP/SparkDecimalFunctions.java $SP/SparkFunctionResolution.java
# 期望: 除调用行、import、新方法签名/javadoc/门控/return、F11 的 Scope 改写、F18b 两行之外，+/- 行都着"移动"色
```
