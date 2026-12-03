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
import com.starrocks.sql.StatementPlanner;
import com.starrocks.sql.ast.AstTraverser;
import com.starrocks.sql.ast.Relation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.TableRelation;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.sql.plan.ExecPlan;
import com.starrocks.thrift.TExplainLevel;
import com.starrocks.utframe.StarRocksAssert;
import com.starrocks.utframe.UtFrameUtils;
import mockit.Mock;
import mockit.MockUp;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Reproduction: can the statement of a restricted session change what its row filter or mask reads? */
public class PolicyCteShadowReproTest {
    private static ConnectContext ctx;

    private static final String DUP = "(k int, v int) duplicate key(k) distributed by hash(k) buckets 1 "
            + "properties('replication_num'='1')";

    @BeforeAll
    public static void beforeClass() throws Exception {
        FeConstants.runningUnitTest = true;
        UtFrameUtils.createMinStarRocksCluster();
        ctx = UtFrameUtils.createDefaultCtx();
        StarRocksAssert starRocksAssert = new StarRocksAssert(ctx);
        starRocksAssert.withDatabase("mine").useDatabase("mine");
        starRocksAssert.withTable("create table mine.allow " + DUP);
        starRocksAssert.withDatabase("tpq").useDatabase("tpq");
        starRocksAssert.withTable("create table tpq.guarded " + DUP);
        starRocksAssert.withTable("create table tpq.allow " + DUP);
        starRocksAssert.withTable("create table tpq.cfg " + DUP);
    }

    @BeforeEach
    public void useDb() {
        ctx.setDatabase("tpq");
    }

    /** Plans a client statement with the policies of "guarded"; returns the tables the plan reads. */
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
        ExecPlan plan = StatementPlanner.plan(stmt, ctx);
        System.out.println("=== " + sql + "\n    row filter: " + rowFilter + "  mask(v): " + mask + "\n"
                + plan.getExplainString(TExplainLevel.NORMAL));
        List<String> read = new ArrayList<>();
        new AstTraverser<Void, Void>() {
            @Override
            public Void visitTable(TableRelation node, Void context) {
                read.add(node.getName().getDb() + "." + node.getName().getTbl());
                return null;
            }
        }.visit(stmt);
        System.out.println("    tables read: " + read);
        return read;
    }

    private static void assertPolicyReads(String sql, String rowFilter, String mask) {
        List<String> read = tablesRead(sql, rowFilter, mask);
        Assertions.assertTrue(read.contains("tpq.allow"), sql + " -> " + read);
    }

    @Test
    public void testControlWithoutCte() {
        assertPolicyReads("select k, v from tpq.guarded", "k in (select k from allow)", null);
    }

    @Test
    public void testCteDoesNotReplaceTheTableOfARowFilter() {
        assertPolicyReads("with allow as (select 1 as k union all select 2) select k, v from tpq.guarded",
                "k in (select k from allow)", null);
    }

    @Test
    public void testCteOfASubqueryDoesNotReplaceTheTableOfARowFilter() {
        assertPolicyReads("select * from (with allow as (select 1 as k) select k, v from tpq.guarded) t",
                "k in (select k from allow)", null);
    }

    @Test
    public void testCteDoesNotReplaceTheTableOfAMask() {
        assertPolicyReads("with allow as (select 0 as v) select k, v from tpq.guarded",
                null, "(select max(v) from allow)");
    }

    @Test
    public void testQualifiedPolicyReferenceIsNotAffectedByACte() {
        assertPolicyReads("with allow as (select 1 as k) select k, v from tpq.guarded",
                "k in (select k from tpq.allow)", null);
    }

    @Test
    public void testPolicyKeepsItsOwnCte() {
        assertPolicyReads("select k, v from tpq.guarded",
                "k in (with c as (select k from tpq.allow) select k from c)", null);
    }

    @Test
    public void testCurrentDatabaseDoesNotChangeTheTableOfARowFilter() {
        ctx.setDatabase("mine");
        assertPolicyReads("select k, v from tpq.guarded", "k in (select k from allow)", null);
    }

    private static void assertNotRedirected(String sql, String rowFilter, String mask) {
        ctx.setDatabase("mine");
        List<String> read = tablesRead(sql, rowFilter, mask);
        Assertions.assertTrue(read.contains("tpq.allow") && !read.contains("mine.allow"), sql + " -> " + read);
    }

    @Test
    public void testCurrentDatabaseDoesNotChangeATableInASelectListSubqueryOfARowFilter() {
        assertNotRedirected("select k, v from tpq.guarded", "k in (select (select max(k) from allow) from tpq.cfg)",
                null);
    }

    @Test
    public void testCurrentDatabaseDoesNotChangeATableInASelectListSubqueryOfAMask() {
        assertNotRedirected("select k, v from tpq.guarded", null, "(select (select max(v) from allow))");
    }

    @Test
    public void testTableSharingItsNameWithACteOfThePolicyStaysInTheGuardedDatabase() {
        assertNotRedirected("select k, v from tpq.guarded",
                "k in (with allow as (select k from allow) select k from allow)", null);
        assertNotRedirected("with allow as (select 1 as k) select k, v from tpq.guarded",
                "k in (with allow as (select k from allow) select k from allow)", null);
    }
}
