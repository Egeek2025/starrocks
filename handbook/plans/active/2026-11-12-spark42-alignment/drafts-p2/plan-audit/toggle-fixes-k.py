#!/usr/bin/env python3
"""Revert (off) or restore (on) the batch 12.0 plugin implementation (audit-b12.md, contrib/od-runtime-collector) for
the revert-must-fail check of the plugin unit tests (cycle.sh plugin-revert).

Usage: toggle-fixes-k.py on|off [K1 ...]   (no item: all of them). All items are in contrib/od-runtime-collector.
K1 CollectorConfig: a missing required key is not recorded: CollectorConfigTest.testMissingRequiredKeysAreAllReported
   turns red.
K2 CollectorConfig: no range check: CollectorConfigTest.testValuesOutOfRange and .testAllProblemsAreReportedTogether
   turn red.
K3 CollectorConfig: no unknown key check: CollectorConfigTest.testUnknownKeyUnderOdIsAnError turns red.
K4 CollectorConfig: TLS=true is not refused as reserved (it is reported as "must be true or false" instead):
   CollectorConfigTest.testTlsIsReserved turns red.
K5 UserNames: the rule searches instead of matching the whole string ("a`b" has the match "a"):
   UserNamesTest.testTheSamplesOfTheJdbcPath, .testLengthBounds, .testFirstCharacter, .testTheWholeStringIsMatched,
   .testOnlyAscii (the zero-width space case), .testRequireValidDoesNotEchoTheName and
   CollectorConfigTest.testValuesOfTheWrongForm turn red.
K6 OdExecProtocol: the sha256 is not registered: OdExecProtocolContractTest.testTheConstantsAreTheRegistration turns red.
K7 OdExecProtocol: the version is 0: OdExecProtocolContractTest.testTheConstantsAreTheRegistration turns red.
K8 the proto file changes without a new registration (a space before a semicolon, still valid proto):
   OdExecProtocolContractTest.testTheProtoFileIsTheRegisteredOne turns red.
K9  MysqlPackets: 0xFB is not read as NULL (it is taken for a length): MysqlPacketsTest.testNullCell and the K0a
    samples MysqlPacketsK0aSamplesTest.testNullCells, .testTheTypesTable, .testAnArithmeticErrorIsANullResult turn red.
K10 MysqlPackets: every packet starting with 0xFE is an EOF: MysqlPacketsTest.testARowStartingWithFeIsARow turns red.
K11 MysqlPackets: the 0xFC length (2 bytes) is read as 1 byte: MysqlPacketsTest.testLongCellsUseMultiByteLengths
    turns red.
K12 RowBatcher: no byte limit: RowBatcherTest.testByteLimit turns red.
K13 Tokens: any non-empty bearer token is accepted: TokensTest.testOneToken and .testAnEmptyOrMissingFileAcceptsNothing
    (the empty file) turn red.
K14 OdSql: EXECUTE AS takes the user name unchecked: OdSqlTest.testExecuteAsRefusesAnUnsafeName turns red.
K15 OdSql: custom_query_id is never reserved: OdSqlTest.testReservedVariable and .testSetVariable turn red.
K16 (removed in SR1: the K0 service-account switch it reverted is gone; the number is not reused.)
K17 ServiceAccountCheck (D1213): an ABSENT directory service account is accepted instead of refused:
    ServiceAccountCheckTest.testAnAbsentAccountIsRefused and .testEveryOpenAsksTheDirectoryAgain turn red.
SR1 (audit-b12 section 8; OdExecServiceTest runs the entry against a fake FE replaying the K0a captures):
K18 CollectorConfig: the removed od.k0.* keys are only "unknown keys": CollectorConfigTest.testTheK0KeysAreRefused.
K19 OdExecService: Cancel finds the statement but does not cancel it: OdExecServiceTest.testCancelStopsTheRunningStatement
    (and the tests that end their slow statement with Cancel).
K20 OdExecService: SHOW columns keep an empty type_name: OdExecServiceTest.testShowColumnsGetATypeName.
K21 BatchLimits: a value above the server cap is accepted: BatchLimitsTest.testAboveTheCapIsRefused and
    OdExecServiceTest.testBatchLimitsAboveTheServerAreRefused.
K22 OdExecService: od.exec.max_sessions is not enforced: OdExecServiceTest.testTheSessionLimit.
K23 OdExecService: idle sessions are never closed: OdExecServiceTest.testIdleSessionsAreClosed.
K24 OdExecService: od.exec.max_running_statements is not enforced: OdExecServiceTest.testTheRunningStatementsLimit.
K25 OdExecService: the D1213 refusal of the service account is UNAVAILABLE instead of PERMISSION_DENIED:
    OdExecServiceTest.testTheServiceAccountOutsideTheDirectoryIsPermissionDenied.
K26 ServerVersion: the FE's "UNKNOWN" is passed on: ServerVersionTest.testAnFeWithoutVersionGetsThePlaceholder.
K27 OdExecService: a second statement in the same session is not refused: OdExecServiceTest.testOneStatementAtATime.
K28 OdExecService: a refused EXECUTE AS opens the session anyway:
    OdExecServiceTest.testAnImpersonationRefusalIsPermissionDeniedWithTheFeText.
K29 OdExecService: Execute on an unknown session is FAILED_PRECONDITION: OdExecServiceTest.testAnUnknownSessionIsNotFound.
K30 OdExecService (SR1 r1 R1-1, D1215): the Cancel is applied once only and a requested Cancel always reports CANCELED:
    OdExecServiceTest.testACancelBeforeTheExecutorExistsStillReachesIt and
    .testACancelThatCannotTakeEffectReportsTheRealResult turn red. (SR2: the second edit is now on Outcomes.)
SR2 (audit-b12 section 10):
K31 (removed in sr2b: the C2 text eventId it reverted is gone, D1216 takes RuntimeIds; replaced by K49, the number
    is not reused.)
K32 RuntimeEvents: PROGRESS_SNAPSHOT on stream lifecycle: RuntimeEventsTest.testTheSnapshotIsShapedLikeTheProgressSample
    and RuntimeCollectorTest.testASnapshotEveryTenSeconds.
K33 RuntimeEvents: a direct query keeps the bare StarRocks id as queryId: RuntimeEventsTest.testADirectQueryIsDirectStarRocks
    and RuntimeCollectorTest.testOdSetupAndDirectQueries.
K34 RuntimeEvents: normalizedState only inside payload.starrocks, not at the top: RuntimeEventsTest.testTheTerminalPayload,
    .testAFailedTerminalHasTheErrorAndNoProgress and RuntimeCollectorTest.testTheOdTerminalReportsTheStateOfItsTerminal,
    .testTheTerminalStateOutranksTheAudit.
K35 Outcomes: the audit ignores the od kill text: OutcomesTest.testOnlyACancelTheFeDidIsCanceled.
K36 Outcomes: the audit never reports TIMEOUT: OutcomesTest.testATimeoutIsTimeout.
K37 Redactor: the platform rule (D105) is not applied: RedactorTest.testThePlatformRuleHidesAPassword.
K38 Redactor: an FE pass that fails lets the text through: RedactorTest.testTheFePassRunsFirstAndAFailureHidesEverything.
K39 EventSender: a full queue throws instead of dropping: EventSenderTest.testAFullQueueDropsAndCountsWithoutBlocking.
K40 ProfileDigest: totalOperators counts the cut list: ProfileDigestTest.testTheTopTwentyAndTheTotalBeforeTheCut and
    RuntimeEventsTest.testTheTerminalPayload.
K41 ProfileDigest: the times of one plan node's operators are not added up: ProfileDigestTest.testOnePlanNodeIsOneOperator.
K42 RuntimeCollector: the OpenSession setup statements are sent as direct queries:
    RuntimeCollectorTest.testOdSetupAndDirectQueries.
K43 RuntimeCollector: the profile is not waited for (D1180): RuntimeCollectorTest.testTheProfileIsWaitedFor and
    .testWithoutAProfileOnlyTheMetricsGoAfterTheRetries.
K44 RuntimeCollector: a PROGRESS_SNAPSHOT for every sample: RuntimeCollectorTest.testASnapshotEveryTenSeconds.
K45 RuntimeCollector: the od QUERY_TERMINAL ignores the state of its Terminal: RuntimeCollectorTest.testTheTerminalStateOutranksTheAudit.
K46 OdExecService: a Progress for every sample, changed or not: OdExecServiceTest.testRunningSamplesBecomeProgressEvents.
K47 OdExecService: the sampler sends Progress before Registered: OdExecServiceTest.testRunningSamplesBecomeProgressEvents.
K48 OdExecService: GetProfile answers while the statement runs: OdExecServiceTest.testGetProfileAfterTheTerminal.
SR2 r1 (audit-b12 section 10.8, D1216):
K49 RuntimeEvents (D1216): eventId joins its parts with ':' instead of NUL, so it is not RuntimeIds:
    RuntimeEventsTest.testTheEventIdIsTheAlgorithmOfRuntimeIds.
K50 CollectorConfig: the keepalive keys are not read, the values are grpc-java's defaults (300 s, false):
    CollectorConfigTest.testDefaults and .testTheKeepAlivePolicy.
SR2 r1 (audit-b12 section 10.9, R2-1/R2-2):
K51 RuntimeCollector: an od statement whose AFTER_QUERY never comes is not sent from its end:
    RuntimeCollectorTest.testAnOdStatementWithoutAuditIsStillSent and OdExecServiceTest.testAnOdStatementWhoseAuditNeverComesIsStillSent.
K52 RuntimeCollector: the AFTER_QUERY event does not claim its od statement, so it is sent twice:
    RuntimeCollectorTest.testTheAuditFirstMeansOneEvent and .testAnOdStatementWithoutAuditIsStillSent.
K53 RuntimeCollector: a profile lookup that throws an Error loses the event (only RuntimeException is caught):
    RuntimeCollectorTest.testAProfileThatFailsStillSendsTheTerminal.
K54 RuntimeCollector: the counters are logged every minute, changed or not: RuntimeCollectorTest.testTheCountersAreLoggedWhenTheyChange.
K55 OdExecService: the end of the stream is not handed to the collector:
    OdExecServiceTest.testAnOdStatementWhoseAuditNeverComesIsStillSent.
sr2c addendum (audit-b12 10.9.7):
K56 RuntimeCollector: the QUERY_TERMINAL from the end drops the Terminal's error text (no payload.errorMessage):
    RuntimeCollectorTest.testTheTerminalFromTheEndCarriesTheError.
K57 RuntimeCollector: every QUERY_TERMINAL takes a new sequence, so the two paths give two eventIds:
    RuntimeCollectorTest.testBothPathsGiveTheSameEventId.
V1 (audit-b12 10.11, a profile without operators):
K58 ProfileDigest.ready (10.11.7: moved from RuntimeCollector): a profile without operators counts as ready, it is
    not looked up again: RuntimeCollectorTest.testAnEmptyProfileIsLookedUpAgain,
    .testOperatorsThatComeDuringTheRetriesAreSent, .testAProfileThatStaysEmptyIsNotAvailable,
    ProfileDigestRealSamplesTest.testAProfileWithoutContent and ProfileDigestTest.testWithoutAQueryStateTheOperatorsDecide.
K59 RuntimeCollector: a profile still not final after the retries is sent as available:
    RuntimeCollectorTest.testAProfileThatStaysEmptyIsNotAvailable and .testAProfileThatStaysRunningIsNotAvailable.
K60 OdExecService: GetProfile answers available with no operators or Running:
    OdExecServiceTest.testGetProfileWithoutOperatorsIsNotAvailable and .testGetProfileOfARunningProfileIsNotAvailable.
K61 ProfileDigest: the operator pattern takes only non-negative plan node ids (RESULT_SINK/CHUNK_ACCUMULATE,
    plan_node_id=-1, are lost): ProfileDigestRealSamplesTest.testTheFinalProfileOfTheLongQuery, .testTheV1LongQuery
    and ProfileDigestTest.testOnePlanNodeIsOneOperator.
Q-V1-2 (audit-b12 10.11.7, Query State and 12 retries):
K62 ProfileDigest.ready: Query State Running counts as final: ProfileDigestRealSamplesTest.testARunningProfileIsNotReady,
    ProfileDigestTest.testWithoutAQueryStateTheOperatorsDecide, RuntimeCollectorTest.testARunningProfileIsWaitedForTheFinishedOne,
    .testAProfileThatStaysRunningIsNotAvailable and OdExecServiceTest.testGetProfileOfARunningProfileIsNotAvailable.
K63 RuntimeCollector: 5 retries instead of 12: RuntimeCollectorTest.testAProfileThatStaysRunningIsNotAvailable and
    .testTheWarnNamesTheRetriesAndTheState.
K64 ProfileDigest.ready: a profile without Query State is never final: ProfileDigestTest.testWithoutAQueryStateTheOperatorsDecide.
TC-282 (audit-b12 10.12, a running sample at 100%):
K65 RuntimeSample.clampRunning: a Running count is not clamped: RuntimeProgressSamplesTest.testARunningFullCountStaysBelowTheTotal,
    .testTheEdgesOfTheClamp, .testTheTwoQueriesInTheirOrder and .testBothPathsGiveTheSamePercentAndTheTerminal100.
K66 RuntimeSample.clampRunning: a Finished count is clamped too: RuntimeProgressSamplesTest.testAFinishedProfileIsStill100,
    .testTheEdgesOfTheClamp and .testTheTwoQueriesInTheirOrder.
K67 RuntimeSample.clampRunning: a count without Query State is not clamped: RuntimeProgressSamplesTest.testTheEdgesOfTheClamp.
The off states compile. Every on string is checked not to be a substring of its off string, so a repeated on or off
is skipped.
"""
import os
import sys

WT = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 6))
M = os.path.join(WT, "contrib/od-runtime-collector")
J = M + "/src/main/java/com/onedata/sr/collector"
SHA = "d7f4662c14535d2389d2a96bf494730b1371c1d4055810b54287deb6e0b9b1e4"
OES = J + "/OdExecService.java"
EDITS = {
    "K1": [
        (J + "/CollectorConfig.java",
         "            if (v == null || v.isEmpty()) {\n                errors.add(key + \" is required\");",
         "            if (v == null || v.isEmpty()) {\n                // REVERTED K1 errors.add(key + \" is required\");"),
    ],
    "K2": [
        (J + "/CollectorConfig.java",
         "            if (n < min || n > max) {",
         "            if (false /* REVERTED K2 n < min || n > max */) {"),
    ],
    "K3": [
        (J + "/CollectorConfig.java",
         "                } else if (key.startsWith(\"od.\") && !KNOWN_KEYS.contains(key)) {",
         "                } else if (false /* REVERTED K3 key.startsWith(\"od.\") && !KNOWN_KEYS.contains(key) */) {"),
    ],
    "K4": [
        (J + "/CollectorConfig.java",
         "            if (\"true\".equals(b)) {",
         "            if (false /* REVERTED K4 \"true\".equals(b) */) {"),
    ],
    "K5": [
        (J + "/UserNames.java",
         "        return user != null && SAFE_USER.matcher(user).matches();",
         "        return user != null && SAFE_USER.matcher(user).find(); // REVERTED K5 matches()"),
    ],
    "K6": [
        (J + "/OdExecProtocol.java",
         "    public static final String PROTO_SHA256 = \"" + SHA + "\";",
         "    public static final String PROTO_SHA256 = \"\"; // REVERTED K6 " + SHA),
    ],
    "K7": [
        (J + "/OdExecProtocol.java",
         "    public static final int VERSION = 1;",
         "    public static final int VERSION = 0; // REVERTED K7"),
    ],
    "K8": [
        (M + "/proto/od/runtime/v1/od_exec.proto",
         "syntax = \"proto3\";\n",
         "syntax = \"proto3\" ; // REVERTED K8\n"),
    ],
    "K9": [
        (J + "/MysqlPackets.java",
         "                    cells.add(r.peek() == 0xFB ? r.skipNull() : r.lenencBytes());",
         "                    cells.add(false /* REVERTED K9 r.peek() == 0xFB */ ? r.skipNull() : r.lenencBytes());"),
    ],
    "K10": [
        (J + "/MysqlPackets.java",
         "        return first == 0xFE && length < 9;",
         "        return first == 0xFE; // REVERTED K10 && length < 9"),
    ],
    "K11": [
        (J + "/MysqlPackets.java",
         "                case 0xFC:\n                    return u16();",
         "                case 0xFC:\n                    return u8(); // REVERTED K11 u16()"),
    ],
    "K12": [
        (J + "/RowBatcher.java",
         "        if (rows.size() >= maxRows || bytes >= maxBytes) {",
         "        if (rows.size() >= maxRows) { // REVERTED K12 || bytes >= maxBytes"),
    ],
    "K13": [
        (J + "/Tokens.java",
         "            ok |= MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), presented);",
         "            ok |= presented.length > 0; // REVERTED K13 MessageDigest.isEqual(token, presented)"),
    ],
    "K14": [
        (J + "/OdSql.java",
         "        String u = UserNames.requireValid(user, \"user\");",
         "        String u = user; // REVERTED K14 UserNames.requireValid(user, \"user\")"),
    ],
    "K15": [
        (J + "/OdSql.java",
         "        return sql != null && RESERVED.matcher(sql).find();",
         "        return false; // REVERTED K15 sql != null && RESERVED.matcher(sql).find()"),
    ],
    "K17": [
        (J + "/ServiceAccountCheck.java",
         "        throw new Refused(prefix(serviceUser, integration) + \"it was not found in the directory\");",
         "        return; // REVERTED K17 throw new Refused(not found in the directory)"),
    ],
    "K18": [
        (J + "/CollectorConfig.java",
         "                if (key.startsWith(REMOVED_K0_PREFIX)) {",
         "                if (false /* REVERTED K18 key.startsWith(REMOVED_K0_PREFIX) */) {"),
    ],
    "K19": [
        (OES,
         "            st.cancelRequested(\"Cancel of the client\");",
         "            // REVERTED K19 st.cancelRequested(Cancel of the client)"),
    ],
    "K20": [
        (OES,
         "                    col.setTypeName(TypeNames.fallback(c.type, c.charset));",
         "                    col.setTypeName(\"\"); // REVERTED K20 TypeNames.fallback(c.type, c.charset)"),
    ],
    "K21": [
        (J + "/BatchLimits.java",
         "        if (requested > cap) {",
         "        if (false /* REVERTED K21 requested > cap */) {"),
    ],
    "K22": [
        (OES,
         "            if (n >= config.maxSessions()) {",
         "            if (false /* REVERTED K22 n >= config.maxSessions() */) {"),
    ],
    "K23": [
        (OES,
         "            if (!s.running.get() && s.lastUsedMs < limit) {",
         "            if (false /* REVERTED K23 !s.running.get() && s.lastUsedMs < limit */) {"),
    ],
    "K24": [
        (OES,
         "        if (!runningSlots.tryAcquire()) {",
         "        if (false /* REVERTED K24 !runningSlots tryAcquire */) {"),
    ],
    "K25": [
        (OES,
         "            throw Status.PERMISSION_DENIED.withDescription(e.getMessage()).asException();",
         "            throw Status.UNAVAILABLE.withDescription(e.getMessage()).asException(); // REVERTED K25 PERM_DENIED"),
    ],
    "K26": [
        (J + "/ServerVersion.java",
         "        if (!known(version)) {\n            return UNKNOWN;",
         "        if (!known(version)) {\n            return version + \"-\" + commit; // REVERTED K26 UNKNOWN"),
    ],
    "K27": [
        (OES,
         "        if (!session.running.compareAndSet(false, true)) {",
         "        if (false /* REVERTED K27 !session.running.compareAndSet(false, true) */) {"),
    ],
    "K28": [
        (OES,
         "                throw Status.PERMISSION_DENIED.withDescription(s.errorMessage).asException();",
         "                // REVERTED K28 throw PERMISSION_DENIED(s.errorMessage)"),
    ],
    "K29": [
        (OES,
         "            response.onError(notFound(request.getSessionId()));\n            return;\n        }\n        BatchLimits limits;",
         "            response.onError(Status.FAILED_PRECONDITION.asException()); // REVERTED K29 notFound\n            return;\n"
         "        }\n        BatchLimits limits;"),
    ],
    "K30": [
        (OES,
         "                canceller.schedule(this::applyCancel, CANCEL_RETRY_MS, TimeUnit.MILLISECONDS);",
         "                // REVERTED K30 no retry: canceller.schedule(applyCancel)"),
        (OES,
         "                State real = Outcomes.ofStatement(s, cancelMessage);",
         "                State real = cancelRequested ? State.CANCELED : Outcomes.ofStatement(s, cancelMessage); // REVERTED K30"),
    ],
    "K32": [
        (J + "/RuntimeEvents.java",
         "        String stream = SNAPSHOT.equals(eventType) ? \"progress\" : \"lifecycle\";",
         "        String stream = \"lifecycle\"; // REVERTED K32"),
    ],
    "K33": [
        (J + "/RuntimeEvents.java",
         "        return \"starrocks:\" + clusterId + \":\" + srQueryId;",
         "        return srQueryId; // REVERTED K33"),
    ],
    "K34": [
        (J + "/RuntimeEvents.java",
         "        payload.put(\"normalizedState\", state.name());",
         "        sr.put(\"normalizedState\", state.name()); // REVERTED K34"),
    ],
    "K35": [
        (J + "/Outcomes.java",
         "        return of(error, timeout, false, a.errorMessage, cancelMessage);",
         "        return of(error, timeout, false, a.errorMessage, null); // REVERTED K35"),
    ],
    "K36": [
        (J + "/Outcomes.java",
         "        boolean timeout = TIMEOUT_CODE.equals(a.errorCode) || BE_TIMEOUT_CODE.equals(a.errorCode);",
         "        boolean timeout = false; // REVERTED K36"),
    ],
    "K37": [
        (J + "/Redactor.java",
         "        return RULE.matcher(s).replaceAll(Matcher.quoteReplacement(REPLACEMENT));",
         "        return s; // REVERTED K37"),
    ],
    "K38": [
        (J + "/Redactor.java",
         "            return UNREDACTABLE;\n        }\n        if (s == null) {",
         "            return text; // REVERTED K38\n        }\n        if (s == null) {"),
    ],
    "K39": [
        (J + "/EventSender.java",
         "        if (stopped || !queue.offer(new Event(key, value))) {",
         "        if (stopped || !queue.add(new Event(key, value))) { // REVERTED K39"),
    ],
    "K40": [
        (J + "/ProfileDigest.java",
         "        return operators.size();",
         "        return Math.min(TOP, operators.size()); // REVERTED K40"),
    ],
    "K41": [
        (J + "/ProfileDigest.java",
         "                    s[0] += value(metrics.counter(\"OperatorTotalTime\"));",
         "                    s[0] = value(metrics.counter(\"OperatorTotalTime\")); // REVERTED K41"),
    ],
    "K42": [
        (J + "/RuntimeCollector.java",
         "        if (st == null && (statements.isOdSession(a.sessionId) || !a.external())) {",
         "        if (st == null && !a.external()) { // REVERTED K42"),
    ],
    "K43": [
        (J + "/RuntimeCollector.java",
         "        if (!ready && n < PROFILE_RETRIES && !giveUp) {",
         "        if (false /* REVERTED K43 !ready && n < PROFILE_RETRIES, giveUp */) {"),
    ],
    "K44": [
        (J + "/RuntimeCollector.java",
         "        if (now - st.lastSnapshotMs < config.kafkaSnapshotIntervalMs()) {",
         "        if (false /* REVERTED K44 the snapshot interval */) {"),
    ],
    "K45": [
        (J + "/RuntimeCollector.java",
         "        State state = st != null && st.terminal != null ? st.terminal",
         "        State state = false /* REVERTED K45 */ ? st.terminal"),
    ],
    "K46": [
        (OES,
         "                if (!s.equals(lastSent) && offerProgress(s.progress(System.currentTimeMillis() - startMs))) {",
         "                if (offerProgress(s.progress(System.currentTimeMillis() - startMs))) { // REVERTED K46"),
    ],
    "K47": [
        (OES,
         "                if (s == null || !registerOnce(id, false)) {",
         "                if (s == null) { // REVERTED K47 registerOnce(id, false)"),
    ],
    "K49": [
        (J + "/RuntimeEvents.java",
         "        String input = queryId + \"\\u0000\" + stream + \"\\u0000\" + nativeEventId\n",
         "        String input = queryId + \":\" + stream + \"\\u0000\" + nativeEventId // REVERTED K49\n"),
    ],
    "K50": [
        (J + "/CollectorConfig.java",
         "        permitKeepAliveS = r.integer(PERMIT_KEEPALIVE_S, 60L, 1, 3600);\n"
         "        permitKeepAliveWithoutCalls = r.bool(PERMIT_KEEPALIVE_WITHOUT_CALLS, true);",
         "        permitKeepAliveS = 300; // REVERTED K50 r.integer(PERMIT_KEEPALIVE_S)\n"
         "        permitKeepAliveWithoutCalls = false; // REVERTED K50 r.bool(PERMIT_KEEPALIVE_WITHOUT_CALLS)"),
    ],
    "K51": [
        (J + "/RuntimeCollector.java",
         "            timer.schedule(withoutAudit, auditWaitMs, TimeUnit.MILLISECONDS);",
         "            // REVERTED K51 timer.schedule(withoutAudit, auditWaitMs)"),
    ],
    "K52": [
        (J + "/RuntimeCollector.java",
         "        if (st != null && !st.terminalClaimed.compareAndSet(false, true)) {",
         "        if (false /* REVERTED K52 st.terminalClaimed */) {"),
    ],
    "K53": [
        (J + "/RuntimeCollector.java",
         "        } catch (Throwable e) {\n            // a profile that cannot be read or digested",
         "        } catch (RuntimeException e) { // REVERTED K53 Throwable\n            // a profile that cannot be read or digested"),
    ],
    "K54": [
        (J + "/RuntimeCollector.java",
         "        if (now.equals(lastCounters)) {",
         "        if (false /* REVERTED K54 now.equals(lastCounters) */) {"),
    ],
    "K55": [
        (OES,
         "                collector.ended(entry, config.serviceUser(), s.errorCode, s.errorMessage, clock.getAsLong());",
         "                // REVERTED K55 collector.ended(entry, s.errorCode, s.errorMessage)"),
    ],
    "K56": [
        (J + "/RuntimeCollector.java",
         "        a.errorMessage = errorMessage == null ? \"\" : errorMessage;",
         "        a.errorMessage = \"\"; // REVERTED K56 the Terminal's error text"),
    ],
    "K57": [
        (J + "/RuntimeCollector.java",
         "        long seq = st == null ? 0 : st.terminalSequence();",
         "        long seq = st == null ? 0 : st.sequence.getAndIncrement(); // REVERTED K57 terminalSequence"),
    ],
    "K58": [
        (J + "/ProfileDigest.java",
         "        if (d.totalOperators() == 0) {\n            return false;\n        }\n",
         "        // REVERTED K58 if (d.totalOperators() == 0) return false;\n"),
    ],
    "K59": [
        (J + "/RuntimeCollector.java",
         "        ProfileDigest profile = ProfileDigest.usable(found);",
         "        ProfileDigest profile = found; // REVERTED K59 ProfileDigest.usable(found)"),
    ],
    "K60": [
        (OES,
         "        ProfileDigest d = ProfileDigest.usable(fe.profile(e.srQueryId));",
         "        ProfileDigest d = fe.profile(e.srQueryId); // REVERTED K60 ProfileDigest.usable"),
    ],
    "K61": [
        (J + "/ProfileDigest.java",
         "    private static final Pattern OPERATOR = Pattern.compile(\"^(.*?) \\\\(.*?plan_node_id=([-0-9]+)\\\\).*$\");",
         "    private static final Pattern OPERATOR = Pattern.compile(\"^(.*?) \\\\(.*?plan_node_id=([0-9]+)\\\\).*$\"); // REVERTED K61"),
    ],
    "K62": [
        (J + "/ProfileDigest.java",
         "        return !RUNNING.equals(d.queryState);",
         "        return true; // REVERTED K62 !RUNNING.equals(d.queryState)"),
    ],
    "K63": [
        (J + "/RuntimeCollector.java",
         "    static final int PROFILE_RETRIES = 12;",
         "    static final int PROFILE_RETRIES = 5; // REVERTED K63 12"),
    ],
    "K64": [
        (J + "/ProfileDigest.java",
         "        if (d.queryState == null) {\n            return true;\n        }",
         "        if (d.queryState == null) {\n            return false; // REVERTED K64 true\n        }"),
    ],
    "K65": [
        (J + "/RuntimeSample.java",
         "        return Math.min(finished, total - 1);\n    }",
         "        return finished; // REVERTED K65 Math.min(finished, total - 1)\n    }"),
    ],
    "K66": [
        (J + "/RuntimeSample.java",
         "        if (FINISHED.equals(queryState)) {",
         "        if (false && FINISHED.equals(queryState)) { // REVERTED K66"),
    ],
    "K67": [
        (J + "/RuntimeSample.java",
         "            return finished < total ? finished : total - 1;",
         "            return finished; // REVERTED K67 finished < total ? finished : total - 1"),
    ],
    "K48": [
        (OES,
         "        if (e == null || !e.odSessionId.equals(sessionId) || e.terminal == null || e.srQueryId.isEmpty()) {",
         "        if (e == null || !e.odSessionId.equals(sessionId) || e.srQueryId.isEmpty()) { // REVERTED K48"),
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
print("K fixes", mode, " ".join(items))
