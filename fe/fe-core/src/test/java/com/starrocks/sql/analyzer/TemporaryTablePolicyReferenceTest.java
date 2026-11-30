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

package com.starrocks.sql.analyzer;

import com.starrocks.catalog.Column;
import com.starrocks.catalog.TableName;
import com.starrocks.common.FeConstants;
import com.starrocks.qe.ConnectContext;
import com.starrocks.sql.ast.AstTraverser;
import com.starrocks.sql.ast.Relation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.TableRelation;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.utframe.StarRocksAssert;
import com.starrocks.utframe.UtFrameUtils;
import mockit.Mock;
import mockit.MockUp;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * A row access or column masking policy may read other tables, a mapping table typically. The session that is
 * restricted by the policy must not be able to replace such a table with a temporary table of the same name: every
 * table a policy reads is the permanent one. The tables of the statement itself keep the native rule.
 */
public class TemporaryTablePolicyReferenceTest {
    private static ConnectContext ctx;

    private static final String DUP = "(k int, v int) duplicate key(k) distributed by hash(k) buckets 1 "
            + "properties('replication_num'='1')";

    @BeforeAll
    public static void beforeClass() throws Exception {
        FeConstants.runningUnitTest = true;
        UtFrameUtils.createMinStarRocksCluster();
        ctx = UtFrameUtils.createDefaultCtx();
        ctx.setSessionId(UUID.randomUUID());
        StarRocksAssert starRocksAssert = new StarRocksAssert(ctx);
        starRocksAssert.withDatabase("tpq").useDatabase("tpq");
        starRocksAssert.withTable("create table tpq.guarded " + DUP);
        starRocksAssert.withTable("create table tpq.other " + DUP);
        starRocksAssert.withTable("create table tpq.allow " + DUP);
        starRocksAssert.withView("create view tpq.allow_view as select k from tpq.allow");
        starRocksAssert.withTemporaryTable("create temporary table tpq.allow " + DUP);
        starRocksAssert.withTemporaryTable("create temporary table tpq.guarded " + DUP);
    }

    /** Analyzes a statement as a client statement, with the policies of the table "guarded". */
    private static List<String> tablesRead(String sql, String rowFilter, String mask) {
        new MockUp<Authorizer>() {
            @Mock
            public Expr getRowAccessPolicy(ConnectContext context, TableName tableName) {
                return rowFilter == null || !"guarded".equals(tableName.getTbl()) ? null
                        : SqlParser.parseSqlToExpr(rowFilter, context.getSessionVariable().getSqlMode());
            }

            @Mock
            public Map<String, Expr> getColumnMaskingPolicy(ConnectContext context, TableName tableName,
                                                            List<Column> columns) {
                return mask == null || !"guarded".equals(tableName.getTbl()) ? null
                        : Map.of("v", SqlParser.parseSqlToExpr(mask, context.getSessionVariable().getSqlMode()));
            }
        };
        StatementBase stmt = SqlParser.parse(sql, ctx.getSessionVariable()).get(0);
        new AstTraverser<Void, Void>() {
            @Override
            public Void visitRelation(Relation relation, Void context) {
                relation.setNeedRewrittenByPolicy(true);
                return null;
            }
        }.visit(stmt);
        Analyzer.analyze(stmt, ctx);
        List<String> read = new ArrayList<>();
        new AstTraverser<Void, Void>() {
            @Override
            public Void visitTable(TableRelation node, Void context) {
                read.add(node.getName().getTbl() + (node.getTable().isTemporaryTable() ? ":temporary" : ":permanent"));
                return null;
            }
        }.visit(stmt);
        return read;
    }

    private static void assertPolicyReadsPermanent(String rowFilter, String mask, int references) {
        List<String> read = tablesRead("select k, v from tpq.guarded", rowFilter, mask);
        String message = rowFilter + " / " + mask + " -> " + read;
        Assertions.assertFalse(read.contains("allow:temporary"), message);
        Assertions.assertEquals(references, read.stream().filter("allow:permanent"::equals).count(), message);
        // the guarded table of the statement is the temporary one of this session, which carries its policy
        Assertions.assertTrue(read.contains("guarded:temporary"), message);
    }

    @Test
    public void testARowFilterReadsPermanentTables() {
        Assertions.assertAll(
                () -> assertPolicyReadsPermanent("k in (select k from tpq.allow)", null, 1),
                () -> assertPolicyReadsPermanent("k in (select k from tpq.allow) and v in (select v from tpq.allow)",
                        null, 2),
                () -> assertPolicyReadsPermanent(
                        "k in (select k from tpq.other where k in (select k from tpq.allow))", null, 1),
                // the traversal comes to the body of a CTE twice, at its definition and at the reference to it
                () -> assertPolicyReadsPermanent(
                        "k in (with c as (select k from tpq.allow) select k from c)", null, 2));
    }

    /** The body of a view that a policy reads is a part of the policy. */
    @Test
    public void testAViewReadByAPolicyReadsPermanentTables() {
        assertPolicyReadsPermanent("k in (select k from tpq.allow_view)", null, 1);
    }

    @Test
    public void testAMaskingExpressionReadsPermanentTables() {
        assertPolicyReadsPermanent(null, "(select max(v) from tpq.allow)", 1);
    }

    /** The rule ends with the policy: what the statement reads itself keeps "the temporary table first". */
    @Test
    public void testTheStatementKeepsReadingItsTemporaryTables() {
        List<String> read = tablesRead("select * from tpq.guarded g where k in (select k from tpq.allow)",
                "v > 0", null);
        Assertions.assertEquals(Stream.of("allow:temporary", "guarded:temporary").toList(),
                read.stream().sorted().toList());
        // a policy that reads a table, then the statement reads it itself
        List<String> after = tablesRead("select * from tpq.guarded g join tpq.allow a using (k)",
                "k in (select k from tpq.allow)", null);
        Assertions.assertTrue(after.contains("allow:temporary") && after.contains("allow:permanent"),
                after.toString());
    }
}
