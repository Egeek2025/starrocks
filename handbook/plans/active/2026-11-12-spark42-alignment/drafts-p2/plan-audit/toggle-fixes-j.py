#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 11 changes (audit-b11.md, Databricks temporary tables) for the
revert-must-fail check.

Usage: toggle-fixes-j.py on|off [J1 ...]   (no item: all of them). All items are FE (cycle.sh revert -j).
J1 the CREATE TEMP TABLE translation (SparkStatementBuilder.visitCreateTable): off throws the former
   unsupported("CREATE TEMPORARY TABLE"), so the statement falls back to the StarRocks parser:
   SparkTemporaryTableTest.testCreateFormsAreTranslated, .testCtasKeepsTheSparkQueryAndTheTypesOfAPermanentCtas and
   .testRejectedClausesAreNamed turn red (the DML, resolution and REPLACE cases create their tables through it too).
J2 DROP TEMP TABLE (visitDropTable): off builds the permanent DropTableStmt: .testDropTempIsTranslated turns red.
J3 [CREATE OR] REPLACE TEMP TABLE (visitReplaceTable): off throws unsupported for every REPLACE, as before batch 11:
   .testReplaceFormsAreTranslated and .testReplaceReplacesTheTableOfTheSession turn red.
J4 the clause checks (SparkTemporaryTables.rejectClauses, D1166): off returns at once: .testRejectedClausesAreNamed
   and the qualified DROP of .testDropTempIsTranslated turn red.
J5 the two lookups of the session's temporary tables (QueryAnalyzer.resolveTable, MetaUtils.getSessionAwareTable,
   D1171): off looks the temporary table up for a qualified reference as well: .testQualifiedReferenceIsThePermanentTable
   turns red (the qualified SELECT returns t_only, the qualified INSERT targets the temporary table).
J6 the DELETE/UPDATE checks (DeleteAnalyzer, UpdateAnalyzer, D1167/D1168): off comments the two hook lines out:
   .testDeleteAndUpdateOfATemporaryTableAreRejected and the unqualified DELETE of
   .testQualifiedReferenceIsThePermanentTable turn red.
J7 the drop of a replaced table (DDLStmtExecutor, StmtExecutor): off comments the two hook lines out, so an existing
   table makes the REPLACE a no-op (IF NOT EXISTS): .testReplaceReplacesTheTableOfTheSession turns red.
J8 the qualified position (SparkTemporaryTables.referencePosition): off returns the plain position, so no reference
   is marked: .testQualifiedReferenceIsThePermanentTable turns red.
J9 the view bodies (SparkTemporaryTables.skipsTemporaryTableInQuery, Q6 of batch 11): off lets a view body of a
   Spark session resolve to the session's temporary table again: .testViewBodyNeverResolvesToATemporaryTable turns red
   (the view scans the temporary table, or fails on the column p that it does not have). J5 off covers it too.
J10 the self reference of a REPLACE (SparkTemporaryTables.rejectSelfReference, Q4 of batch 11): off skips the check,
   so the replacement drops the table its query reads: .testReplaceThatReadsTheReplacedTableIsRejectedBeforeTheDrop
   turns red (no SemanticException).
The off states compile (J5/J6/J7 leave an unused import, which only checkstyle notices; checkstyle runs on the on
state). Every on string is checked not to be a substring of its off string, so a repeated on or off is skipped.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
SR = os.path.join(WT, "fe/fe-core/src/main/java/com/starrocks")
SPARK = SR + "/connector/parser/spark"
EDITS = {
    "J1": [
        (SPARK + "/SparkStatementBuilder.java",
         "            // batch 11 (D1165): the Databricks temporary table, translated here and never downgraded\n"
         "            return createTemporaryTable(ctx, header.identifierReference(), header.EXTERNAL() != null,\n"
         "                    header.IF() != null, ctx.tableProvider(), ctx.createTableClauses(),\n"
         "                    ctx.createOrReplaceTableColTypeList(), ctx.query(), null);\n",
         "            throw unsupported(\"CREATE TEMPORARY TABLE\"); // REVERTED J1\n"),
    ],
    "J2": [
        (SPARK + "/SparkStatementBuilder.java",
         "        if (ctx.TEMPORARY() != null) {\n"
         "            // batch 11 (D1165): DROP TEMP|TEMPORARY TABLE, the session's table only\n",
         "        if (false /* REVERTED J2 ctx.TEMPORARY() != null */) {\n"
         "            // batch 11 (D1165): DROP TEMP|TEMPORARY TABLE, the session's table only\n"),
    ],
    "J3": [
        (SPARK + "/SparkStatementBuilder.java",
         "        if (header.TEMPORARY() == null) {\n"
         "            throw unsupported(ctx);\n",
         "        if (true /* REVERTED J3 header.TEMPORARY() == null */) {\n"
         "            throw unsupported(ctx);\n"),
    ],
    "J4": [
        (SPARK + "/SparkTemporaryTables.java",
         "                              SparkSqlBaseParser.CreateTableClausesContext clauses) {\n"
         "        if (nameParts.size() > 1) {\n",
         "                              SparkSqlBaseParser.CreateTableClausesContext clauses) {\n"
         "        if (nameParts != null) { // REVERTED J4\n"
         "            return;\n"
         "        }\n"
         "        if (nameParts.size() > 1 + 0) {\n"),
    ],
    "J5": [
        # batch 15: since 20ffdcb772c the line also skips the temporary tables of a security policy expression
        # (table = session.isInSecurityPolicyExpressions() || ...); off keeps that part
        (SR + "/sql/analyzer/QueryAnalyzer.java",
         "|| SparkDialectHooks.skipsTemporaryTableInQuery(tableName, session) ? null",
         "|| false /* REVERTED J5 SparkDialectHooks.skipsTemporaryTableInQuery(tableName, session) */ ? null"),
        (SR + "/sql/common/MetaUtils.java",
         "Table table = SparkDialectHooks.skipsTemporaryTable(tableName) ? null",
         "Table table = false /* REVERTED J5 SparkDialectHooks.skipsTemporaryTable(tableName) */ ? null"),
    ],
    "J6": [
        (SR + "/sql/analyzer/DeleteAnalyzer.java",
         "        SparkDialectHooks.checkTemporaryTableWrite(deleteStatement, table, \"DELETE\");",
         "        // REVERTED J6 checkTemporaryTableWrite(deleteStatement, table, \"DELETE\");"),
        (SR + "/sql/analyzer/UpdateAnalyzer.java",
         "        SparkDialectHooks.checkTemporaryTableWrite(updateStmt, table, \"UPDATE\");",
         "        // REVERTED J6 checkTemporaryTableWrite(updateStmt, table, \"UPDATE\");"),
    ],
    "J7": [
        (SR + "/qe/DDLStmtExecutor.java",
         "                SparkDialectHooks.dropReplacedTemporaryTable(stmt, context);",
         "                // REVERTED J7 dropReplacedTemporaryTable(stmt, context);"),
        (SR + "/qe/StmtExecutor.java",
         "                SparkDialectHooks.dropReplacedTemporaryTable(createTemporaryTableStmt, context);",
         "                // REVERTED J7 dropReplacedTemporaryTable(createTemporaryTableStmt, context);"),
    ],
    "J8": [
        (SPARK + "/SparkTemporaryTables.java",
         "        return partCount > 1 ? new QualifiedReferencePosition(pos) : pos;",
         "        return pos; // REVERTED J8 partCount > 1 ? new QualifiedReferencePosition(pos) : pos;"),
    ],
    "J9": [
        (SPARK + "/SparkTemporaryTables.java",
         "        return skipsTemporaryTable(tableName) || inSparkViewBody(session);",
         "        return skipsTemporaryTable(tableName) || false /* REVERTED J9 inSparkViewBody(session) */;"),
    ],
    "J10": [
        (SPARK + "/SparkTemporaryTables.java",
         "        if (replace.getQuery() != null) {\n            rejectSelfReference(replace);",
         "        if (false /* REVERTED J10 replace.getQuery() != null */) {\n            rejectSelfReference(replace);"),
    ],
}
mode = sys.argv[1] if len(sys.argv) > 1 else ""
assert mode in ("on", "off"), __doc__
items = sys.argv[2:] or list(EDITS)
for item in items:
    assert item in EDITS, (item, sorted(EDITS))
    for path, on, off in EDITS[item]:
        assert on not in off, (item, "on is a substring of off")
        s = open(path).read()
        src, dst = (off, on) if mode == "on" else (on, off)
        if dst in s:
            continue
        assert s.count(src) == 1, (item, path, src, s.count(src))
        open(path, "w").write(s.replace(src, dst))
print("J fixes", mode, " ".join(items))
