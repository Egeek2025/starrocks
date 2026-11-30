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

import com.starrocks.sql.ast.AlterMaterializedViewStatusClause;
import com.starrocks.sql.ast.AlterMaterializedViewStmt;
import com.starrocks.sql.ast.AlterTableClause;
import com.starrocks.sql.ast.CreateFunctionStmt;
import com.starrocks.sql.ast.CreateMaterializedViewStatement;
import com.starrocks.sql.ast.CreateMaterializedViewStmt;
import com.starrocks.sql.ast.DropMVColumnClause;
import com.starrocks.sql.ast.QualifiedName;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.Relation;
import com.starrocks.sql.ast.SelectList;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.SetListItem;
import com.starrocks.sql.ast.SetNamesVar;
import com.starrocks.sql.ast.SetPassVar;
import com.starrocks.sql.ast.SetStmt;
import com.starrocks.sql.ast.SetTransaction;
import com.starrocks.sql.ast.SetUserPropertyVar;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.SwapTableClause;
import com.starrocks.sql.ast.SystemVariable;
import com.starrocks.sql.ast.TableRenameClause;
import com.starrocks.sql.ast.UserVariable;
import com.starrocks.sql.ast.ValuesRelation;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.LimitElement;
import com.starrocks.sql.ast.expression.LiteralExpr;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.ast.expression.Subquery;
import com.starrocks.sql.ast.expression.UserVariableExpr;
import com.starrocks.sql.ast.expression.VariableExpr;

import java.util.List;
import java.util.Set;

/**
 * The statements of a Spark session that the dialect downgrade may still hand to the StarRocks parser
 * (sr-dialect-downgrade, rules of 2026-11-28 and 2026-11-29: queries, writes and definitions are not downgraded,
 * session and management statements without an expression still are; since 2026-11-30 so is a query that only
 * reads variables).
 *
 * <p>Before, a request the Spark parser could not read was parsed as a whole by the StarRocks parser and ran with the
 * StarRocks semantics without any notice ({@code 'a' || 'b'} as a logical OR, 1-based array subscripts,
 * {@code length} in bytes). Now {@link SparkDialect} keeps the StarRocks parse only when every statement of the
 * request is accepted here; otherwise the Spark parser error is raised and none of the statements runs
 * ({@code DialectDowngradePolicy#rollback} with a predicate).
 *
 * <p>The decision reads the class of the AST the StarRocks parser built, never the SQL text, and fails closed: a
 * statement is accepted only if its exact class is listed in {@link #MANAGEMENT}, if it
 * is one of the {@link #CHECKED} classes and passes the check of its content, or if it is a query that only reads
 * variables ({@link #isVariableRead}). A subclass is not accepted through its
 * parent. Every concrete statement class must be listed in exactly one of the four sets (MANAGEMENT, CHECKED,
 * DEFINITIONS, QUERIES_AND_WRITES; SparkDowngradeScopeCompletenessTest), so a statement class added later is refused
 * until it is classified.
 */
public final class SparkDowngradeScope {

    /**
     * Appended to the Spark parser error of a definition or of a session or management statement with an expression
     * that the StarRocks parser reads: it runs with sql_dialect = 'starrocks', and then with the StarRocks semantics.
     * Never added to the error of a query or a write: running it again in the other dialect gives other results.
     */
    public static final String STARROCKS_DIALECT_HINT = " The StarRocks parser can read this statement: to run it, "
            + "execute SET sql_dialect = 'starrocks' first; it then runs with the StarRocks semantics.";

    /**
     * Management statements without a query or a write: SHOW, SET of other targets, ADMIN, KILL, DDL, grants...
     * CANCEL LOAD / EXPORT / COMPACTION have a WHERE clause, but their analyzers accept only
     * {@code <column> = <literal>} (LABEL, QUERYID, TXN_ID) and refuse any other predicate before anything runs.
     */
    static final Set<String> MANAGEMENT = Set.of(
            "com.starrocks.sql.ast.AbstractBackupStmt",
            "com.starrocks.sql.ast.AddBackendBlackListStmt",
            "com.starrocks.sql.ast.AddComputeNodeBlackListStmt",
            "com.starrocks.sql.ast.AddSqlBlackListStmt",
            "com.starrocks.sql.ast.AddSqlDigestBlackListStmt",
            "com.starrocks.sql.ast.AdminAlterAutomatedSnapshotIntervalStmt",
            "com.starrocks.sql.ast.AdminCancelRepairTableStmt",
            "com.starrocks.sql.ast.AdminCheckTabletsStmt",
            "com.starrocks.sql.ast.AdminRepairTableStmt",
            "com.starrocks.sql.ast.AdminSetAutomatedSnapshotOffStmt",
            "com.starrocks.sql.ast.AdminSetAutomatedSnapshotOnStmt",
            "com.starrocks.sql.ast.AdminSetConfigStmt",
            "com.starrocks.sql.ast.AdminSetPartitionVersionStmt",
            "com.starrocks.sql.ast.AdminSetReplicaStatusStmt",
            "com.starrocks.sql.ast.AdminShowAutomatedSnapshotStmt",
            "com.starrocks.sql.ast.AdminShowConfigStmt",
            "com.starrocks.sql.ast.AdminShowReplicaDistributionStmt",
            "com.starrocks.sql.ast.AdminShowReplicaStatusStmt",
            "com.starrocks.sql.ast.AdminShowTabletStatusStmt",
            "com.starrocks.sql.ast.AdminSkipCommittedTransactionStmt",
            "com.starrocks.sql.ast.AlterCatalogStmt",
            "com.starrocks.sql.ast.AlterDatabaseQuotaStmt",
            "com.starrocks.sql.ast.AlterDatabaseRenameStatement",
            "com.starrocks.sql.ast.AlterDatabaseSetStmt",
            "com.starrocks.sql.ast.AlterLoadStmt",
            "com.starrocks.sql.ast.AlterResourceStmt",
            "com.starrocks.sql.ast.AlterRoleStmt",
            "com.starrocks.sql.ast.AlterStorageVolumeStmt",
            "com.starrocks.sql.ast.AlterSystemStmt",
            "com.starrocks.sql.ast.AlterTaskStmt",
            "com.starrocks.sql.ast.AlterUserStmt",
            "com.starrocks.sql.ast.AnalyzeProfileStmt",
            "com.starrocks.sql.ast.AnalyzeStmt",
            "com.starrocks.sql.ast.BackupStmt",
            "com.starrocks.sql.ast.BaseGrantRevokePrivilegeStmt",
            "com.starrocks.sql.ast.CancelAlterSystemStmt",
            "com.starrocks.sql.ast.CancelAlterTableStmt",
            "com.starrocks.sql.ast.CancelBackupStmt",
            "com.starrocks.sql.ast.CancelCompactionStmt",
            "com.starrocks.sql.ast.CancelExportStmt",
            "com.starrocks.sql.ast.CancelLoadStmt",
            "com.starrocks.sql.ast.CancelRefreshDictionaryStmt",
            "com.starrocks.sql.ast.CancelRefreshMaterializedViewStmt",
            "com.starrocks.sql.ast.CancelStmt",
            "com.starrocks.sql.ast.CleanTemporaryTableStmt",
            "com.starrocks.sql.ast.ClearDataCacheRulesStmt",
            "com.starrocks.sql.ast.CreateAnalyzeJobStmt",
            "com.starrocks.sql.ast.CreateCatalogStmt",
            "com.starrocks.sql.ast.CreateDbStmt",
            "com.starrocks.sql.ast.CreateDictionaryStmt",
            "com.starrocks.sql.ast.CreateFileStmt",
            "com.starrocks.sql.ast.CreateRepositoryStmt",
            "com.starrocks.sql.ast.CreateResourceStmt",
            "com.starrocks.sql.ast.CreateRoleStmt",
            "com.starrocks.sql.ast.CreateStorageVolumeStmt",
            "com.starrocks.sql.ast.CreateUserStmt",
            "com.starrocks.sql.ast.DelBackendBlackListStmt",
            "com.starrocks.sql.ast.DelComputeNodeBlackListStmt",
            "com.starrocks.sql.ast.DelSqlBlackListStmt",
            "com.starrocks.sql.ast.DelSqlDigestBlackListStmt",
            "com.starrocks.sql.ast.DescStorageVolumeStmt",
            "com.starrocks.sql.ast.DescribeStmt",
            "com.starrocks.sql.ast.DropAnalyzeJobStmt",
            "com.starrocks.sql.ast.DropCatalogStmt",
            "com.starrocks.sql.ast.DropDataCacheRuleStmt",
            "com.starrocks.sql.ast.DropDbStmt",
            "com.starrocks.sql.ast.DropDictionaryStmt",
            "com.starrocks.sql.ast.DropFileStmt",
            "com.starrocks.sql.ast.DropFunctionStmt",
            "com.starrocks.sql.ast.DropHistogramStmt",
            "com.starrocks.sql.ast.DropMaterializedViewStmt",
            "com.starrocks.sql.ast.DropRepositoryStmt",
            "com.starrocks.sql.ast.DropResourceGroupStmt",
            "com.starrocks.sql.ast.DropResourceStmt",
            "com.starrocks.sql.ast.DropRoleStmt",
            "com.starrocks.sql.ast.DropStatsStmt",
            "com.starrocks.sql.ast.DropStorageVolumeStmt",
            "com.starrocks.sql.ast.DropTableStmt",
            "com.starrocks.sql.ast.DropTaskStmt",
            "com.starrocks.sql.ast.DropTemporaryTableStmt",
            "com.starrocks.sql.ast.DropUserStmt",
            "com.starrocks.sql.ast.EmptyStmt",
            "com.starrocks.sql.ast.ExecuteAsStmt",
            "com.starrocks.sql.ast.ExecuteScriptStmt",
            "com.starrocks.sql.ast.GrantPrivilegeStmt",
            "com.starrocks.sql.ast.GrantRoleStmt",
            "com.starrocks.sql.ast.HelpStmt",
            "com.starrocks.sql.ast.InstallPluginStmt",
            "com.starrocks.sql.ast.KillAnalyzeStmt",
            "com.starrocks.sql.ast.KillStmt",
            "com.starrocks.sql.ast.PauseRoutineLoadStmt",
            "com.starrocks.sql.ast.RecoverDbStmt",
            "com.starrocks.sql.ast.RecoverPartitionStmt",
            "com.starrocks.sql.ast.RecoverTableStmt",
            "com.starrocks.sql.ast.RefreshConnectionsStmt",
            "com.starrocks.sql.ast.RefreshDictionaryStmt",
            "com.starrocks.sql.ast.RefreshMaterializedViewStatement",
            "com.starrocks.sql.ast.RefreshTableStmt",
            "com.starrocks.sql.ast.RestoreStmt",
            "com.starrocks.sql.ast.ResumeRoutineLoadStmt",
            "com.starrocks.sql.ast.RevokePrivilegeStmt",
            "com.starrocks.sql.ast.RevokeRoleStmt",
            "com.starrocks.sql.ast.SetCatalogStmt",
            "com.starrocks.sql.ast.SetDefaultRoleStmt",
            "com.starrocks.sql.ast.SetDefaultStorageVolumeStmt",
            "com.starrocks.sql.ast.SetRoleStmt",
            "com.starrocks.sql.ast.SetUserPropertyStmt",
            "com.starrocks.sql.ast.ShowAlterStmt",
            "com.starrocks.sql.ast.ShowAnalyzeJobStmt",
            "com.starrocks.sql.ast.ShowAnalyzeStatusStmt",
            "com.starrocks.sql.ast.ShowAuthenticationStmt",
            "com.starrocks.sql.ast.ShowAuthorStmt",
            "com.starrocks.sql.ast.ShowBackendBlackListStmt",
            "com.starrocks.sql.ast.ShowBackendsStmt",
            "com.starrocks.sql.ast.ShowBackupStmt",
            "com.starrocks.sql.ast.ShowBasicStatsMetaStmt",
            "com.starrocks.sql.ast.ShowBrokerStmt",
            "com.starrocks.sql.ast.ShowCatalogsStmt",
            "com.starrocks.sql.ast.ShowCharsetStmt",
            "com.starrocks.sql.ast.ShowCollationStmt",
            "com.starrocks.sql.ast.ShowColumnStmt",
            "com.starrocks.sql.ast.ShowComputeNodeBlackListStmt",
            "com.starrocks.sql.ast.ShowComputeNodesStmt",
            "com.starrocks.sql.ast.ShowCreateDbStmt",
            "com.starrocks.sql.ast.ShowCreateExternalCatalogStmt",
            "com.starrocks.sql.ast.ShowCreateRoutineLoadStmt",
            "com.starrocks.sql.ast.ShowCreateTableStmt",
            "com.starrocks.sql.ast.ShowDataCacheRulesStmt",
            "com.starrocks.sql.ast.ShowDataDistributionStmt",
            "com.starrocks.sql.ast.ShowDataStmt",
            "com.starrocks.sql.ast.ShowDbStmt",
            "com.starrocks.sql.ast.ShowDeleteStmt",
            "com.starrocks.sql.ast.ShowDictionaryStmt",
            "com.starrocks.sql.ast.ShowDynamicPartitionStmt",
            "com.starrocks.sql.ast.ShowEnginesStmt",
            "com.starrocks.sql.ast.ShowEventsStmt",
            "com.starrocks.sql.ast.ShowExportStmt",
            "com.starrocks.sql.ast.ShowFailPointStatement",
            "com.starrocks.sql.ast.ShowFrontendsStmt",
            "com.starrocks.sql.ast.ShowFunctionsStmt",
            "com.starrocks.sql.ast.ShowGrantsStmt",
            "com.starrocks.sql.ast.ShowHistogramStatsMetaStmt",
            "com.starrocks.sql.ast.ShowIndexStmt",
            "com.starrocks.sql.ast.ShowLoadStmt",
            "com.starrocks.sql.ast.ShowLoadWarningsStmt",
            "com.starrocks.sql.ast.ShowMaterializedViewsStmt",
            "com.starrocks.sql.ast.ShowMultiColumnStatsMetaStmt",
            "com.starrocks.sql.ast.ShowOpenTableStmt",
            "com.starrocks.sql.ast.ShowPartitionsStmt",
            "com.starrocks.sql.ast.ShowPluginsStmt",
            "com.starrocks.sql.ast.ShowPrivilegesStmt",
            "com.starrocks.sql.ast.ShowProcStmt",
            "com.starrocks.sql.ast.ShowProcedureStmt",
            "com.starrocks.sql.ast.ShowProcesslistStmt",
            "com.starrocks.sql.ast.ShowProfilelistStmt",
            "com.starrocks.sql.ast.ShowRepositoriesStmt",
            "com.starrocks.sql.ast.ShowResourceGroupStmt",
            "com.starrocks.sql.ast.ShowResourceGroupUsageStmt",
            "com.starrocks.sql.ast.ShowResourcesStmt",
            "com.starrocks.sql.ast.ShowRestoreStmt",
            "com.starrocks.sql.ast.ShowRolesStmt",
            "com.starrocks.sql.ast.ShowRoutineLoadStmt",
            "com.starrocks.sql.ast.ShowRoutineLoadTaskStmt",
            "com.starrocks.sql.ast.ShowRunningQueriesStmt",
            "com.starrocks.sql.ast.ShowSmallFilesStmt",
            "com.starrocks.sql.ast.ShowSnapshotStmt",
            "com.starrocks.sql.ast.ShowSqlBlackListStmt",
            "com.starrocks.sql.ast.ShowSqlDigestBlackListStmt",
            "com.starrocks.sql.ast.ShowStatusStmt",
            "com.starrocks.sql.ast.ShowStorageVolumesStmt",
            "com.starrocks.sql.ast.ShowStreamLoadStmt",
            "com.starrocks.sql.ast.ShowTableStatusStmt",
            "com.starrocks.sql.ast.ShowTableStmt",
            "com.starrocks.sql.ast.ShowTabletStmt",
            "com.starrocks.sql.ast.ShowTemporaryTableStmt",
            "com.starrocks.sql.ast.ShowTransactionStmt",
            "com.starrocks.sql.ast.ShowTriggersStmt",
            "com.starrocks.sql.ast.ShowUserPropertyStmt",
            "com.starrocks.sql.ast.ShowUserStmt",
            "com.starrocks.sql.ast.ShowVariablesStmt",
            "com.starrocks.sql.ast.ShowWarningStmt",
            "com.starrocks.sql.ast.ShowWhiteListStmt",
            "com.starrocks.sql.ast.StopRoutineLoadStmt",
            "com.starrocks.sql.ast.SyncStmt",
            "com.starrocks.sql.ast.TruncateTablePartitionStmt",
            "com.starrocks.sql.ast.TruncateTableStmt",
            "com.starrocks.sql.ast.UninstallPluginStmt",
            "com.starrocks.sql.ast.UnsupportedStmt",
            "com.starrocks.sql.ast.UpdateFailPointStatusStatement",
            "com.starrocks.sql.ast.UseCatalogStmt",
            "com.starrocks.sql.ast.UseDbStmt",
            "com.starrocks.sql.ast.feedback.ClearPlanAdvisorStmt",
            "com.starrocks.sql.ast.feedback.DelPlanAdvisorStmt",
            "com.starrocks.sql.ast.feedback.ShowPlanAdvisorStmt",
            "com.starrocks.sql.ast.group.AlterGroupProviderStmt",
            "com.starrocks.sql.ast.group.CreateGroupProviderStmt",
            "com.starrocks.sql.ast.group.DropGroupProviderStmt",
            "com.starrocks.sql.ast.group.ShowCreateGroupProviderStmt",
            "com.starrocks.sql.ast.group.ShowGroupProvidersStmt",
            "com.starrocks.sql.ast.integration.AlterSecurityIntegrationStatement",
            "com.starrocks.sql.ast.integration.CreateSecurityIntegrationStatement",
            "com.starrocks.sql.ast.integration.DropSecurityIntegrationStatement",
            "com.starrocks.sql.ast.integration.ShowCreateSecurityIntegrationStatement",
            "com.starrocks.sql.ast.integration.ShowSecurityIntegrationStatement",
            "com.starrocks.sql.ast.pipe.AlterPipeStmt",
            "com.starrocks.sql.ast.pipe.DescPipeStmt",
            "com.starrocks.sql.ast.pipe.DropPipeStmt",
            "com.starrocks.sql.ast.pipe.ShowPipeStmt",
            "com.starrocks.sql.ast.spm.ControlBaselinePlanStmt",
            "com.starrocks.sql.ast.spm.DropBaselinePlanStmt",
            "com.starrocks.sql.ast.spm.ShowBaselinePlanStmt",
            "com.starrocks.sql.ast.txn.BeginStmt",
            "com.starrocks.sql.ast.txn.CommitStmt",
            "com.starrocks.sql.ast.txn.RollbackStmt",
            "com.starrocks.sql.ast.warehouse.AlterWarehouseStmt",
            "com.starrocks.sql.ast.warehouse.CreateWarehouseStmt",
            "com.starrocks.sql.ast.warehouse.DropWarehouseStmt",
            "com.starrocks.sql.ast.warehouse.ResumeWarehouseStmt",
            "com.starrocks.sql.ast.warehouse.SetWarehouseStmt",
            "com.starrocks.sql.ast.warehouse.ShowClustersStmt",
            "com.starrocks.sql.ast.warehouse.ShowNodesStmt",
            "com.starrocks.sql.ast.warehouse.ShowWarehousesStmt",
            "com.starrocks.sql.ast.warehouse.SuspendWarehouseStmt",
            "com.starrocks.sql.ast.warehouse.cngroup.AlterCnGroupStmt",
            "com.starrocks.sql.ast.warehouse.cngroup.CnGroupStmtBase",
            "com.starrocks.sql.ast.warehouse.cngroup.CreateCnGroupStmt",
            "com.starrocks.sql.ast.warehouse.cngroup.DropCnGroupStmt",
            "com.starrocks.sql.ast.warehouse.cngroup.EnableDisableCnGroupStmt");

    /**
     * Definitions in the StarRocks syntax: tables (every CREATE TABLE form, temporary and LIKE included, and ALTER
     * TABLE with DROP PARTITIONS WHERE, generated columns and expression partitions), materialized views, and the
     * statements that store a condition (resource group classifiers, data cache rules, kept here because it is not
     * certain that their conditions are not evaluated with the semantics of the parser). Never downgraded (decision
     * of 2026-11-29): ALTER TABLE ... DROP PARTITIONS WHERE p = 'a' || 'b' dropped the partition 'a' (sr-fork-review
     * B P1-1). The forms the Spark grammar reads itself are not affected.
     */
    static final Set<String> DEFINITIONS = Set.of(
            "com.starrocks.sql.ast.AlterResourceGroupStmt",
            "com.starrocks.sql.ast.AlterTableStmt",
            "com.starrocks.sql.ast.CreateDataCacheRuleStmt",
            "com.starrocks.sql.ast.CreateResourceGroupStmt",
            "com.starrocks.sql.ast.CreateTableLikeStmt",
            "com.starrocks.sql.ast.CreateTableStmt",
            "com.starrocks.sql.ast.CreateTemporaryTableLikeStmt",
            "com.starrocks.sql.ast.CreateTemporaryTableStmt",
            CreateMaterializedViewStatement.class.getName(),
            CreateMaterializedViewStmt.class.getName());

    /**
     * Accepted after a look at the content: a SET whose values are literals or bare words (a bare word is the value
     * as text, SetStmtAnalyzer) and of user variables to a literal; an ALTER MATERIALIZED VIEW whose clause holds no
     * expression, query or property text (RENAME, ACTIVE / INACTIVE, SWAP WITH, DROP COLUMN); a CREATE FUNCTION
     * without an SQL expression body.
     */
    static final Set<String> CHECKED = Set.of(
            SetStmt.class.getName(),
            AlterMaterializedViewStmt.class.getName(),
            CreateFunctionStmt.class.getName());

    /**
     * Queries, writes and the statements that hold one or compute values with the semantics of the parser (CTAS,
     * views, EXPLAIN through QueryStatement and the DML, SUBMIT TASK, PREPARE/EXECUTE, loads, pipes, baselines,
     * plan advisor, EXPORT, TRANSLATE, CALL), and the statements only the Spark dialect builds. Never downgraded,
     * except a QueryStatement that only reads variables ({@link #isVariableRead}).
     */
    static final Set<String> QUERIES_AND_WRITES = Set.of(
            "com.starrocks.connector.parser.spark.SparkSetStmt",
            "com.starrocks.connector.parser.spark.SparkTemporaryTables$ReplaceTemporaryTableStmt",
            "com.starrocks.sql.ast.AlterRoutineLoadStmt",
            "com.starrocks.sql.ast.AlterViewStmt",
            "com.starrocks.sql.ast.CallProcedureStatement",
            "com.starrocks.sql.ast.CreateRoutineLoadStmt",
            "com.starrocks.sql.ast.CreateTableAsSelectStmt",
            "com.starrocks.sql.ast.CreateTemporaryTableAsSelectStmt",
            "com.starrocks.sql.ast.CreateViewStmt",
            "com.starrocks.sql.ast.DataCacheSelectStatement",
            "com.starrocks.sql.ast.DeallocateStmt",
            "com.starrocks.sql.ast.DeleteStmt",
            "com.starrocks.sql.ast.ExecuteStmt",
            "com.starrocks.sql.ast.ExportStmt",
            "com.starrocks.sql.ast.IcebergRewriteStmt",
            "com.starrocks.sql.ast.ImportColumnsStmt",
            "com.starrocks.sql.ast.ImportMetadataStmt",
            "com.starrocks.sql.ast.ImportWhereStmt",
            "com.starrocks.sql.ast.InsertStmt",
            "com.starrocks.sql.ast.LoadStmt",
            "com.starrocks.sql.ast.PrepareStmt",
            "com.starrocks.sql.ast.QueryStatement",
            "com.starrocks.sql.ast.StreamLoadStmt",
            "com.starrocks.sql.ast.SubmitTaskStmt",
            "com.starrocks.sql.ast.UpdateStmt",
            "com.starrocks.sql.ast.feedback.AddPlanAdvisorStmt",
            "com.starrocks.sql.ast.pipe.CreatePipeStmt",
            "com.starrocks.sql.ast.pipe.PipeName",
            "com.starrocks.sql.ast.spm.CreateBaselinePlanStmt",
            "com.starrocks.sql.ast.translate.TranslateStmt");

    private SparkDowngradeScope() {
    }

    private static boolean isBareWord(Expr value) {
        if (value.getClass() != SlotRef.class) {
            return false;
        }
        SlotRef slot = (SlotRef) value;
        QualifiedName name = slot.getQualifiedName();
        return name != null ? name.getParts().size() == 1 : slot.getTblName() == null;
    }

    /**
     * Whether the Spark parser error of a refused request gets {@link #STARROCKS_DIALECT_HINT}: every statement is a
     * session, management or definition statement (none is a query or a write, and no SET holds a subquery), and at
     * least one of them is refused.
     */
    public static boolean refusalHasHint(List<StatementBase> statements) {
        boolean refused = false;
        for (StatementBase statement : statements) {
            String name = statement.getClass().getName();
            if (QUERIES_AND_WRITES.contains(name)) {
                return false;
            }
            if (statement instanceof SetStmt && holdsAQuery((SetStmt) statement)) {
                return false;
            }
            if (!MANAGEMENT.contains(name) && !DEFINITIONS.contains(name) && !CHECKED.contains(name)) {
                return false;
            }
            refused |= !mayDowngrade(statement);
        }
        return refused;
    }

    private static boolean holdsAQuery(SetStmt statement) {
        for (SetListItem item : statement.getSetListItems()) {
            Expr value = item instanceof SystemVariable ? ((SystemVariable) item).getUnResolvedExpression()
                    : item instanceof UserVariable ? ((UserVariable) item).getUnevaluatedExpression() : null;
            if (value != null && value.containsSubclass(Subquery.class)) {
                return true;
            }
        }
        return false;
    }

    /** True if the statement, as the StarRocks parser built it, may run in a Spark session. */
    public static boolean mayDowngrade(StatementBase statement) {
        Class<?> clazz = statement.getClass();
        String name = clazz.getName();
        if (MANAGEMENT.contains(name)) {
            return true;
        }
        if (clazz == QueryStatement.class) {
            return isVariableRead((QueryStatement) statement);
        }
        if (clazz == SetStmt.class) {
            return isManagementSet((SetStmt) statement);
        }
        if (clazz == AlterMaterializedViewStmt.class) {
            return isManagementAlterMaterializedView((AlterMaterializedViewStmt) statement);
        }
        if (clazz == CreateFunctionStmt.class) {
            // CREATE FUNCTION f(x) RETURNS <expression> stores an expression read with the StarRocks semantics
            return ((CreateFunctionStmt) statement).getExpr() == null;
        }
        return false;
    }

    /**
     * {@code SELECT @@name [, @name ...] [LIMIT n]}, which JDBC clients and tools send and the Spark grammar cannot
     * read: no FROM (or FROM dual), every select item is a variable by itself, at most a literal LIMIT without an
     * offset, and nothing else (no DISTINCT, WHERE, GROUP BY, HAVING, ORDER BY, WITH, hint, EXPLAIN, TRACE or INTO
     * OUTFILE), so there is nothing the StarRocks semantics could compute in another way.
     */
    private static boolean isVariableRead(QueryStatement statement) {
        if (statement.isExplain() || statement.hasOutFileClause() || statement.isExistQueryScopeHint()
                || statement.getQueryRelation().getClass() != SelectRelation.class) {
            return false;
        }
        SelectRelation select = (SelectRelation) statement.getQueryRelation();
        Relation from = select.getRelation();
        if (from.getClass() != ValuesRelation.class || !((ValuesRelation) from).isDualRelation()) {
            return false;
        }
        if (select.hasWithClause() || select.hasOrderByClause() || select.hasWhereClause()
                || select.hasGroupByClause() || select.hasHavingClause() || !isLiteralLimit(select.getLimit())) {
            return false;
        }
        SelectList selectList = select.getSelectList();
        if (selectList.isDistinct() || (selectList.getHintNodes() != null && !selectList.getHintNodes().isEmpty())) {
            return false;
        }
        return selectList.getItems().stream().allMatch(item -> !item.isStar() && isVariable(item.getExpr()));
    }

    private static boolean isLiteralLimit(LimitElement limit) {
        return limit == null || (limit.getLimitExpr() instanceof IntLiteral
                && limit.getOffsetExpr() instanceof IntLiteral && limit.getOffset() == 0);
    }

    private static boolean isVariable(Expr expr) {
        return expr.getClass() == VariableExpr.class || expr.getClass() == UserVariableExpr.class;
    }

    /**
     * The clauses of ALTER MATERIALIZED VIEW that hold a name or a status only. Any other clause is refused, a clause
     * added later included: SET (...) stores property text such as partition_retention_condition and
     * time_drift_constraint, expressions that are parsed with the StarRocks semantics and evaluated later (the
     * partition TTL scheduler drops the partitions the condition rejects); REFRESH ... EVERY (INTERVAL ...) and ADD
     * COLUMN ... AS hold expressions.
     */
    private static final Set<Class<?>> NAME_ONLY_MV_CLAUSES = Set.of(TableRenameClause.class,
            AlterMaterializedViewStatusClause.class, SwapTableClause.class, DropMVColumnClause.class);

    private static boolean isManagementAlterMaterializedView(AlterMaterializedViewStmt statement) {
        AlterTableClause clause = statement.getAlterTableClause();
        return clause != null && NAME_ONLY_MV_CLAUSES.contains(clause.getClass());
    }

    /**
     * Only values that are not computed: a literal ({@code -1} is a literal: the StarRocks parser folds the sign into
     * it), a bare word for a system variable (SetStmtAnalyzer takes the name of an unqualified SlotRef as the text of
     * the value, {@code SET autocommit = OFF}), and no value ({@code SET x = DEFAULT}). A qualified name, another
     * variable, a function, an operator or a subquery is refused.
     */
    private static boolean isManagementSet(SetStmt statement) {
        for (SetListItem item : statement.getSetListItems()) {
            if (item instanceof SystemVariable) {
                Expr value = ((SystemVariable) item).getUnResolvedExpression();
                if (value != null && !(value instanceof LiteralExpr) && !isBareWord(value)) {
                    return false;
                }
            } else if (item instanceof UserVariable) {
                if (!(((UserVariable) item).getUnevaluatedExpression() instanceof LiteralExpr)) {
                    return false;
                }
            } else if (!(item instanceof SetNamesVar || item instanceof SetPassVar || item instanceof SetTransaction
                    || item instanceof SetUserPropertyVar)) {
                return false;
            }
        }
        return true;
    }
}
