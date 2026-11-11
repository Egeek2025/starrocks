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


package com.starrocks.sql.ast;

import com.starrocks.authentication.AuthenticationMgr;
import com.starrocks.authentication.UserProperty;
import com.starrocks.authorization.AuthorizationMgr;
import com.starrocks.authorization.PrivilegeException;
import com.starrocks.catalog.UserIdentity;
import com.starrocks.qe.ConnectContext;
import com.starrocks.qe.ExecuteAsExecutor;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.parser.AstBuilder;
import com.starrocks.sql.parser.SqlParser;
import mockit.Expectations;
import mockit.Mocked;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.assertThrows;

public class ExecuteAsStmtTest {

    @Mocked
    private GlobalStateMgr globalStateMgr;
    @Mocked
    private AuthenticationMgr auth;
    @Mocked
    private AuthorizationMgr authorizationMgr;

    @BeforeEach
    public void setUp() throws PrivilegeException {

        SqlParser sqlParser = new SqlParser(AstBuilder.getInstance());
        Analyzer analyzer = new Analyzer(Analyzer.AnalyzerVisitor.getInstance());
        new Expectations() {
            {
                GlobalStateMgr.getCurrentState().getAuthenticationMgr();
                minTimes = 0;
                result = auth;

                GlobalStateMgr.getCurrentState().getAuthorizationMgr().getDefaultRoleIdsByUser((UserIdentity) any);
                minTimes = 0;
                result = new HashSet<>();
            }
        };

        new Expectations() {
            {
                globalStateMgr.getSqlParser();
                minTimes = 0;
                result = sqlParser;

                globalStateMgr.getAnalyzer();
                minTimes = 0;
                result = analyzer;
            }
        };
    }

    @Test
    public void testWithNoRevert() throws Exception {
        // suppose current user exists
        new Expectations(auth) {
            {
                auth.doesUserExist((UserIdentity) any);
                minTimes = 0;
                result = true;

                auth.getUserProperty(anyString);
                minTimes = 0;
                result = new UserProperty();
            }
        };

        ConnectContext connectContext = new ConnectContext();
        ExecuteAsStmt stmt = (ExecuteAsStmt) com.starrocks.sql.parser.SqlParser.parse(
                "execute as user1 with no revert", 1).get(0);
        com.starrocks.sql.analyzer.Analyzer.analyze(stmt, connectContext);
        Assertions.assertEquals("user1", stmt.getToUser().getUser());
        Assertions.assertEquals("%", stmt.getToUser().getHost());
        Assertions.assertEquals("EXECUTE AS 'user1'@'%' WITH NO REVERT", stmt.toString());
        Assertions.assertFalse(stmt.isAllowRevert());

        ExecuteAsExecutor.execute(stmt, connectContext);

        Assertions.assertEquals(new UserIdentity("user1", "%"), connectContext.getCurrentUserIdentity());
    }

    @Test
    public void testUserNotExist() {
        ConnectContext ctx = new ConnectContext();
        assertThrows(SemanticException.class, () -> {
            // suppose current user doesn't exist, check for exception
            new Expectations(auth) {
                {
                    auth.doesUserExist((UserIdentity) any);
                    minTimes = 0;
                    result = false;
                }
            };
            ExecuteAsStmt stmt = (ExecuteAsStmt) com.starrocks.sql.parser.SqlParser.parse(
                    "execute as user1", 1).get(0);
            com.starrocks.sql.analyzer.Analyzer.analyze(stmt, ctx);
            Assertions.fail("No exception throws.");
        });
    }

    @Test
    public void testAllowRevert() {
        ConnectContext ctx = new ConnectContext();
        assertThrows(SemanticException.class, () -> {
            // suppose current user exists
            new Expectations(auth) {
                {
                    auth.doesUserExist((UserIdentity) any);
                    minTimes = 0;
                    result = true;
                }
            };

            ExecuteAsStmt stmt = (ExecuteAsStmt) com.starrocks.sql.parser.SqlParser.parse(
                    "execute as user1", 1).get(0);
            com.starrocks.sql.analyzer.Analyzer.analyze(stmt, ctx);
            Assertions.fail("No exception throws.");
        });
    }

    private void userExists(boolean exists) {
        new Expectations(auth) {
            {
                auth.doesUserExist((UserIdentity) any);
                minTimes = 0;
                result = exists;

                auth.getUserProperty(anyString);
                minTimes = 0;
                result = new UserProperty();
            }
        };
    }

    private ExecuteAsStmt run(String sql, ConnectContext ctx) throws Exception {
        ExecuteAsStmt stmt = (ExecuteAsStmt) com.starrocks.sql.parser.SqlParser.parse(sql, 1).get(0);
        com.starrocks.sql.analyzer.Analyzer.analyze(stmt, ctx);
        ExecuteAsExecutor.execute(stmt, ctx);
        return stmt;
    }

    /**
     * EXECUTE AS EXTERNAL USER targets an identity that only exists in the directory behind the
     * security integration, so the analyzer must not insist on a catalog entry for it.
     */
    @Test
    public void testExternalUserNeedsNoCatalogEntry() throws Exception {
        new Expectations(auth) {
            {
                auth.doesUserExist((UserIdentity) any);
                minTimes = 0;
                result = false;
            }
        };

        ConnectContext connectContext = new ConnectContext();
        ExecuteAsStmt stmt = (ExecuteAsStmt) com.starrocks.sql.parser.SqlParser.parse(
                "execute as external user alice with no revert", 1).get(0);
        com.starrocks.sql.analyzer.Analyzer.analyze(stmt, connectContext);
        Assertions.assertTrue(stmt.getToUser().isExternal());
        Assertions.assertEquals("alice", stmt.getToUser().getUser());
        Assertions.assertEquals("%", stmt.getToUser().getHost());
        Assertions.assertFalse(stmt.isAllowRevert());
        Assertions.assertEquals("EXECUTE AS EXTERNAL USER 'alice'@'%' WITH NO REVERT", stmt.toString());

        // Executing it needs a directory to vouch for the name; see ExecuteAsExecutorTest.
    }

    @Test
    public void testExternalUserWithQuotedNameAndWildcardHost() throws Exception {
        userExists(false);
        ExecuteAsStmt stmt = (ExecuteAsStmt) com.starrocks.sql.parser.SqlParser.parse(
                "execute as external user 'bob.smith'@'%' with no revert", 1).get(0);
        com.starrocks.sql.analyzer.Analyzer.analyze(stmt, new ConnectContext());
        Assertions.assertTrue(stmt.getToUser().isExternal());
        Assertions.assertEquals("bob.smith", stmt.getToUser().getUser());
        Assertions.assertEquals("%", stmt.getToUser().getHost());
    }

    /**
     * An external target is identified by its directory login name alone; a host would only put an
     * arbitrary string into the audit trail, so anything but `%` is refused when analyzing.
     */
    @Test
    public void testExternalUserWithAnyHostButWildcardIsRefused() {
        userExists(false);
        for (String sql : new String[] {
                "execute as external user 'od_x'@'1.2.3.4' with no revert",
                "execute as external user 'od_x'@'localhost' with no revert",
                "execute as external user 'od_x'@['h'] with no revert",
                "execute as external user 'od_x'@['%'] with no revert"}) {
            SemanticException e = assertThrows(SemanticException.class, () ->
                    com.starrocks.sql.analyzer.Analyzer.analyze(
                            (ExecuteAsStmt) com.starrocks.sql.parser.SqlParser.parse(sql, 1).get(0),
                            new ConnectContext()), sql);
            Assertions.assertTrue(e.getMessage().contains("EXTERNAL USER"), e.getMessage());
            Assertions.assertTrue(e.getMessage().contains("'%'"), e.getMessage());
        }
    }

    /** The host restriction is for external targets only: an ordinary target keeps its host. */
    @Test
    public void testOrdinaryUserKeepsItsHost() throws Exception {
        userExists(true);
        ExecuteAsStmt stmt = (ExecuteAsStmt) com.starrocks.sql.parser.SqlParser.parse(
                "execute as 'user1'@'10.0.0.1' with no revert", 1).get(0);
        com.starrocks.sql.analyzer.Analyzer.analyze(stmt, new ConnectContext());
        Assertions.assertFalse(stmt.getToUser().isExternal());
        Assertions.assertEquals("10.0.0.1", stmt.getToUser().getHost());
        stmt = (ExecuteAsStmt) com.starrocks.sql.parser.SqlParser.parse(
                "execute as 'user1'@['h'] with no revert", 1).get(0);
        com.starrocks.sql.analyzer.Analyzer.analyze(stmt, new ConnectContext());
        Assertions.assertTrue(stmt.getToUser().isDomain());
    }

    /** `external` is a non-reserved word, so a plain user of that name must keep parsing as before. */
    @Test
    public void testUserNamedExternalIsNotAnExternalUser() throws Exception {
        userExists(true);
        ExecuteAsStmt stmt = run("execute as external with no revert", new ConnectContext());
        Assertions.assertFalse(stmt.getToUser().isExternal());
        Assertions.assertEquals("external", stmt.getToUser().getUser());
    }

    @Test
    public void testOrdinaryUserStaysNonExternal() throws Exception {
        userExists(true);
        ExecuteAsStmt stmt = run("execute as user1 with no revert", new ConnectContext());
        Assertions.assertFalse(stmt.getToUser().isExternal());
    }

    /** The existence check stays for an ordinary target even when an external one is allowed. */
    @Test
    public void testExternalWordDoesNotSkipCheckForOrdinaryUser() {
        ConnectContext ctx = new ConnectContext();
        assertThrows(SemanticException.class, () -> {
            new Expectations(auth) {
                {
                    auth.doesUserExist((UserIdentity) any);
                    minTimes = 0;
                    result = false;
                }
            };
            ExecuteAsStmt stmt = (ExecuteAsStmt) com.starrocks.sql.parser.SqlParser.parse(
                    "execute as external with no revert", 1).get(0);
            com.starrocks.sql.analyzer.Analyzer.analyze(stmt, ctx);
        });
    }
}
