# 第 5a 批搬家清单 · 流水线 S5(FE catalog/optimizer/planner 与 D2)

按 HEAD `cfdbe59aff5` 逐行核对，基线是 `19dcb0cfb24`。施工说明见 `batch5a-isolation.md` §1.3、§2.3、§9;钩子契约见 `audit-b5a-hooks.md` §1(R3、§1.4、§1.5)。本清单只描述怎么改，源码一行没动。

## 0. 通用约定

```bash
cd /home/app/workspaces/starrocks/sr-worktrees/port41
H=cfdbe59aff5; B=19dcb0cfb24
FE=fe/fe-core/src/main/java/com/starrocks
SP=$FE/connector/parser/spark
```

- 行号都是 HEAD 上的行号。**同一文件里有多处修改时，按本清单给的顺序从文件底部往上改**,这样前面给出的行号不会漂移。每节里的"改动顺序"就是这个意思。
- 锚点是 HEAD 上的原文，逐字照抄，包括前导空格。动手前先用 `sed -n 'a,bp'` 核对锚点，对不上就停下来回报，不要猜。
- 新文件的 license 头一律用下面这段(记作 `<LICENSE>`),和 `SparkCaseInsensitiveNames.java` 的头逐字相同:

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

- 搬过去的正文用 `git show $H:<文件> | sed -n 'a,bp'` 直接取出来，不手抄。下面每个新文件都给了"骨架 + 取段命令 + 机械替换"三步。
- 新类所在的包:
  - `connector/parser/spark/function/`:`SparkFunctionNames`、`SparkAggregateBuiltins`;
  - `connector/parser/spark/`:`SparkConstantFunctions`,和已有的 `SparkConstantFolding` 放在一起;
  - `connector/parser/spark/plan/`(新目录，审计代理 WP4 的 `SparkConjunctGrouping` 也放这里):`SparkAggregates`、`SparkDistinctAggRewriter`、`SparkDistinctAggChecker`、`SparkPercentileApproxChecks`。
- 新 import 按字典序插入，规则同 `fe/checkstyle.xml`:先放非 static 的 `com.*`,然后空一行放 `java.*`,再空一行放 `import static`。行宽上限是 130,下面给出的每一行都已经核对过不超长。
- 提交归属(§4):F4d、F31、F32b、F33a、F40、F42a 是 (a) 项，进提交 1;F1(D2)、F2、F4b、F9、F32a、F33b、F34、F42b 是 (b) 项，进提交 3。两类项落在同一个文件里时，分开暂存(`git add -p`),或者提交 1 时先只做 (a) 项。

---

## F1 内部 SQL 的解析调用，共 22 处 · b(按 §9 D2 由 c 改为 b)· S5

**契约**:`SqlParser.parseInternal(String, SessionVariable)`,审计代理已经写进工作树的 `SqlParser.java`(未提交，位于 `parse(String, SessionVariable)` 之后)。见 `audit-b5a-hooks.md` §1.5。不另加 `parseOneInternal`。

**改法**:每处都恢复成基线的原文，只把方法名 `parse` 换成 `parseInternal`:
- HEAD 写 `parseWithStarRocksDialect(x, sv)` 的，改成 `parseInternal(x, sv)`;
- HEAD 写 `parseOneWithStarRocksDialect(x, sv)` 的，改成 `parseInternal(x, sv).get(0)`。

这样改完，和基线相比每一行只差一个方法名。下表"改为"一栏逐字给出替换后的行，前导空格照抄。原生的 import 都不用动，因为 `SqlParser` 或它的全限定名原来就在用。

| # | 文件(`$FE/` 下) | HEAD 行 | HEAD 原文(锚点) | 改为(逐字) |
|---|---|---|---|---|
| 1 | `alter/AlterJobMgr.java` | 419 | `        List<StatementBase> statementBaseList = SqlParser.parseWithStarRocksDialect(createMvSql, context.getSessionVariable());` | `        List<StatementBase> statementBaseList = SqlParser.parseInternal(createMvSql, context.getSessionVariable());` |
| 2 | `backup/mv/MVRestoreUpdater.java` | 87-88(2 行改为 1 行) | `        List<StatementBase> statementBaseList =` / `                SqlParser.parseWithStarRocksDialect(defineSql, connectContext.getSessionVariable());` | `        List<StatementBase> statementBaseList = SqlParser.parseInternal(defineSql, connectContext.getSessionVariable());` |
| 3 | `catalog/DictionaryMgr.java` | 663 | `                stmts = com.starrocks.sql.parser.SqlParser.parseWithStarRocksDialect(sqlString, context.getSessionVariable());` | `                stmts = com.starrocks.sql.parser.SqlParser.parseInternal(sqlString, context.getSessionVariable());` |
| 4 | `connector/iceberg/IcebergRewriteDataJob.java` | 175(1 行改为 2 行;先改这处) | `                .parseOneWithStarRocksDialect(planningSql, context.getSessionVariable());` | `                .parseInternal(planningSql, context.getSessionVariable())` 换行 `                .get(0);` |
| 5 | 同上 | 173(1 行改为 2 行) | `                .parseOneWithStarRocksDialect(executionSql, context.getSessionVariable());` | `                .parseInternal(executionSql, context.getSessionVariable())` 换行 `                .get(0);` |
| 6 | `http/rest/TableQueryPlanAction.java` | 230 | `                    com.starrocks.sql.parser.SqlParser.parseOneWithStarRocksDialect(sql, context.getSessionVariable());` | `                    com.starrocks.sql.parser.SqlParser.parseInternal(sql, context.getSessionVariable()).get(0);` |
| 7 | `load/DeleteMgr.java` | 336 | `            List<StatementBase> parse = SqlParser.parseWithStarRocksDialect(fakeSql, currentSession.getSessionVariable());` | `            List<StatementBase> parse = SqlParser.parseInternal(fakeSql, currentSession.getSessionVariable());` |
| 8 | `qe/ConnectContext.java` | 1622 | `        StatementBase sqlStmt = SqlParser.parseOneWithStarRocksDialect(sql, getSessionVariable());` | `        StatementBase sqlStmt = SqlParser.parseInternal(sql, getSessionVariable()).get(0);` |
| 9 | `qe/SimpleExecutor.java` | 251 | `            List<StatementBase> parsedStmts = SqlParser.parseWithStarRocksDialect(sql, context.getSessionVariable());` | `            List<StatementBase> parsedStmts = SqlParser.parseInternal(sql, context.getSessionVariable());` |
| 10 | `qe/StmtExecutor.java` | 3032 | `                com.starrocks.sql.parser.SqlParser.parseOneWithStarRocksDialect(showStmt, context.getSessionVariable());` | `                com.starrocks.sql.parser.SqlParser.parseInternal(showStmt, context.getSessionVariable()).get(0);` |
| 11 | `scheduler/mv/MVRefreshProcessor.java` | 493 | `                (InsertStmt) SqlParser.parseOneWithStarRocksDialect(definition, ctx.getSessionVariable());` | `                (InsertStmt) SqlParser.parseInternal(definition, ctx.getSessionVariable()).get(0);` |
| 12 | `scheduler/mv/MVRefreshSchemaChecker.java` | 147 | `            List<StatementBase> statements = SqlParser.parseWithStarRocksDialect(selectSql, context.getSessionVariable());` | `            List<StatementBase> statements = SqlParser.parseInternal(selectSql, context.getSessionVariable());` |
| 13 | `sql/analyzer/MaterializedViewAnalyzer.java` | 452-453 | `                    queryStatement = (QueryStatement) SqlParser.parseOneWithStarRocksDialect(statement.getInlineViewDef(),` / `                            context.getSessionVariable());` | `                    queryStatement = (QueryStatement) SqlParser.parseInternal(statement.getInlineViewDef(),` / `                            context.getSessionVariable()).get(0);` |
| 14 | `sql/analyzer/mv/IvmRefreshDefinition.java` | 93-94(先改这处) | `            QueryStatement frozenQs = (QueryStatement) SqlParser.parseOneWithStarRocksDialect(frozen,` / `                    ctx.getSessionVariable());` | `            QueryStatement frozenQs = (QueryStatement) SqlParser.parseInternal(frozen,` / `                    ctx.getSessionVariable()).get(0);` |
| 15 | 同上 | 48 | `        List<StatementBase> statements = SqlParser.parseWithStarRocksDialect(mv.getViewDefineSql(), ctx.getSessionVariable());` | `        List<StatementBase> statements = SqlParser.parseInternal(mv.getViewDefineSql(), ctx.getSessionVariable());` |
| 16 | `sql/ast/CreateRoutineLoadStmt.java` | 477(第 478 行不动) | `            List<StatementBase> stmts = com.starrocks.sql.parser.SqlParser.parseWithStarRocksDialect(` | `            List<StatementBase> stmts = com.starrocks.sql.parser.SqlParser.parseInternal(` |
| 17 | `sql/common/SqlWithIdUtils.java` | 110 | `        return SqlParser.parseOneWithStarRocksDialect(sql, context.getSessionVariable());` | `        return SqlParser.parseInternal(sql, context.getSessionVariable()).get(0);` |
| 18 | `sql/spm/SPMAutoCapturer.java` | 114-115(2 行改为 1 行) | `                List<StatementBase> stmt = SqlParser.parseWithStarRocksDialect(queryHistory.getOriginSQL(),` / `                        connect.getSessionVariable());` | `                List<StatementBase> stmt = SqlParser.parseInternal(queryHistory.getOriginSQL(), connect.getSessionVariable());` |
| 19 | `sql/spm/SPMPlanner.java` | 143(先改这处) | `        List<StatementBase> plan = SqlParser.parseWithStarRocksDialect(baseline.getPlanSql(), session.getSessionVariable());` | `        List<StatementBase> plan = SqlParser.parseInternal(baseline.getPlanSql(), session.getSessionVariable());` |
| 20 | 同上 | 135 | `        List<StatementBase> binder = SqlParser.parseWithStarRocksDialect(baseline.getBindSql(), session.getSessionVariable());` | `        List<StatementBase> binder = SqlParser.parseInternal(baseline.getBindSql(), session.getSessionVariable());` |
| 21 | `sql/optimizer/rule/transformation/materialization/MvUtils.java` | 1469(先改这处;第 1468 行不动) | `                    com.starrocks.sql.parser.SqlParser.parseWithStarRocksDialect(query, connectContext.getSessionVariable());` | `                    com.starrocks.sql.parser.SqlParser.parseInternal(query, connectContext.getSessionVariable());` |
| 22 | 同上 | 554(第 553 行不动) | `                    com.starrocks.sql.parser.SqlParser.parseWithStarRocksDialect(sql, connectContext.getSessionVariable());` | `                    com.starrocks.sql.parser.SqlParser.parseInternal(sql, connectContext.getSessionVariable());` |

表里的 "/" 表示原文分两行。第 2、18 行是把 HEAD 的两行合回基线的一行，合并后的长度分别是 120 和 126,都不超过 130。

**源处留下什么**:见上表。`SqlParser:171` 的 `parseWithStarRocksDialect` **保持 public**,因为 `sql/parser/dialect/DialectDowngradePolicy`、`HiveView`、`MetadataExecutor`、`StatisticExecutor` 等(c)/(d) 调用点还在用它或 `parseOneWithStarRocksDialect`。

**配套改动**:
- 不加 import,也不改可见性。
- `SparkStatementDialectGuardTest` 不用改。它的正则是 `SqlParser\s*\.\s*parse\s*\(`,`parseInternal(` 匹配不上。
- 新增单测 `SqlParserInternalTest`,见 F1-T。

**验证**:

```bash
F1="alter/AlterJobMgr backup/mv/MVRestoreUpdater catalog/DictionaryMgr connector/iceberg/IcebergRewriteDataJob \
 http/rest/TableQueryPlanAction load/DeleteMgr qe/SimpleExecutor qe/StmtExecutor scheduler/mv/MVRefreshProcessor \
 scheduler/mv/MVRefreshSchemaChecker sql/analyzer/MaterializedViewAnalyzer sql/analyzer/mv/IvmRefreshDefinition \
 sql/ast/CreateRoutineLoadStmt sql/common/SqlWithIdUtils sql/spm/SPMAutoCapturer sql/spm/SPMPlanner \
 sql/optimizer/rule/transformation/materialization/MvUtils"
P=$(for f in $F1; do printf '%s ' $FE/$f.java; done)
# 1) 和基线相比，"-" 行把 parse( 换成 parseInternal( 以后，必须和 "+" 行逐行相同(输出为空)
diff <(git diff -U0 $B -- $P | grep '^-[^-]' | sed 's/^-//; s/SqlParser\.parse(/SqlParser.parseInternal(/; s/^\( *\)\.parse(/\1.parseInternal(/') \
     <(git diff -U0 $B -- $P | grep '^+[^+]' | sed 's/^+//')
# 2) ConnectContext 另外核对:相对基线只剩 metadataNameCaseInsensitive 字段和存取器(c)以及这一行
git diff -U0 $B -- $FE/qe/ConnectContext.java | grep '^[-+][^-+]' | grep -i 'parse'
#    期望正好两行:- ...SqlParser.parse(sql, getSessionVariable()).get(0); 和 + ...SqlParser.parseInternal(sql, getSessionVariable()).get(0);
# 3) 22 处之外没有残留
git grep -n 'parseOneWithStarRocksDialect\|parseWithStarRocksDialect' -- $P $FE/qe/ConnectContext.java   # 期望为空
git grep -c 'SqlParser\s*\.\s*parseInternal\|\.parseInternal(' -- $P $FE/qe/ConnectContext.java | awk -F: '{s+=$2} END {print s}'   # 期望 22
```

## F1-T `SqlParserInternalTest`(D2 要求补的 FE 单测)· b · S5

**目标**:新建 `fe/fe-core/src/test/java/com/starrocks/sql/parser/SqlParserInternalTest.java`。

**先红后绿**:`parseInternal` 已经由审计代理写进工作树，所以这个测试直接是绿的。红的证明用撤改即失败：把 `parseInternal` 的 Spark 分支临时改成 `return parse(sql, sessionVariable);`,第 4 条应该失败;把整个方法体临时改成 `return parseWithStarRocksDialect(sql, sessionVariable);`,第 1、2 条应该失败。贴出两次失败的输出后，再恢复原样。

**骨架**:

```java
<LICENSE>

package com.starrocks.sql.parser;

import com.starrocks.qe.ConnectContext;
import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.utframe.UtFrameUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * D2 of the phase 2 batch 5a: the internal SQL helper parses StarRocks text with the StarRocks parser in a Spark
 * session and behaves exactly like {@link SqlParser#parse(String, com.starrocks.qe.SessionVariable)} otherwise.
 */
public class SqlParserInternalTest {
    // Trino rejects it with "mismatched input '3'" (TrinoDialectDowngradeTest), StarRocks parses it
    private static final String STARROCKS_ONLY = "select date_add('2010-11-30 23:59:59', INTERVAL 3 DAY)";

    private ConnectContext context;

    @BeforeEach
    public void setUp() {
        context = UtFrameUtils.createDefaultCtx();
        context.setThreadLocalInfo();
    }

    @AfterEach
    public void tearDown() {
        context.setRelationAliasCaseInSensitive(false);
        ConnectContext.remove();
    }

    // 用例 1:Trino,select 1 -> 两者都走 Trino:解析后 isRelationAliasCaseInsensitive() 为 true
    // 用例 2:Trino,enable_dialect_downgrade=true,STARROCKS_ONLY -> 两者都回退:解析成功,flag 为 false
    // 用例 3:Trino,enable_dialect_downgrade=false,STARROCKS_ONLY -> 两者抛同一类异常(assertThrows 比对 getClass())
    // 用例 4:Spark,select 1 -> parseInternal 得到 ParsedDialect.STARROCKS,parse 得到 ParsedDialect.SPARK
    // 用例 5:默认方言,select 1 -> 两者都是 STARROCKS
}
```

- 每个用例都对 `parse` 和 `parseInternal` 各调一次，比较结果。每次调用前用 `context.setRelationAliasCaseInSensitive(false)` 复位 flag。
- **和契约 §1.5 的差异**:契约的第 1 条写"`getParsedDialect()` 都是 TRINO",这一条断言不成立。HEAD 里只有 `SparkDialect.java:91` 会调 `setParsedDialect`,Trino 解析出来的语句是默认值 `STARROCKS`(`StatementBase:64`)。所以 Trino 这一路改用 `ConnectContext.isRelationAliasCaseInsensitive()` 来区分：只有 Trino 解析成功时才置 true,回退时 `SqlParser.rollbackStarRocksDialect` 置 false。见 §末"待对齐"第 4 条。

**验证**:`git status --short fe/fe-core/src/test/java/com/starrocks/sql/parser/SqlParserInternalTest.java` 显示 `??`;`mvn -o -pl fe-core test -Dtest=SqlParserInternalTest -Dcheckstyle.skip` 通过，另外贴出两次撤改即失败的输出。

---

## F2 `ConnectorView.parseDefinition` · b · S5

**契约**:R3。`parseViewDefinition` 取消，改为 `SqlParser.parseInternal(inlineViewDef, sessionVariable).get(0)`。`parseDefinition` 这个方法本身保留，因为 `HiveView:53` 覆盖了它(F3,属于 d 类，不动)。

**源**:`$FE/catalog/ConnectorView.java`
- 第 17 行:`import com.starrocks.connector.parser.spark.SparkDialect;`
- 第 65-75 行，从 `    /**` 到 `    }`,起止锚点:
  - 65:`    /**`
  - 66:`     * Parses the text of the view definition. A session in the Spark dialect must not parse it as Spark SQL, the`
  - 74:`        return com.starrocks.sql.parser.SqlParser.parse(inlineViewDef, sessionVariable).get(0);`
  - 75:`    }`

**改动顺序**:先改 65-75,再改 17。

**源处留下什么**:第 65-75 行整段替换为下面 6 行，第 76 行的空行保留:

```java
    /**
     * Parses the text of the view definition with {@link com.starrocks.sql.parser.SqlParser#parseInternal}: StarRocks
     * SQL in a Spark dialect session, the dialect of the session otherwise.
     */
    protected ParseNode parseDefinition(SessionVariable sessionVariable) {
        return com.starrocks.sql.parser.SqlParser.parseInternal(inlineViewDef, sessionVariable).get(0);
    }
```

第 17 行整行删除，因为替换后 `SparkDialect` 没有别处用到。

**配套改动**:无。`HiveView` 不动;它在 Trino 类型的视图上自己调 `parse`,其他情况调 `super.parseDefinition`,行为和 HEAD 相同。

**验证**:

```bash
git grep -n 'SparkDialect' -- $FE/catalog/ConnectorView.java                  # 期望为空
git diff -U0 $B -- $FE/catalog/ConnectorView.java | grep '^[-+][^-+]'
# 期望：只有 parseDefinition 的 6 行新增(javadoc 4 行、方法 3 行中的签名和 return)、
# 以及 doGetQueryStatement 里 "- node = ...SqlParser.parse(...)" / "+ node = parseDefinition(sessionVariable);"
```

---

## F4b `FunctionSet` 不折叠 NULL 参数的名单 · b · S5

**和施工说明、契约的差异**:施工说明 §1 和契约 §1.4 都写 `.addAll(SparkFunctionNames.NULL_ARG_NO_FOLD)`。但 HEAD 的字段是 `ImmutableSet.of(...)` 的变长参数，没有可以 `.addAll` 的 builder。改成 builder 的话，第 820 行(原生正文)也要跟着改。所以本清单改为：集合恢复成"基线加 glbk(d 类)"的样子，Spark 名单在**唯一的读取点** `isNotAlwaysNullResultWithNullParamFunctions`(HEAD 1180-1183)里多 `||` 一次。这个字段只在第 1181 行读取(`grep -n notAlwaysNullResultWithNullParamFunctions` 只有 819、1181 两处),所以两种写法的布尔结果相同。见"待对齐"第 2 条。

**源**:`$FE/catalog/FunctionSet.java`
- 第 829-834 行,`notAlwaysNullResultWithNullParamFunctions` 的尾部:

```
829:                    "gl_decode", "decode",
830:                    // Spark's DECIMAL + - * / checks: a NULL operand may still be a division by zero
831:                    // (spark_decimal_div_check raises DIVIDE_BY_ZERO in ANSI mode even when the native division
832:                    // folded the result to NULL), so the optimizer must not fold the call to NULL with the
833:                    // NULL argument shortcut (measured ansi_an_48/ansi_err_09, 1.0 / 0 and 1.5 / 0)
834:                    SPARK_DECIMAL_CHECK, SPARK_DECIMAL_DIV_CHECK);
```

- 第 1181 行:`        return notAlwaysNullResultWithNullParamFunctions.contains(funcName)`

**目标**:新建 `$SP/function/SparkFunctionNames.java`,完整内容如下(830-833 行的注释原样搬进来，缩进从 20 个空格改为 4 个空格):

```java
<LICENSE>

package com.starrocks.connector.parser.spark.function;

import com.google.common.collect.ImmutableSet;
import com.starrocks.catalog.FunctionSet;

/**
 * Name lists of the Spark dialect functions that native frontend code consults (phase 2 batch 5a, F4b).
 */
public final class SparkFunctionNames {
    private SparkFunctionNames() {
    }

    // Spark's DECIMAL + - * / checks: a NULL operand may still be a division by zero
    // (spark_decimal_div_check raises DIVIDE_BY_ZERO in ANSI mode even when the native division
    // folded the result to NULL), so the optimizer must not fold the call to NULL with the
    // NULL argument shortcut (measured ansi_an_48/ansi_err_09, 1.0 / 0 and 1.5 / 0)
    public static final ImmutableSet<String> NULL_ARG_NO_FOLD =
            ImmutableSet.of(FunctionSet.SPARK_DECIMAL_CHECK, FunctionSet.SPARK_DECIMAL_DIV_CHECK);
}
```

两个常量是编译期 `String` 常量，会被内联，所以 `FunctionSet` 的实例字段和这个类的静态初始化之间没有循环依赖。

**改动顺序**:这一项在 F4d(第 1403 行)之后做，先改 1181,再改 829-834。

**源处留下什么**:
- 第 1181 行替换为下面 2 行(原来的第 1182 行 `                || isAlwaysReturnNonNullableFunction(funcName);` 不动):

```java
        return notAlwaysNullResultWithNullParamFunctions.contains(funcName)
                || SparkFunctionNames.NULL_ARG_NO_FOLD.contains(funcName)
```

- 第 829-834 行替换为 1 行:

```java
                    "gl_decode", "decode");
```

**配套改动**:在 `import com.starrocks.catalog.combinator.StateUnionCombinator;`(第 51 行)之后插入一行 `import com.starrocks.connector.parser.spark.function.SparkFunctionNames;`。这一步放在 F4d 的 import 之后做，两行按字典序排:`...function.SparkAggregateBuiltins;` 在前,`...function.SparkFunctionNames;` 在后。`SPARK_DECIMAL_CHECK`、`SPARK_DECIMAL_DIV_CHECK` 两个常量留在 `FunctionSet` 里(F4a,c 类),因为测试要引用。

**验证**:

```bash
git diff -U0 $B -- $FE/catalog/FunctionSet.java | grep -n 'gl_decode\|SPARK_DECIMAL_CHECK\|NULL_ARG_NO_FOLD'
# 期望:"+ ... "gl_decode", "decode");" 一行(glbk,d 类),"+ ... SparkFunctionNames.NULL_ARG_NO_FOLD.contains" 一行;
# "+" 侧不再有 SPARK_DECIMAL_CHECK, SPARK_DECIMAL_DIV_CHECK);
diff <(git show $H:$FE/catalog/FunctionSet.java | sed -n '830,833p' | sed 's/^                //') \
     <(grep -A4 '^    // Spark.s DECIMAL + - \* / checks' $SP/function/SparkFunctionNames.java | head -4)   # 期望为空
```

## F4d `FunctionSet` 里 Spark 聚合的 builtin 注册 · a · S5

**源**:`$FE/catalog/FunctionSet.java` 第 1403-1454 行，在 `initAggregateBuiltins()` 里(这个方法从第 1385 行开始)。
- 起始行 1403:`        // Spark collect_list/collect_set: NULL inputs are dropped and the result is never NULL, an empty or`
- 结束行 1454:`                        IntegerType.BIGINT), AnyArrayType.ANY_ARRAY, VarbinaryType.VARBINARY, false, false, false));`
- 前一行 1402 是空行;后一行 1455 是空行，再后面 1456 是 `        addBuiltin(AggregateFunction.createBuiltin(GROUP_CONCAT,`。

**和施工说明的差异(必须照这里做)**:§1 写的是 `register(Consumer<Function> addBuiltin)`。但 `FunctionSet` 有两个重载:`addBuiltin(Function)`(第 1327 行)只登记函数本身;`addBuiltin(AggregateFunction)`(第 1334 行)还会登记 `_state`、`_merge`、`_union`、`_combine` 组合子。如果用 `Consumer<Function>`,`this::addBuiltin` 会解析到前一个重载，这 9 个 Spark 聚合的组合子就丢了。所以必须用 `Consumer<AggregateFunction>`:目标类型是 `AggregateFunction` 时,`this::addBuiltin` 按最具体的重载选到第 1334 行，和 HEAD 一致。

**目标**:新建 `$SP/function/SparkAggregateBuiltins.java`。为了让搬过来的 52 行逐字不变(连 `addBuiltin(` 的写法都不变),新类里放一个私有的实例方法 `addBuiltin`:

```bash
N=$SP/function/SparkAggregateBuiltins.java
cat > $N <<'EOF'
<LICENSE 原文 13 行>

package com.starrocks.connector.parser.spark.function;

import com.google.common.collect.Lists;
import com.starrocks.catalog.AggregateFunction;
import com.starrocks.type.AnyArrayType;
import com.starrocks.type.AnyElementType;
import com.starrocks.type.AnyStructType;
import com.starrocks.type.ArrayType;
import com.starrocks.type.DecimalType;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.ScalarType;
import com.starrocks.type.VarbinaryType;

import java.util.Arrays;
import java.util.function.Consumer;

import static com.starrocks.catalog.FunctionSet.SPARK_AVG;
import static com.starrocks.catalog.FunctionSet.SPARK_COLLECT_LIST;
import static com.starrocks.catalog.FunctionSet.SPARK_COLLECT_SET;
import static com.starrocks.catalog.FunctionSet.SPARK_PERCENTILE_APPROX;
import static com.starrocks.catalog.FunctionSet.SPARK_SUM;

/**
 * The builtin aggregates of the Spark dialect (collect_list/collect_set, avg, sum, percentile_approx), registered by
 * {@code FunctionSet#initAggregateBuiltins} at the position they always had, before group_concat (phase 2 batch 5a,
 * F4d). The registration goes through {@code FunctionSet#addBuiltin(AggregateFunction)}, so the _state, _merge,
 * _union and _combine combinators are registered as before.
 */
public final class SparkAggregateBuiltins {
    private final Consumer<AggregateFunction> sink;

    private SparkAggregateBuiltins(Consumer<AggregateFunction> sink) {
        this.sink = sink;
    }

    public static void register(Consumer<AggregateFunction> addBuiltin) {
        new SparkAggregateBuiltins(addBuiltin).registerAll();
    }

    private void addBuiltin(AggregateFunction aggFunc) {
        sink.accept(aggFunc);
    }

    private void registerAll() {
EOF
git show $H:$FE/catalog/FunctionSet.java | sed -n '1403,1454p' >> $N
printf '    }\n}\n' >> $N
```

`<LICENSE 原文 13 行>` 换成 §0 的 license 头。搬过来的段落正文不做任何替换:`SPARK_*` 通过 static import 解析,`addBuiltin(...)` 落到私有方法上。

**改动顺序**:`FunctionSet` 里先改这一项(第 1403 行)，再做 F4b(第 1181 行，然后第 829 行)。

**源处留下什么**:第 1403-1454 行替换为 1 行，第 1455 行的空行保留:

```java
        SparkAggregateBuiltins.register(this::addBuiltin);
```

**配套改动**:
- 在第 51 行 `import com.starrocks.catalog.combinator.StateUnionCombinator;` 之后插入 `import com.starrocks.connector.parser.spark.function.SparkAggregateBuiltins;`;
- `FunctionSet` 原有的 import 一个都不删。`Arrays`、`ScalarType`、`DecimalType`、`ArrayType`、`VarbinaryType`、`FloatType` 在第 1162 行等处还有别的用处。

**验证**:

```bash
diff <(git show $H:$FE/catalog/FunctionSet.java | sed -n '1403,1454p') \
     <(awk '/^    private void registerAll\(\) \{$/{f=1;next} f&&/^    }$/{exit} f' $SP/function/SparkAggregateBuiltins.java)   # 期望为空
git diff $B -- $FE/catalog/FunctionSet.java | grep -c 'SPARK_COLLECT_LIST,\|SPARK_PERCENTILE_APPROX,'   # 期望 0
git diff --color-moved=zebra --color-moved-ws=allow-indentation-change $H -- $FE/catalog/FunctionSet.java $N
```

---

## F9 `MetadataMgr` 库名、表名不区分大小写的回退查找 · b · S5

**源**:`$FE/server/MetadataMgr.java`
- `getTable`,第 543-557 行。第 544-555 行的 `if` 块要替换，锚点：
  - 544:`        if (table == null && dbName != null && tblName != null && SparkCaseInsensitiveNames.isEnabled(context)) {`
  - 555:`        }`(后面紧跟 556 `        return table;`)
- `getDb`,第 264-274 行。第 266-272 行的 `if` 块要替换，锚点：
  - 266:`        if (db == null && dbName != null && SparkCaseInsensitiveNames.isEnabled(context)) {`
  - 272:`        }`(后面紧跟 273 `        return db;`)
- `resolveDbNameIgnoringCase`,第 276-279 行，包括它后面的空行：
  - 276:`    private String resolveDbNameIgnoringCase(ConnectContext context, String catalogName, String dbName) {`
  - 278:`    }`
  - 279:空行

**改动顺序**:先改 544-555,再删 276-279,最后改 266-272。

**源处留下什么**:
- 第 544-555 行(12 行)替换为:

```java
        if (table == null && dbName != null && tblName != null && SparkCaseInsensitiveNames.isEnabled(context)) {
            table = SparkCaseInsensitiveNames.resolveTable(dbName, tblName,
                    db -> getDbExact(context, catalogName, db) != null, () -> listDbNames(context, catalogName),
                    db -> listTableNames(context, catalogName, db), (db, tbl) -> getTableExact(context, catalogName, db, tbl));
        }
```

- 第 276-279 行整段删除。
- 第 266-272 行(7 行)替换为:

```java
        if (db == null && dbName != null && SparkCaseInsensitiveNames.isEnabled(context)) {
            db = SparkCaseInsensitiveNames.resolveDb(dbName, () -> listDbNames(context, catalogName),
                    name -> getDbExact(context, catalogName, name));
        }
```

`getDbExact`、`getTableExact` 的拆分保留，它们的方法体就是基线 `getDb`、`getTable` 的正文。门控 `isEnabled(context)` 也留在原生一侧：原生会话不进入 `if`,也就不会创建 lambda。

**目标**:`$SP/SparkCaseInsensitiveNames.java`(已有文件)。
- import:在第 26 行 `import java.util.TreeSet;` 之后插入以下 4 行:

```java
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
```

- 方法：插在第 112 行(`pick` 的结束 `    }`)和第 113 行空行之后，第 114 行 `    /**`(`writeBack` 的 javadoc)之前。插入的内容如下，末尾带一个空行:

```java
    /**
     * The database whose name equals {@code dbName} ignoring case, for {@code MetadataMgr#getDb} after the exact lookup
     * missed: null when there is none, or when the only match is spelled exactly like {@code dbName}.
     *
     * @param dbNames the names of the databases of the catalog
     * @param exactDb the exact lookup of a database by name
     */
    public static <D> D resolveDb(String dbName, Supplier<? extends Collection<String>> dbNames,
                                  Function<String, D> exactDb) {
        // Spark dialect: the exact name wins, a name that differs by case is the fallback
        String resolved = pick("database", dbName, dbNames.get(), null);
        if (resolved != null && !resolved.equals(dbName)) {
            return exactDb.apply(resolved);
        }
        return null;
    }

    /**
     * The table whose database and table names equal the given ones ignoring case, for {@code MetadataMgr#getTable}
     * after the exact lookup missed; null when there is none.
     */
    public static <T> T resolveTable(String dbName, String tblName, Predicate<String> dbExists,
                                     Supplier<? extends Collection<String>> dbNames,
                                     Function<String, ? extends Collection<String>> tableNames,
                                     BiFunction<String, String, T> exactTable) {
        // Spark dialect: the exact names win, names that differ by case are the fallback
        String realDb = dbExists.test(dbName)
                ? dbName : pick("database", dbName, dbNames.get(), null);
        if (realDb != null) {
            String realTable = pick("table", tblName,
                    tableNames.apply(realDb), realDb);
            if (realTable != null && (!realDb.equals(dbName) || !realTable.equals(tblName))) {
                return exactTable.apply(realDb, realTable);
            }
        }
        return null;
    }

```

机械替换(R 规则，相对 HEAD `MetadataMgr` 原文):
- `SparkCaseInsensitiveNames.pick(` 改为 `pick(`;
- `resolveDbNameIgnoringCase(context, catalogName, dbName)` 改为 `pick("database", dbName, dbNames.get(), null)`;
- `getDbExact(context, catalogName, dbName) != null` 改为 `dbExists.test(dbName)`;
- `listTableNames(context, catalogName, realDb)` 改为 `tableNames.apply(realDb)`;
- `table = getTableExact(context, catalogName, realDb, realTable);` 改为 `return exactTable.apply(realDb, realTable);`;
- `db = getDbExact(context, catalogName, resolved);` 改为 `return exactDb.apply(resolved);`;
- 结尾补 `return null;`。

调用顺序和 HEAD 相同：先做精确查库，没有命中时才列库名，然后列表名，最后精确查表。只有门控成立时，才会创建 lambda、才会调用 `list*`。

**配套改动**:`MetadataMgr` 第 70 行的 `import ...SparkCaseInsensitiveNames;` 保留，不加别的 import(`Supplier` 等只出现在 lambda 的目标类型里)。**和 S4 共用这个文件**:S4 的 F16a/F16b 要往同一个类里加 `canonicalTargetRef`,见"待对齐"第 3 条。

**验证**:

```bash
git diff -U0 $B -- $FE/server/MetadataMgr.java | grep '^+[^+]' | grep -c 'SparkCaseInsensitiveNames'   # 期望 5:import 1 + 两处门控 2 + 两处调用 2
git grep -n 'resolveDbNameIgnoringCase' -- fe/fe-core/src                                            # 期望为空
git diff $H -- $SP/SparkCaseInsensitiveNames.java | grep '^-[^-]'                                      # 期望为空(只增不删)
```

---

## F31 `ScalarOperatorFunctions` 里的 `@ConstantFunction` spark_lower/upper/bool_to_string · a · S5

**源**:`$FE/sql/optimizer/rewrite/ScalarOperatorFunctions.java`
- 第 1565-1583 行：从注释开始，到第三个方法后面的空行。
  - 1565:`    // Spark's UTF8String.toLowerCase/toUpperCase: the Java Unicode case mapping (Locale.ROOT, the mapping of the`
  - 1582:`    }`
  - 1583:空行
  - 下一行 1584:`    @ConstantFunction(name = "replace", argTypes = {VARCHAR, VARCHAR, VARCHAR}, returnType = VARCHAR)`
- 第 96 行:`import java.util.Locale;`,只有这三个方法用到它。

**改动顺序**:先删 1565-1583,再删 96。

**目标**:新建 `$SP/SparkConstantFunctions.java`:

```bash
N=$SP/SparkConstantFunctions.java
cat > $N <<'EOF'
<LICENSE>

package com.starrocks.connector.parser.spark;

import com.starrocks.sql.optimizer.operator.scalar.ConstantOperator;
import com.starrocks.sql.optimizer.rewrite.ConstantFunction;

import java.util.Locale;

import static com.starrocks.type.PrimitiveType.BOOLEAN;
import static com.starrocks.type.PrimitiveType.VARCHAR;

/**
 * The frontend constant folding of the Spark dialect functions, registered by {@code ScalarOperatorEvaluator} next to
 * ScalarOperatorFunctions (phase 2 batch 5a, F31). spark_double_to_string/spark_float_to_string must never be added
 * here: their digits follow the JVM of the Spark cluster (SparkFunctionAlignmentTest
 * #testDoubleToStringIsNotFoldedInTheFrontend checks ScalarOperatorFunctions only).
 */
public final class SparkConstantFunctions {
    private SparkConstantFunctions() {
    }

EOF
git show $H:$FE/sql/optimizer/rewrite/ScalarOperatorFunctions.java | sed -n '1565,1582p' >> $N
printf '}\n' >> $N
```

搬过来的段落不做任何替换。

**源处留下什么**:第 1565-1583 行整段删除。删完以后，第 1563 行的 `    }` 后面是空行，再后面是 `replace`,和基线一样。

**配套改动(注册，属于 F31)**:`$FE/sql/optimizer/rewrite/ScalarOperatorEvaluator.java`
- 第 82-84 行:

```
82:        for (Method method : ListUtils.union(
83:                Lists.newArrayList(clazz.getDeclaredMethods()),
84:                Lists.newArrayList(metaFunctions.getDeclaredMethods()))) {
```

  替换为:

```java
        for (Method method : ListUtils.union(ListUtils.union(
                Lists.newArrayList(clazz.getDeclaredMethods()),
                Lists.newArrayList(metaFunctions.getDeclaredMethods())),
                Lists.newArrayList(SparkConstantFunctions.class.getDeclaredMethods()))) {
```

- 在第 27 行 `import com.starrocks.connector.parser.spark.SparkConstantFolding;` 之后插入 `import com.starrocks.connector.parser.spark.SparkConstantFunctions;`。
- 先改 82-84,再加 import。
- 函数签名在 `ImmutableMap.Builder` 里不重复(三个名字都只在新类里有),顺序无关;`FunctionInvoker` 用 `method.invoke(null, ...)` 调用，新类和方法都是 public。

**验证**:

```bash
diff <(git show $H:$FE/sql/optimizer/rewrite/ScalarOperatorFunctions.java | sed -n '1565,1582p') \
     <(sed -n '/^    \/\/ Spark.s UTF8String/,/^}$/p' $SP/SparkConstantFunctions.java | sed '$d')   # 期望为空
git diff $B -- $FE/sql/optimizer/rewrite/ScalarOperatorFunctions.java   # 期望为空(恢复成基线)
git grep -n 'spark_lower\|spark_bool_to_string' -- $FE/sql/optimizer/rewrite   # 期望为空
```

---

## F32a/F32b `MultiDistinctByCTERewriter` 分派到 Spark 去重 · b + a · S5

**源**:`$FE/sql/optimizer/rule/transformation/MultiDistinctByCTERewriter.java`
- (a) F32b:第 313-408 行，块注释、`buildSparkDistinctAggCTEConsume` 方法，以及后面的空行。
  - 313:`    /*`
  - 314:`     * Spark's sum/avg are not ordinary aggregates: their result type and rounding are Spark specific, so they`
  - 331:`    private OptExpression buildSparkDistinctAggCTEConsume(ColumnRefOperator aggDistinctRef,`
  - 406:`        return OptExpression.create(finalAggregate, OptExpression.create(dedupAggregate, dedupInput));`
  - 407:`    }`
  - 408:空行(下一行 409 是 `    private CallOperator buildDistinctAggCall(CallOperator avgCallOperator, String functionName) {`)
- (b) F32a:第 245-247 行:

```
245:            if (RewriteMultiDistinctRule.isSparkDistinctAggregate(aggCallOperator)) {
246:                allCteConsumes.offer(buildSparkDistinctAggCTEConsume(distinctAggRef, aggCallOperator, aggregate,
247:                        cteProduce, factory, projectionMap));
```

- import:第 28-29 行，只有搬走的方法用到它们:

```
28:import com.starrocks.sql.common.ErrorType;
29:import com.starrocks.sql.common.StarRocksPlannerException;
```

**改动顺序**:先删 313-408,再改 245-247,再删 28-29,最后在第 22 行之后加 import。

**目标**:新建 `$SP/plan/SparkDistinctAggRewriter.java`:

```bash
N=$SP/plan/SparkDistinctAggRewriter.java
mkdir -p $SP/plan
cat > $N <<'EOF'
<LICENSE>

package com.starrocks.connector.parser.spark.plan;

import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import com.starrocks.sql.common.ErrorType;
import com.starrocks.sql.common.StarRocksPlannerException;
import com.starrocks.sql.optimizer.OptExpression;
import com.starrocks.sql.optimizer.base.ColumnRefFactory;
import com.starrocks.sql.optimizer.base.ColumnRefSet;
import com.starrocks.sql.optimizer.operator.Operator;
import com.starrocks.sql.optimizer.operator.logical.LogicalAggregationOperator;
import com.starrocks.sql.optimizer.operator.logical.LogicalCTEConsumeOperator;
import com.starrocks.sql.optimizer.operator.logical.LogicalProjectOperator;
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;
import com.starrocks.sql.optimizer.operator.scalar.ColumnRefOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;
import com.starrocks.sql.optimizer.rewrite.ReplaceColumnRefRewriter;

import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

/**
 * The CTE rewrite of a Spark DISTINCT aggregate (spark_sum, spark_avg, spark_percentile_approx), called by
 * {@code MultiDistinctByCTERewriter} for every call {@link SparkAggregates#isSparkDistinctAggregate} accepts (phase 2
 * batch 5a, F32b).
 */
public final class SparkDistinctAggRewriter {
    private SparkDistinctAggRewriter() {
    }

EOF
git show $H:$FE/sql/optimizer/rule/transformation/MultiDistinctByCTERewriter.java | sed -n '313,407p' \
  | sed -e 's/^    private OptExpression buildSparkDistinctAggCTEConsume(ColumnRefOperator aggDistinctRef,$/    public static OptExpression build(ColumnRefOperator aggDistinctRef,/' \
        -e 's/^                                                          Map<ColumnRefOperator, ScalarOperator> projectionMap) {$/                                      Map<ColumnRefOperator, ScalarOperator> projectionMap,\n                                      BiFunction<OptExpression, ColumnRefSet, LogicalCTEConsumeOperator> buildCteConsume) {/' \
        -e 's/^                                                          /                                      /' \
        -e 's/buildCteConsume(cteProduce, cteConsumeRequiredColumns, factory)/buildCteConsume.apply(cteProduce, cteConsumeRequiredColumns)/' \
  >> $N
printf '}\n' >> $N
```

机械替换(R 规则，上面的 sed 已经做完，这里逐条列出供审查):
1. 方法签名 `private OptExpression buildSparkDistinctAggCTEConsume(` 改为 `public static OptExpression build(`;
2. 参数续行的对齐：从 58 个空格改为 38 个空格，对齐到新的 `build(`;
3. 最后一个参数后面新增一个参数 `BiFunction<OptExpression, ColumnRefSet, LogicalCTEConsumeOperator> buildCteConsume`;
4. 第 341 行的 `buildCteConsume(cteProduce, cteConsumeRequiredColumns, factory)` 改为 `buildCteConsume.apply(cteProduce, cteConsumeRequiredColumns)`。

块注释(313-330)和方法体其余部分逐字不变。

**源处留下什么**:
- 第 313-408 行整段删除。删完以后，第 311 行的 `    }` 后面是空行，再后面是 `buildDistinctAggCall`,和基线一样。
- 第 245-247 行替换为下面 4 行，第 248 行 `projectionMap.put(distinctAggRef, distinctAggRef);` 不动:

```java
            if (SparkAggregates.isSparkDistinctAggregate(aggCallOperator)) {
                allCteConsumes.offer(SparkDistinctAggRewriter.build(distinctAggRef, aggCallOperator, aggregate,
                        cteProduce, factory, projectionMap,
                        (produce, columns) -> buildCteConsume(produce, columns, factory)));
```

**配套改动**:
- 删第 28-29 行(见上);
- 在第 22 行 `import com.starrocks.catalog.FunctionSet;` 之后插入:

```java
import com.starrocks.connector.parser.spark.plan.SparkAggregates;
import com.starrocks.connector.parser.spark.plan.SparkDistinctAggRewriter;
```

- 其他 import(`ColumnRefSet`、`ReplaceColumnRefRewriter`、`LogicalProjectOperator`、`Operator`、`Collectors`)在第 184、434-518 行还要用，保留;
- `buildCteConsume`(HEAD 第 501 行)保持 `private`,不改可见性，通过 lambda 传给 Spark 类;
- 依赖 F33a 先建好 `SparkAggregates`。

**验证**:

```bash
git diff --color-moved=zebra --color-moved-ws=allow-indentation-change $H -- \
  $FE/sql/optimizer/rule/transformation/MultiDistinctByCTERewriter.java $SP/plan/SparkDistinctAggRewriter.java
# 除签名 6 行、apply 1 行、调用处 4 行和 import 之外，不能有未着"移动"色的 +/- 行
git diff -U0 $B -- $FE/sql/optimizer/rule/transformation/MultiDistinctByCTERewriter.java | grep '^[-+][^-+]'
# 期望：只剩两行 import(+)、调用处 if 4 行 + put 1 行(+)、"} else if (...COUNT) ||"(-/+ 各一行)
```

## F33a/F33b `RewriteMultiDistinctRule` · a + b · S5

**源**:`$FE/sql/optimizer/rule/transformation/RewriteMultiDistinctRule.java`
- (a) F33a:第 110-122 行，两段注释、`isSparkDistinctAggregate`、`containsSparkDistinctAggregate`,以及后面的空行:
  - 110:`    // spark_percentile_approx (N-I5 of the second 2026-11-11 review) is deduplicated the same way: its summary`
  - 112:`    static boolean isSparkDistinctAggregate(CallOperator call) {`
  - 118:`    private static boolean containsSparkDistinctAggregate(LogicalAggregationOperator agg) {`
  - 121:`    }`
  - 122:空行(下一行 123 是 `    private boolean isComplexConstantCountDistinct(OptExpression input) {`)
- (b) F33b 的第 2 处，第 161-170 行(161 是空行)。锚点：
  - 162:`        // Spark distinct aggregates have to go through the CTE rewriter regardless of the one tablet shortcuts,`
  - 164:`        if (containsSparkDistinctAggregate(agg)) {`
  - 170:`        }`
- (b) F33b 的第 1 处，第 71-75 行:
  - 71:`        // The Spark aggregates keep Spark semantics, so they cannot become multi_distinct_* functions and the`
  - 74:`        // explicit deduplication aggregation instead.`
  - 75:`        if (containsSparkDistinctAggregate(agg)) {`

**改动顺序**:先删 161-170 中的注释并改调用(见下),再删 110-122,最后改 71-75 和 import。在文件里的位置从下往上是 161 → 110 → 71,先做 161 的改动，110-122 的行号就不会变。

**目标**:新建 `$SP/plan/SparkAggregates.java`。这个类同时承接 F34。

```bash
N=$SP/plan/SparkAggregates.java
cat > $N <<'EOF'
<LICENSE>

package com.starrocks.connector.parser.spark.plan;

import com.starrocks.catalog.FunctionSet;
import com.starrocks.sql.optimizer.operator.logical.LogicalAggregationOperator;
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;

/**
 * Which Spark aggregates the native optimizer rules must keep away from the multi_distinct and two stage rewrites
 * (phase 2 batch 5a, F33a and F34). The Spark aggregates keep Spark semantics, so they cannot become multi_distinct_*
 * functions and the two stage aggregate rule refuses them: the DISTINCT marker would survive into a single phase
 * aggregate whose backend implementation ignores it. The CTE rewriter removes DISTINCT into an explicit
 * deduplication aggregation instead (SparkDistinctAggRewriter).
 */
public final class SparkAggregates {
    private SparkAggregates() {
    }

EOF
git show $H:$FE/sql/optimizer/rule/transformation/RewriteMultiDistinctRule.java | sed -n '110,122p' \
  | sed -e 's/^    static boolean isSparkDistinctAggregate(/    public static boolean isSparkDistinctAggregate(/' \
        -e 's/^    private static boolean containsSparkDistinctAggregate(/    public static boolean containsSparkDistinctAggregate(/' \
        -e 's/RewriteMultiDistinctRule::isSparkDistinctAggregate/SparkAggregates::isSparkDistinctAggregate/' \
  >> $N
cat >> $N <<'EOF'
    // group_concat distinct or avg distinct is not support two stage aggregate (SplitAggregateRule).
    // spark_sum(distinct) keeps the Spark overflow semantics only when the distinct values are
    // deduplicated first (the multi-phase plan removes DISTINCT before the final aggregation), so it
    // must not be rewritten to multi_distinct_sum by the two stage rule.
    public static boolean isTwoStageUnsafeDistinct(String fnName) {
        return FunctionSet.SPARK_AVG.equalsIgnoreCase(fnName)
                || FunctionSet.SPARK_SUM.equalsIgnoreCase(fnName)
                || FunctionSet.SPARK_PERCENTILE_APPROX.equalsIgnoreCase(fnName);
    }
}
EOF
```

机械替换(R 规则):
1. `static boolean isSparkDistinctAggregate(` 改为 `public static boolean isSparkDistinctAggregate(`;
2. `private static boolean containsSparkDistinctAggregate(` 改为 `public static boolean containsSparkDistinctAggregate(`;
3. `RewriteMultiDistinctRule::isSparkDistinctAggregate` 改为 `SparkAggregates::isSparkDistinctAggregate`。

第 71-74 行的注释并进了类的 javadoc;`isTwoStageUnsafeDistinct` 的注释来自 `SplitAggregateRule` 第 182-184 行;返回式来自 `SplitAggregateRule` 第 188-190 行，去掉了每行开头的 `|| ` 和末尾的 `) {`。

**源处留下什么**:
- 第 162-164 行:

```
162:        // Spark distinct aggregates have to go through the CTE rewriter regardless of the one tablet shortcuts,
163:        // because the multi function rewriter has no fused equivalent for them.
164:        if (containsSparkDistinctAggregate(agg)) {
```

  替换为:

```java
        // Spark: the CTE rewriter is the only one that removes DISTINCT of a Spark aggregate, see SparkAggregates
        if (SparkAggregates.containsSparkDistinctAggregate(agg)) {
```

  第 161 行的空行、第 165-170 行(cbo_cte_reuse 检查、`return true;`)和第 171 行的空行都保留。分支本身属于 (b) 类，原样留下。
- 第 110-122 行整段删除。
- 第 71-75 行替换为下面 2 行，第 76-77 行(`            return true;`、`        }`)和第 78 行的空行保留:

```java
        // Spark: a Spark DISTINCT aggregate goes to the CTE rewriter, see SparkAggregates
        if (SparkAggregates.containsSparkDistinctAggregate(agg)) {
```

**配套改动**:
- 在第 23 行 `import com.starrocks.common.FeConstants;` 之后插入 `import com.starrocks.connector.parser.spark.plan.SparkAggregates;`;
- `ErrorType`、`StarRocksPlannerException`、`FunctionSet` 在基线里本来就有，留下的分支和 `COUNT`、`ANY_VALUE` 还要用，保留。

**验证**:

```bash
git grep -n 'isSparkDistinctAggregate\|containsSparkDistinctAggregate' -- fe/fe-core/src/main
# 期望：只在 SparkAggregates(定义)、RewriteMultiDistinctRule(2 处 SparkAggregates.contains...)、MultiDistinctByCTERewriter(1 处)
# 搬过去的 12 行(110-121)按 R1-R3 替换后应逐行出现在 SparkAggregates 里(输出为空):
diff <(git show $H:$FE/sql/optimizer/rule/transformation/RewriteMultiDistinctRule.java | sed -n '110,121p' \
        | sed 's/^    static boolean/    public static boolean/; s/^    private static boolean/    public static boolean/; s/RewriteMultiDistinctRule::/SparkAggregates::/') \
     <(sed -n '/^    \/\/ spark_percentile_approx (N-I5/,/^                .anyMatch(SparkAggregates::isSparkDistinctAggregate);$/{p}' $SP/plan/SparkAggregates.java; echo '    }')
git diff --color-moved=zebra $H -- $FE/sql/optimizer/rule/transformation/RewriteMultiDistinctRule.java $SP/plan/SparkAggregates.java
```

## F34 `SplitAggregateRule` 不能两阶段的 distinct 名单 · b · S5

**源**:`$FE/sql/optimizer/rule/transformation/SplitAggregateRule.java`
- 第 187-190 行:

```
187:        if (FunctionSet.GROUP_CONCAT.equalsIgnoreCase(fnName) || FunctionSet.AVG.equalsIgnoreCase(fnName)
188:                || FunctionSet.SPARK_AVG.equalsIgnoreCase(fnName)
189:                || FunctionSet.SPARK_SUM.equalsIgnoreCase(fnName)
190:                || FunctionSet.SPARK_PERCENTILE_APPROX.equalsIgnoreCase(fnName)) {
```

- 第 181-184 行:

```
181:        // 3. group_concat distinct or avg distinct is not support two stage aggregate.
182:        //    spark_sum(distinct) keeps the Spark overflow semantics only when the distinct values are
183:        //    deduplicated first (the multi-phase plan removes DISTINCT before the final aggregation), so it
184:        //    must not be rewritten to multi_distinct_sum by the two stage rule.
```

**改动顺序**:先改 187-190,再改 181-184,最后加 import。

**目标**:`SparkAggregates.isTwoStageUnsafeDistinct`(F33a 已经建好)。

**源处留下什么**:
- 第 187-190 行替换为:

```java
        if (FunctionSet.GROUP_CONCAT.equalsIgnoreCase(fnName) || FunctionSet.AVG.equalsIgnoreCase(fnName)
                || SparkAggregates.isTwoStageUnsafeDistinct(fnName)) {
```

- 第 181-184 行替换为基线原文(注意末尾**没有**句号):

```java
        // 3. group_concat distinct or avg distinct is not support two stage aggregate
```

**配套改动**:在第 21 行 `import com.starrocks.catalog.FunctionSet;` 之后插入 `import com.starrocks.connector.parser.spark.plan.SparkAggregates;`。

**验证**:

```bash
git diff -U0 $B -- $FE/sql/optimizer/rule/transformation/SplitAggregateRule.java | grep '^[-+][^-+]'
# 期望 1 行 -(基线的 "...AVG.equalsIgnoreCase(fnName)) {")和 3 行 +(import、"...AVG.equalsIgnoreCase(fnName)"、"|| SparkAggregates.isTwoStageUnsafeDistinct(fnName)) {")
```

---

## F40 `DistinctAggChecker` 搬进 Spark 包 · a · S5

**源**:`$FE/sql/optimizer/validate/DistinctAggChecker.java`。这是 HEAD 新加的文件，全文 1-133 行，基线里没有。

**目标**:`$SP/plan/SparkDistinctAggChecker.java`。用 `git mv` 移动，保留重命名检测。

```bash
git mv $FE/sql/optimizer/validate/DistinctAggChecker.java $SP/plan/SparkDistinctAggChecker.java
N=$SP/plan/SparkDistinctAggChecker.java
sed -i -e 's/^package com\.starrocks\.sql\.optimizer\.validate;$/package com.starrocks.connector.parser.spark.plan;/' \
       -e 's/^import com\.starrocks\.sql\.optimizer\.task\.TaskContext;$/import com.starrocks.sql.optimizer.task.TaskContext;\nimport com.starrocks.sql.optimizer.validate.PlanValidator;/' \
       -e 's/\bDistinctAggChecker\b/SparkDistinctAggChecker/g' $N
```

机械替换(R 规则):
1. 第 15 行 package 改为 `package com.starrocks.connector.parser.spark.plan;`;
2. 在第 26 行 `import com.starrocks.sql.optimizer.task.TaskContext;` 之后新增 `import com.starrocks.sql.optimizer.validate.PlanValidator;`,因为 `implements PlanValidator.Checker` 原来靠同包可见;
3. 类名 `DistinctAggChecker` 改为 `SparkDistinctAggChecker`,共 4 处:第 54、74(两次)、76、79 行。javadoc 里没有出现类名，`\b` 不会误伤 `PlanFragmentBuilder` 等。

`PlanValidator.Checker` 是 public 接口(PlanValidator:135),跨包实现没有问题。`BACKEND_DEDUPLICATES`、`EXECUTION_DEDUPLICATES` 保持包可见，测试没有引用它们。

**源处留下什么**:原文件不再存在(由 `git mv` 移走)。注册行在 `PlanValidator`(F41,c 类)，只改名字和 import:
- `$FE/sql/optimizer/validate/PlanValidator.java` 第 64 行 `                DistinctAggChecker.getInstance());` 改为 `                SparkDistinctAggChecker.getInstance());`;
- 在第 19 行 `import com.starrocks.common.profile.Tracers;` 之后插入 `import com.starrocks.connector.parser.spark.plan.SparkDistinctAggChecker;`;
- 先改第 64 行，再加 import。

**配套改动**:
- `Tracers.watchScope(checker.getClass().getSimpleName())` 的计时项名字会从 `DistinctAggChecker` 变成 `SparkDistinctAggChecker`。这个检查器是 HEAD 新加的，基线没有这一项，所以不算原生回归。`PartitionBasedMvRefreshProcessorOlapTest:2745` 列出的检查器名单里也没有它。
- `$FE/sql/optimizer/operator/scalar/CallOperator.java:58` 的注释提到了 `DistinctAggChecker`。这个文件不归 S5,本清单不改，登记在"待对齐"第 6 条。

**验证**:

```bash
git diff -M --stat $H                                          # 期望显示 DistinctAggChecker.java => .../plan/SparkDistinctAggChecker.java
git diff -M $H -- $FE/sql/optimizer/validate/DistinctAggChecker.java $SP/plan/SparkDistinctAggChecker.java | grep '^[-+][^-+]'
# 期望只有 package 1 对、import 1 行、类名所在的 4 行(各一对 -/+)
git grep -n '\bDistinctAggChecker\b' -- fe/fe-core/src/main   # 期望只剩 CallOperator.java:58 的注释
```

## F42a/F42b `TypeChecker` 里 Spark percentile_approx 的参数检查 · a + b · S5

**源**:`$FE/sql/optimizer/validate/TypeChecker.java`。这三个方法都在 `private static class Visitor`(第 85 行)里，缩进 8 个空格。
- (b) F42b:第 546 行 `                    checkSparkPercentileApprox(arguments);`。它在 `case SPARK_PERCENTILE_APPROX:`(第 545 行)下面，这个 case 保留在原生(施工说明 §1 F42b)。
- (a) F42a:第 407-493 行，从 javadoc 到第三个方法后面的空行：
  - 407:`        /**`
  - 408:`         * Check the Spark percentile_approx arguments: a constant percentage between 0 and 1, a constant array`
  - 412:`        private void checkSparkPercentileApprox(List<ScalarOperator> arguments) {`
  - 419:`        private void checkSparkPercentileParameter(ScalarOperator percentileArg) {`
  - 492:`        }`
  - 493:空行(下一行 494 是 `        private void checkPercentileApproxWeighted(List<ScalarOperator> arguments) {`)
- 第 34 行 `import com.starrocks.sql.optimizer.operator.scalar.CastOperator;`:只有第 428 行(搬走的段落里)用到它。

**依赖**:搬走的代码引用了 `TypeChecker` 的私有成员 `PREFIX`(第 69 行，值是 `"Type check failed."`)和 Visitor 的私有方法 `validatePercentileValue(double, String)`(第 313 行)。处理办法:
- `validatePercentileValue` 通过 `DoubleConsumer` 传进来，不改原生的可见性;
- `PREFIX` 在新类里复制一份，值相同(见"待对齐"第 5 条)。

**改动顺序**:先改 546,再删 407-493,再删 34,最后在第 17 行之前插 import。

**目标**:新建 `$SP/plan/SparkPercentileApproxChecks.java`:

```bash
N=$SP/plan/SparkPercentileApproxChecks.java
cat > $N <<'EOF'
<LICENSE>

package com.starrocks.connector.parser.spark.plan;

import com.starrocks.sql.common.ErrorType;
import com.starrocks.sql.common.StarRocksPlannerException;
import com.starrocks.sql.optimizer.operator.scalar.ArrayOperator;
import com.starrocks.sql.optimizer.operator.scalar.CastOperator;
import com.starrocks.sql.optimizer.operator.scalar.ConstantOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;

import java.util.List;
import java.util.function.DoubleConsumer;

/**
 * The plan validation of the arguments of spark_percentile_approx, called by {@code TypeChecker} for the
 * SPARK_PERCENTILE_APPROX case (phase 2 batch 5a, F42a).
 */
public final class SparkPercentileApproxChecks {
    // the message prefix of TypeChecker (TypeChecker.PREFIX), so the messages stay byte-identical
    private static final String PREFIX = "Type check failed.";

    private SparkPercentileApproxChecks() {
    }

EOF
git show $H:$FE/sql/optimizer/validate/TypeChecker.java | sed -n '407,492p' \
  | sed -e 's/^    //' \
        -e 's/^    private void checkSparkPercentileApprox(List<ScalarOperator> arguments) {$/    public static void check(List<ScalarOperator> arguments, DoubleConsumer validatePercentileValue) {/' \
        -e 's/checkSparkPercentileParameter(arguments\.get(1));/checkSparkPercentileParameter(arguments.get(1), validatePercentileValue);/' \
        -e 's/^    private void checkSparkPercentileParameter(ScalarOperator percentileArg) {$/    private static void checkSparkPercentileParameter(ScalarOperator percentileArg,\n                                                      DoubleConsumer validatePercentileValue) {/' \
        -e 's/^    private void checkSparkAccuracyParameter(/    private static void checkSparkAccuracyParameter(/' \
  | sed -E 's/validatePercentileValue\((.*), "percentile_approx"\);/validatePercentileValue.accept(\1);/' \
  >> $N
printf '}\n' >> $N
```

机械替换(R 规则):
1. 整段左移 4 个空格(从内部类的成员变成顶层类的成员);
2. `private void checkSparkPercentileApprox(List<ScalarOperator> arguments)` 改为 `public static void check(List<ScalarOperator> arguments, DoubleConsumer validatePercentileValue)`;
3. `checkSparkPercentileParameter(arguments.get(1))` 改为 `checkSparkPercentileParameter(arguments.get(1), validatePercentileValue)`;
4. `private void checkSparkPercentileParameter(ScalarOperator percentileArg)` 改为 `private static void ...(ScalarOperator percentileArg,` 并在下一行续写 `DoubleConsumer validatePercentileValue)`;
5. `private void checkSparkAccuracyParameter(` 改为 `private static void checkSparkAccuracyParameter(`;
6. 两处 `validatePercentileValue(X, "percentile_approx");` 改为 `validatePercentileValue.accept(X);`,分别是 HEAD 第 443 行(`((ConstantOperator) element).getDouble()`)和第 462 行(`constant.getDouble()`)。

**源处留下什么**:
- 第 546 行替换为:

```java
                    SparkPercentileApproxChecks.check(arguments, value -> validatePercentileValue(value, "percentile_approx"));
```

  这一行长 112,不超过 130。lambda 只在 `SPARK_PERCENTILE_APPROX` 这个 case 里创建，原生聚合不会走到。第 545 行和第 547-552 行不动。
- 第 407-493 行整段删除。删完以后，第 405 行的 `        }` 后面是空行，再后面是 `checkPercentileApproxWeighted`,和基线一样。
- 第 34 行整行删除。

**配套改动**:
- 在第 17 行 `import com.starrocks.sql.common.ErrorType;` 之前插入 `import com.starrocks.connector.parser.spark.plan.SparkPercentileApproxChecks;`(第 16 行是 package 后面的空行);
- 第 64 行 `import static com.starrocks.catalog.FunctionSet.SPARK_PERCENTILE_APPROX;` 保留，case 标签要用;
- `ArrayOperator`、`ConstantOperator` 在第 292、296 等行还要用，保留。

**验证**:

```bash
git diff --color-moved=zebra --color-moved-ws=allow-indentation-change $H -- $FE/sql/optimizer/validate/TypeChecker.java $N
git diff -U0 $B -- $FE/sql/optimizer/validate/TypeChecker.java | grep '^[-+][^-+]'
# 期望:+import SparkPercentileApproxChecks、+import static SPARK_PERCENTILE_APPROX、+case 块 8 行(其中调用行是 SparkPercentileApproxChecks.check)
git grep -n 'checkSparkPercentile\|checkSparkAccuracy' -- $FE/sql/optimizer/validate   # 期望为空
git grep -c '"percentile_approx"' -- $N                                                 # 期望 0(名字由调用方的 lambda 给出)
```

---

## 1. 本流水线改动的全部文件

修改(29 个):
- F1:`$FE/alter/AlterJobMgr.java`、`$FE/backup/mv/MVRestoreUpdater.java`、`$FE/catalog/DictionaryMgr.java`、`$FE/connector/iceberg/IcebergRewriteDataJob.java`、`$FE/http/rest/TableQueryPlanAction.java`、`$FE/load/DeleteMgr.java`、`$FE/qe/ConnectContext.java`、`$FE/qe/SimpleExecutor.java`、`$FE/qe/StmtExecutor.java`、`$FE/scheduler/mv/MVRefreshProcessor.java`、`$FE/scheduler/mv/MVRefreshSchemaChecker.java`、`$FE/sql/analyzer/MaterializedViewAnalyzer.java`、`$FE/sql/analyzer/mv/IvmRefreshDefinition.java`、`$FE/sql/ast/CreateRoutineLoadStmt.java`、`$FE/sql/common/SqlWithIdUtils.java`、`$FE/sql/spm/SPMAutoCapturer.java`、`$FE/sql/spm/SPMPlanner.java`、`$FE/sql/optimizer/rule/transformation/materialization/MvUtils.java`;
- F2:`$FE/catalog/ConnectorView.java`;
- F4b、F4d:`$FE/catalog/FunctionSet.java`;
- F9:`$FE/server/MetadataMgr.java`、`$SP/SparkCaseInsensitiveNames.java`(和 S4 共用);
- F31:`$FE/sql/optimizer/rewrite/ScalarOperatorFunctions.java`、`$FE/sql/optimizer/rewrite/ScalarOperatorEvaluator.java`;
- F32a/b:`$FE/sql/optimizer/rule/transformation/MultiDistinctByCTERewriter.java`;
- F33a/b:`$FE/sql/optimizer/rule/transformation/RewriteMultiDistinctRule.java`;
- F34:`$FE/sql/optimizer/rule/transformation/SplitAggregateRule.java`;
- F40:`$FE/sql/optimizer/validate/PlanValidator.java`(只改注册名和 import);
- F42a/b:`$FE/sql/optimizer/validate/TypeChecker.java`。

(F1 18 个文件，含 `ConnectContext`;其余 11 个。)

新建(6 个主代码文件、1 个测试文件):
- `$SP/function/SparkFunctionNames.java`(F4b)
- `$SP/function/SparkAggregateBuiltins.java`(F4d)
- `$SP/SparkConstantFunctions.java`(F31)
- `$SP/plan/SparkDistinctAggRewriter.java`(F32b)
- `$SP/plan/SparkAggregates.java`(F33a、F34)
- `$SP/plan/SparkPercentileApproxChecks.java`(F42a)
- `fe/fe-core/src/test/java/com/starrocks/sql/parser/SqlParserInternalTest.java`(F1-T)

移动(1 个):`$FE/sql/optimizer/validate/DistinctAggChecker.java` 移到 `$SP/plan/SparkDistinctAggChecker.java`(F40,`git mv`)。

不改:`SqlParser.java`(审计代理已加 `parseInternal`)、`SparkDialectHooks.java`(审计代理的文件)、`HiveView.java`(F3,d 类)、`CallOperator.java`(注释，见"待对齐"第 6 条)。没有 BE 文件，也没有 CMake 改动。

建议的施工顺序：先做 F33a(建好 `SparkAggregates`),再做 F32、F34;F4d 先于 F4b;其余各项互不依赖。

## 2. 单独编译命令(只列命令，不执行)

```bash
cd /home/app/workspaces/starrocks/sr-worktrees/port41/fe
mvn -o -pl fe-core compile -Dcheckstyle.skip
# 带上测试源码一起编译(F1-T 和现有测试都不改，只确认还能编过):
mvn -o -pl fe-core test-compile -Dcheckstyle.skip
# 本流水线的定向测试:
mvn -o -pl fe-core test -Dcheckstyle.skip \
  -Dtest='SqlParserInternalTest,SparkStatementDialectGuardTest,DistinctAggGuardTest,SparkPercentileApproxAlignmentTest,SparkFunctionAlignmentTest,TrinoDialectDowngradeTest,HiveViewTest'
# 最后跑一次 checkstyle(import 顺序、行宽):
mvn -o -pl fe-core checkstyle:check
```

## 3. 待需求负责人决定或对齐的事

1. **F4d 的 Consumer 类型**(已按正确的写法列在清单里，请确认):施工说明 §1 写的是 `Consumer<Function>`,这会让 `this::addBuiltin` 选中 `addBuiltin(Function)`,9 个 Spark 聚合的 `_state`、`_merge`、`_union`、`_combine` 组合子就不再注册，原生行为也会跟着变。清单改用 `Consumer<AggregateFunction>`。
2. **F4b 不用 `.addAll`**:HEAD 的字段是 `ImmutableSet.of(...)`,没有 builder。清单把 Spark 名单挪到唯一的读取点,`isNotAlwaysNullResultWithNullParamFunctions` 里多一个 `|| SparkFunctionNames.NULL_ARG_NO_FOLD.contains(funcName)`,结果和原来相同，原生正文只多 1 行。如果坚持要 `.addAll`,就得把第 820 行改成 builder,会多改 2 行原生代码。
3. **`SparkCaseInsensitiveNames` 由 S4、S5 共用**:S4 的 F16a/F16b 要往同一个类里加 `canonicalTargetRef`。S5 的插入点是 `pick` 之后、`writeBack` 之前，加的是 4 行 `java.util.function.*` import。请让 S4 把方法放在类末尾(最后一个 `}` 之前),把 import 放在别的位置或先和 S5 对一下，这样两个 worktree 合并时不会冲突。F9 的签名是 `resolveDb(dbName, Supplier dbNames, Function exactDb)` 和 `resolveTable(dbName, tblName, Predicate dbExists, Supplier dbNames, Function tableNames, BiFunction exactTable)`,不是契约 §1.4 字面上的 `(context, catalog, name, lookup)`。原因是 `getDbExact`、`getTableExact` 是私有方法，只能通过 lambda 传进来，而且这样原生会话不会创建任何对象。
4. **契约 §1.5 的单测设计有一处不成立**:Trino 解析出来的语句，`getParsedDialect()` 是 `STARROCKS`,不是 `TRINO`(HEAD 里只有 `SparkDialect` 会调 `setParsedDialect`)。F1-T 改用 `ConnectContext.isRelationAliasCaseInsensitive()` 区分 Trino 解析成功和回退。请审计代理确认，或者修订契约。
5. **F42a 的 `PREFIX` 复制了一份**:`TypeChecker.PREFIX` 是 private。新类里复制了同样的字面量 `"Type check failed."`,这样不用改原生的可见性。另一个办法是把 `TypeChecker.PREFIX` 改成 public(原生改 1 个修饰符)。请二选一，清单目前按复制写。
6. **`CallOperator.java:58` 的注释还写着 `DistinctAggChecker`**:这个文件不在 S5 的范围里(F37/F38 一类)。改名以后，注释应当改成 `SparkDistinctAggChecker`。请指定由谁顺手改，或者登记为 phase2-later。
7. **F31 的测试守卫变弱了**:`SparkFunctionAlignmentTest#testDoubleToStringIsNotFoldedInTheFrontend` 只扫描 `ScalarOperatorFunctions` 的方法。三个 Spark 常量函数搬走以后，如果以后有人往 `SparkConstantFunctions` 里加 `spark_double_to_string`,这个守卫发现不了。"测试一条不改"不允许现在改它，所以只在新类的 javadoc 里写明。是否在 5b 补这条断言，请人定。
8. **F2 按 R3 做**:`parseViewDefinition` 已取消，S5 没有要和 `SparkDialectHooks` 核对的钩子名。本流水线用到的契约名只有 `SqlParser.parseInternal`,和工作树里审计代理写的签名一致。
