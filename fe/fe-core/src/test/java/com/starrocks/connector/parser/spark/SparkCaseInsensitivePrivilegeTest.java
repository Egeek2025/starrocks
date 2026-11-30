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

import com.google.common.collect.Sets;
import com.starrocks.authorization.PrivilegeBuiltinConstants;
import com.starrocks.catalog.UserIdentity;
import com.starrocks.qe.DDLStmtExecutor;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.analyzer.Authorizer;
import com.starrocks.sql.ast.CreateTableLikeStmt;
import com.starrocks.sql.ast.DescribeStmt;
import com.starrocks.sql.ast.ShowPartitionsStmt;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.utframe.UtFrameUtils;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.List;
import java.util.stream.Stream;

/**
 * Metadata statements of the Spark dialect resolve database and table names ignoring case. The privilege check must
 * then go by the resolved object, not by the spelling of the statement: DESCRIBE, SHOW PARTITIONS and the source of
 * CREATE TABLE LIKE.
 */
public class SparkCaseInsensitivePrivilegeTest extends SparkTestBase {
    private static final String USER = "spark_ci_priv_user";
    private static UserIdentity user;

    @BeforeAll
    public static void setUpPrivileges() throws Exception {
        connectContext.getSessionVariable().setSqlDialect("starrocks");
        try {
            starRocksAssert.withDatabase("ci_sec").withDatabase("ci_mine");
            starRocksAssert.withTable("create table ci_sec.orders(k int, p date) duplicate key(k) "
                    + "partition by range(p) (partition p1 values less than ('2020-01-01'), "
                    + "partition p2 values less than ('2021-01-01')) "
                    + "distributed by hash(k) buckets 1 properties('replication_num'='1')");
            asRoot();
            execute("create user " + USER);
            execute("grant create table on database ci_mine to " + USER);
            user = UserIdentity.createAnalyzedUserIdentWithIp(USER, "%");
        } finally {
            asRoot();
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }

    private static void execute(String sql) throws Exception {
        DDLStmtExecutor.execute(UtFrameUtils.parseStmtWithNewParser(sql, connectContext), connectContext);
    }

    private static void asRoot() {
        connectContext.setCurrentUserIdentity(UserIdentity.ROOT);
        connectContext.setCurrentRoleIds(Sets.newHashSet(PrivilegeBuiltinConstants.ROOT_ROLE_ID));
        connectContext.setQualifiedUser(UserIdentity.ROOT.getUser());
    }

    private static void asUser() throws Exception {
        connectContext.setCurrentUserIdentity(user);
        connectContext.setCurrentRoleIds(
                connectContext.getGlobalStateMgr().getAuthorizationMgr().getRoleIdsByUser(user));
        connectContext.setQualifiedUser(USER);
    }

    /** Analyzes and checks the privileges as StmtExecutor does: the check runs after the analysis scope is closed. */
    private static StatementBase analyzeAndCheckAsUser(String sql) throws Exception {
        asUser();
        try {
            StatementBase stmt = parseOne(sql);
            Assertions.assertEquals(com.starrocks.sql.ast.ParsedDialect.SPARK, stmt.getParsedDialect(), sql);
            Analyzer.analyze(stmt, connectContext);
            Authorizer.check(stmt, connectContext);
            return stmt;
        } finally {
            asRoot();
        }
    }

    private static final List<String> CASE_VARIANTS = List.of(
            "DESCRIBE ci_sec.ORDERS",
            "DESC TABLE ci_sec.Orders",
            "SHOW PARTITIONS ci_sec.ORDERS",
            "SHOW PARTITIONS CI_SEC.orders",
            "CREATE TABLE ci_mine.copy1 LIKE ci_sec.ORDERS",
            "CREATE TABLE ci_mine.copy2 LIKE CI_SEC.orders");

    @Test
    public void testCaseVariantsAreCheckedAgainstTheResolvedTable() throws Exception {
        execute("revoke all on table ci_sec.orders from " + USER, true);
        Assertions.assertAll(Stream.concat(Stream.of("DESCRIBE ci_sec.orders", "SHOW PARTITIONS ci_sec.orders",
                "CREATE TABLE ci_mine.copy0 LIKE ci_sec.orders"), CASE_VARIANTS.stream())
                .map(sql -> (Executable) () -> assertDenied(sql)));
    }

    @Test
    public void testGrantedUserResolvesCaseVariants() throws Exception {
        execute("grant select on table ci_sec.orders to " + USER, false);
        try {
            Assertions.assertAll(CASE_VARIANTS.stream().map(sql -> (Executable) () -> assertResolved(sql)));
        } finally {
            execute("revoke select on table ci_sec.orders from " + USER, false);
        }
    }

    private static void assertResolved(String sql) throws Exception {
        StatementBase stmt = analyzeAndCheckAsUser(sql);
        if (stmt instanceof DescribeStmt) {
            Assertions.assertEquals("orders", ((DescribeStmt) stmt).getTableName(), sql);
            Assertions.assertNotNull(((DescribeStmt) stmt).getProcPath(), sql);
        } else if (stmt instanceof ShowPartitionsStmt) {
            Assertions.assertEquals("ci_sec", ((ShowPartitionsStmt) stmt).getDbName(), sql);
            Assertions.assertEquals("orders", ((ShowPartitionsStmt) stmt).getTableName(), sql);
        } else {
            CreateTableLikeStmt ctl = (CreateTableLikeStmt) stmt;
            Assertions.assertEquals("ci_sec", ctl.getExistedDbName(), sql);
            Assertions.assertEquals("orders", ctl.getExistedTableName(), sql);
            Assertions.assertNotNull(ctl.getCreateTableStmt(), sql);
        }
    }

    private static void execute(String sql, boolean ignoreError) throws Exception {
        connectContext.getSessionVariable().setSqlDialect("starrocks");
        try {
            asRoot();
            execute(sql);
        } catch (Exception e) {
            if (!ignoreError) {
                throw e;
            }
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }

    private static void assertDenied(String sql) {
        Exception e = Assertions.assertThrows(Exception.class, () -> analyzeAndCheckAsUser(sql),
                "the statement must be denied for a user without privileges on ci_sec.orders: " + sql);
        Assertions.assertTrue(e.getMessage() != null && e.getMessage().contains("Access denied"),
                sql + " -> " + e.getClass().getSimpleName() + ": " + e.getMessage());
    }
}
