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

import com.google.common.collect.Sets;
import com.starrocks.authorization.ColumnPrivilege;
import com.starrocks.authorization.PrivilegeBuiltinConstants;
import com.starrocks.catalog.OlapTable;
import com.starrocks.catalog.TableName;
import com.starrocks.catalog.UserIdentity;
import com.starrocks.common.FeConstants;
import com.starrocks.qe.ConnectContext;
import com.starrocks.qe.DDLStmtExecutor;
import com.starrocks.sql.ast.AstTraverser;
import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.ast.Relation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.utframe.StarRocksAssert;
import com.starrocks.utframe.UtFrameUtils;
import mockit.Mock;
import mockit.MockUp;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * A temporary table is visible to its own session only, so no privilege is needed to create it or to work on it
 * (as in Hive). The relaxation follows the object a statement really works on: a permanent table, also one that a
 * temporary table of the same name shadows, keeps its privilege checks, and so do the sources a statement reads.
 */
public class TemporaryTablePrivilegeTest {
    private static ConnectContext ctx;
    private static UUID owner;
    private static UserIdentity noGrant;
    private static UserIdentity reader;
    private static UserIdentity viewOnly;
    private static UserIdentity policyUser;

    private static final String DUP = "(k int, v int) duplicate key(k) distributed by hash(k) buckets 1 "
            + "properties('replication_num'='1')";
    private static final String PK = "(k int, v int) primary key(k) distributed by hash(k) buckets 1 "
            + "properties('replication_num'='1')";

    @BeforeAll
    public static void beforeClass() throws Exception {
        FeConstants.runningUnitTest = true;
        UtFrameUtils.createMinStarRocksCluster();
        ctx = UtFrameUtils.initCtxForNewPrivilege(UserIdentity.ROOT);
        owner = UUID.randomUUID();
        ctx.setSessionId(owner);
        StarRocksAssert starRocksAssert = new StarRocksAssert(ctx);
        starRocksAssert.withDatabase("tp").useDatabase("tp");
        starRocksAssert.withTable("create table tp.src " + DUP);
        starRocksAssert.withTable("create table tp.victim " + DUP);
        starRocksAssert.withTable("create table tp.victim_pk " + PK);
        starRocksAssert.withTable("create table tp.base " + DUP);
        starRocksAssert.withMaterializedView("create materialized view tp_sync as "
                + "select k, sum(v) from tp.base group by k");
        starRocksAssert.withTemporaryTable("create temporary table tp.base " + DUP);
        // temporary tables of this session: two shadow a permanent table, two have a name of their own
        starRocksAssert.withTemporaryTable("create temporary table tp.victim " + DUP);
        starRocksAssert.withTemporaryTable("create temporary table tp.victim_pk " + PK);
        starRocksAssert.withTemporaryTable("create temporary table tp.mine " + DUP);
        starRocksAssert.withTemporaryTable("create temporary table tp.mine_pk " + PK);
        // a view that checks the invoker on its base table, which a temporary table of this session shadows
        starRocksAssert.withTable("create table tp.secret " + DUP);
        starRocksAssert.withView("create view tp.secret_view security invoker as select k, v from tp.secret");
        starRocksAssert.withTemporaryTable("create temporary table tp.secret " + DUP);
        // a row access policy of tp.guarded reads a security view, whose base table a temporary table shadows
        starRocksAssert.withTable("create table tp.guarded " + DUP);
        starRocksAssert.withTable("create table tp.mapping " + DUP);
        starRocksAssert.withView("create view tp.mapping_view security invoker as select k from tp.mapping");
        starRocksAssert.withTemporaryTable("create temporary table tp.mapping " + DUP);
        execute("create user tp_view_only");
        execute("create user tp_policy_user");
        execute("grant select on table tp.guarded to tp_policy_user");
        execute("grant select on view tp.mapping_view to tp_policy_user");
        policyUser = UserIdentity.createAnalyzedUserIdentWithIp("tp_policy_user", "%");
        execute("grant select on view tp.secret_view to tp_view_only");
        viewOnly = UserIdentity.createAnalyzedUserIdentWithIp("tp_view_only", "%");
        execute("create user tp_no_grant");
        execute("create user tp_reader");
        execute("grant select on table tp.src to tp_reader");
        noGrant = UserIdentity.createAnalyzedUserIdentWithIp("tp_no_grant", "%");
        reader = UserIdentity.createAnalyzedUserIdentWithIp("tp_reader", "%");
    }

    private static void execute(String sql) throws Exception {
        asRoot();
        DDLStmtExecutor.execute(UtFrameUtils.parseStmtWithNewParser(sql, ctx), ctx);
    }

    private static void asRoot() {
        ctx.setCurrentUserIdentity(UserIdentity.ROOT);
        ctx.setCurrentRoleIds(Sets.newHashSet(PrivilegeBuiltinConstants.ROOT_ROLE_ID));
        ctx.setQualifiedUser(UserIdentity.ROOT.getUser());
    }

    private static void check(UserIdentity user, String sql) throws Exception {
        ctx.setCurrentUserIdentity(user);
        ctx.setCurrentRoleIds(ctx.getGlobalStateMgr().getAuthorizationMgr().getRoleIdsByUser(user));
        ctx.setQualifiedUser(user.getUser());
        try {
            StatementBase stmt = SqlParser.parse(sql, ctx.getSessionVariable()).get(0);
            Analyzer.analyze(stmt, ctx);
            Authorizer.check(stmt, ctx);
        } finally {
            asRoot();
        }
    }

    private static Executable allowed(UserIdentity user, String sql) {
        return () -> {
            try {
                check(user, sql);
            } catch (Throwable e) {
                Assertions.fail("expected to pass: " + sql + " -> " + e.getMessage());
            }
        };
    }

    private static Executable denied(UserIdentity user, String sql) {
        return () -> {
            Exception e = Assertions.assertThrows(Exception.class, () -> check(user, sql), sql);
            Assertions.assertTrue(e.getMessage() != null && e.getMessage().contains("Access denied"),
                    sql + " -> " + e.getMessage());
        };
    }

    private static Stream<Executable> all(UserIdentity user, boolean pass, String... statements) {
        return List.of(statements).stream().map(sql -> pass ? allowed(user, sql) : denied(user, sql));
    }

    @Test
    public void testCreatingATemporaryTableNeedsNoPrivilegeOnTheTarget() {
        Assertions.assertAll(all(noGrant, true,
                "create temporary table tp.n1 " + DUP,
                "create temporary table tp.n2 properties('replication_num'='1') as select 1 as k"));
        Assertions.assertAll(all(reader, true,
                "create temporary table tp.n3 properties('replication_num'='1') as select k, v from tp.src",
                "create temporary table tp.n4 like tp.src"));
        Assertions.assertAll(all(noGrant, true,
                "create temporary table tp.n5 properties('replication_num'='1') as select k, v from tp.mine"));
    }

    @Test
    public void testSourcesAndPermanentTargetsKeepTheirChecks() {
        Assertions.assertAll(all(noGrant, false,
                "create temporary table tp.d1 properties('replication_num'='1') as select k, v from tp.src",
                "create temporary table tp.d2 like tp.src",
                "create table tp.d3 properties('replication_num'='1') as select 1 as k",
                "create table tp.d4 " + DUP,
                "select * from tp.src",
                "select * from tp.mine a join tp.src b on a.k = b.k",
                "insert into tp.mine select * from tp.src",
                "insert into tp.src values (1, 1)",
                "insert into tp.src select * from tp.mine",
                "delete from tp.src where k = 1",
                "truncate table tp.src",
                "drop table tp.src"));
    }

    @Test
    public void testOwnTemporaryTableNeedsNoPrivilege() {
        Assertions.assertAll(Stream.of("tp.mine", "tp.victim").flatMap(t -> all(noGrant, true,
                "select * from " + t,
                "insert into " + t + " values (1, 1)",
                "insert into " + t + " select * from tp.mine",
                "truncate table " + t,
                "desc " + t,
                "drop table " + t,
                "drop temporary table " + t)));
        Assertions.assertAll(Stream.of("tp.mine_pk", "tp.victim_pk").flatMap(t -> all(noGrant, true,
                "select * from " + t,
                "insert into " + t + " values (1, 1)",
                "update " + t + " set v = 2 where k = 1",
                "delete from " + t + " where k = 1")));
    }

    @Test
    public void testShadowingGivesNoDeleteOnThePermanentTable() {
        // DeleteMgr would remove rows from the permanent table of that name: the delete does not get that far
        Exception e = Assertions.assertThrows(SemanticException.class,
                () -> check(noGrant, "delete from tp.victim where k = 1"));
        Assertions.assertTrue(e.getMessage().contains("temporary table that is not a primary key table"),
                e.getMessage());
    }

    @Test
    public void testShadowingTheBaseTableDoesNotOpenItsSynchronousMaterializedView() {
        Assertions.assertAll(all(noGrant, false, "desc tp.tp_sync"));
    }

    @Test
    public void testAnotherSessionSeesThePermanentTable() {
        ctx.setSessionId(UUID.randomUUID());
        try {
            Assertions.assertAll(all(noGrant, false,
                    "select * from tp.victim",
                    "insert into tp.victim values (1, 1)",
                    "update tp.victim_pk set v = 2 where k = 1",
                    "delete from tp.victim_pk where k = 1",
                    "truncate table tp.victim",
                    "drop table tp.victim"));
        } finally {
            ctx.setSessionId(owner);
        }
    }

    /** In the Spark dialect a view body reads the permanent table, so its check has to be the permanent one too. */
    @Test
    public void testASecurityViewIsCheckedOnTheTableItReadsInTheSparkDialect() {
        ctx.getSessionVariable().setSqlDialect("spark");
        ctx.setDatabase("tp");
        try {
            Assertions.assertAll(all(viewOnly, false,
                    "select * from tp.secret_view",
                    "select * from secret_view",
                    "insert into mine select * from tp.secret_view",
                    "select * from mine where k in (select k from tp.secret_view)"));
            Assertions.assertTrue(ctx.getViewExpansionPath().isEmpty(), ctx.getViewExpansionPath().toString());
        } finally {
            ctx.getSessionVariable().setSqlDialect("starrocks");
        }
    }

    /** The check of a view that a policy reads has to look at the tables the policy reads: the permanent ones. */
    @Test
    public void testASecurityViewReadByAPolicyIsCheckedOnThePermanentTable() {
        new MockUp<Authorizer>() {
            @Mock
            public Expr getRowAccessPolicy(ConnectContext context, TableName tableName) {
                return "guarded".equals(tableName.getTbl())
                        ? SqlParser.parseSqlToExpr("k in (select k from tp.mapping_view)",
                                context.getSessionVariable().getSqlMode())
                        : null;
            }
        };
        Assertions.assertAll(Stream.of("select * from tp.guarded",
                        "select * from tp.guarded where k in (select k from tp.mapping_view)")
                .map(sql -> (Executable) () -> {
                    Exception e = Assertions.assertThrows(Exception.class, () -> checkWithPolicies(policyUser, sql), sql);
                    Assertions.assertTrue(e.getMessage().contains("Access denied")
                            && e.getMessage().contains("mapping"), e.getMessage());
                }));
        Assertions.assertFalse(ctx.isInSecurityPolicyExpressions());
    }

    private static void checkWithPolicies(UserIdentity user, String sql) throws Exception {
        ctx.setCurrentUserIdentity(user);
        ctx.setCurrentRoleIds(ctx.getGlobalStateMgr().getAuthorizationMgr().getRoleIdsByUser(user));
        ctx.setQualifiedUser(user.getUser());
        try {
            StatementBase stmt = SqlParser.parse(sql, ctx.getSessionVariable()).get(0);
            new AstTraverser<Void, Void>() {
                @Override
                public Void visitRelation(Relation relation, Void context) {
                    relation.setNeedRewrittenByPolicy(true);
                    return null;
                }
            }.visit(stmt);
            Analyzer.analyze(stmt, ctx);
            Authorizer.check(stmt, ctx);
        } finally {
            asRoot();
        }
    }

    /** The lookup of a synchronous materialized view goes by index name over the whole database. */
    @Test
    public void testTheSyncMaterializedViewHintDoesNotReachATemporaryTableOfAnotherSession() {
        ctx.setSessionId(UUID.randomUUID());
        try {
            Exception e = Assertions.assertThrows(Exception.class,
                    () -> check(noGrant, "select * from tp.mine [_SYNC_MV_]"));
            Assertions.assertTrue(e.getMessage().contains("Unknown table"), e.getMessage());
        } finally {
            ctx.setSessionId(owner);
        }
    }

    /** The relaxation is for the temporary tables of the session itself, not for any temporary table object. */
    @Test
    public void testATemporaryTableOfAnotherSessionIsNotOwn() {
        OlapTable table = new OlapTable();
        table.setSessionId(owner);
        Assertions.assertTrue(ColumnPrivilege.isOwnTemporaryTable(table, owner));
        Assertions.assertFalse(ColumnPrivilege.isOwnTemporaryTable(table, UUID.randomUUID()));
        Assertions.assertFalse(ColumnPrivilege.isOwnTemporaryTable(new OlapTable(), owner));
    }

    @Test
    public void testQualifiedNameInTheSparkDialectIsThePermanentTable() {
        ctx.getSessionVariable().setSqlDialect("spark");
        ctx.setDatabase("tp");
        try {
            // the statements below have to come from the Spark parser
            Assertions.assertEquals(ParsedDialect.SPARK,
                    SqlParser.parse("select * from victim", ctx.getSessionVariable()).get(0).getParsedDialect());
            Assertions.assertAll(all(noGrant, true, "select * from victim"));
            Assertions.assertAll(all(noGrant, false,
                    "select * from tp.victim",
                    "select * from victim a join tp.victim b on a.k = b.k",
                    "select * from tp.victim a join victim b on a.k = b.k",
                    "insert into victim select * from tp.victim",
                    "insert into tp.victim select * from victim"));
        } finally {
            ctx.getSessionVariable().setSqlDialect("starrocks");
        }
    }
}
