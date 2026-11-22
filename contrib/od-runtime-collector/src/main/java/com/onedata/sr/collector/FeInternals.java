// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import com.starrocks.authentication.AuthenticationException;
import com.starrocks.authentication.AuthenticationHandler;
import com.starrocks.authentication.AuthenticationMgr;
import com.starrocks.authentication.AuthenticationProvider;
import com.starrocks.authentication.AuthenticationProviderFactory;
import com.starrocks.authentication.LDAPAuthProvider;
import com.starrocks.authentication.SecurityIntegration;
import com.starrocks.authentication.UserAuthenticationInfo;
import com.starrocks.authentication.UserProperty;
import com.starrocks.catalog.UserIdentity;
import com.starrocks.common.Config;
import com.starrocks.common.Pair;
import com.starrocks.common.proc.CurrentQueryInfoProvider;
import com.starrocks.common.util.Counter;
import com.starrocks.common.util.ProfileManager;
import com.starrocks.common.util.RuntimeProfile;
import com.starrocks.common.util.SqlCredentialRedactor;
import com.starrocks.mysql.MysqlChannel;
import com.starrocks.mysql.RequestPackage;
import com.starrocks.mysql.privilege.AuthPlugin;
import com.starrocks.plugin.AuditEvent;
import com.starrocks.qe.ConnectContext;
import com.starrocks.qe.ConnectProcessor;
import com.starrocks.qe.ConnectScheduler;
import com.starrocks.qe.QeProcessorImpl;
import com.starrocks.qe.QueryState;
import com.starrocks.qe.QueryStatisticsItem;
import com.starrocks.qe.StmtExecutor;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.service.ExecuteEnv;
import com.starrocks.service.FrontendOptions;
import com.starrocks.sql.ExplainAnalyzer;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.type.ScalarType;
import com.starrocks.type.Type;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The only place that reads or drives FE internals (D1179; spec-sr.md 0 item 5): ConnectContext, ConnectProcessor,
 * StmtExecutor, MysqlChannel, ConnectScheduler, the authentication manager, ProfileManager, and since SR2
 * QeProcessorImpl, CurrentQueryInfoProvider, ExplainAnalyzer, RuntimeProfile, SqlCredentialRedactor and AuditEvent
 * (D1179: a reading failure only degrades the sample or the event, never the query). A difference between
 * FE versions (4.1.7, port41) is met here; the rest of the plugin sees the plain types of this class.
 *
 * <p>Rules (C1, SR review v2): never call ExecuteAsExecutor directly (it skips the IMPERSONATE check); every statement
 * runs through ConnectProcessor.processOnce, so StmtExecutor analyzes, checks privileges, executes and audits as for a
 * MySQL connection; the context is registered in ConnectScheduler; the executing thread carries the context
 * (setThreadLocalInfo) and drops it afterwards.
 *
 * <p>SR1: {@link #BACKEND} is the {@link FeBackend} of {@link OdExecService}; K0a/K0b verified this class on port41
 * (hpdev, native service account) and on the 4.1.7 development FE (directory service account, D1212/D1213).
 */
public final class FeInternals {
    private FeInternals() {
    }

    /** Receives the logical packets of the running statement (the sink of {@link CapturingChannel}). */
    public interface PacketSink {
        void onPacket(ByteBuffer packet) throws IOException;
    }

    /**
     * A MysqlChannel without a socket (SR review v2 Q2): {@code sendOnePacket} hands every logical packet to the sink
     * of the running statement, before the 16 MB split and without a header; nothing is buffered or sent. Blocking in
     * the sink (back pressure) blocks the executing thread, so the coordinator stops fetching from the BE.
     */
    static final class CapturingChannel extends MysqlChannel {
        private volatile PacketSink sink;
        private volatile Runnable onClose;

        CapturingChannel() {
            super((org.xnio.StreamConnection) null);
        }

        void setSink(PacketSink sink) {
            this.sink = sink;
        }

        void setOnClose(Runnable onClose) {
            this.onClose = onClose;
        }

        @Override
        public void sendOnePacket(ByteBuffer packet) throws IOException {
            PacketSink s = sink;
            if (s != null) {
                s.onPacket(packet.slice());
            }
            accSequenceId();
            isSend = true;
        }

        @Override
        public void sendAndFlush(ByteBuffer packet) throws IOException {
            sendOnePacket(packet);
        }

        @Override
        public void flush() {
        }

        @Override
        public void realNetSend(ByteBuffer buffer) {
        }

        @Override
        public synchronized void close() {
            super.close();
            Runnable r = onClose;
            if (r != null) {
                r.run();
            }
        }
    }

    /** A ConnectContext of the od execution entry: no socket, the capturing channel. */
    static final class OdConnectContext extends ConnectContext {
        OdConnectContext() {
            super();
            mysqlChannel = new CapturingChannel();
        }

        CapturingChannel channel() {
            return (CapturingChannel) mysqlChannel;
        }
    }

    /** Exposes the executor of the statement being processed (column types for ResultMeta). */
    static final class OdConnectProcessor extends ConnectProcessor {
        OdConnectProcessor(ConnectContext ctx) {
            super(ctx);
        }

        StmtExecutor currentExecutor() {
            return executor;
        }
    }

    /** One FE session of the od execution entry. */
    public static final class Session implements FeBackend.Session {
        final OdConnectContext ctx;
        final OdConnectProcessor processor;
        /** D1213 directory lookup of the service account at open, in ms; -1 for a native account (no lookup). */
        volatile double directoryLookupMs = -1;

        private Session(OdConnectContext ctx) {
            this.ctx = ctx;
            this.processor = new OdConnectProcessor(ctx);
        }

        @Override
        public long connectionId() {
            return ctx.getConnectionId();
        }

        @Override
        public double directoryLookupMs() {
            return directoryLookupMs;
        }

        /** Called when the FE closes the channel (KILL CONNECTION, wait_timeout): the entry drops the session. */
        @Override
        public void setOnChannelClose(Runnable r) {
            ctx.channel().setOnClose(r);
        }

        @Override
        public String feSessionId() {
            return ctx.getSessionId() == null ? "" : ctx.getSessionId().toString();
        }
    }

    /** The outcome of one statement, from ctx.getState() (C1: Terminal is built from the state, not from packets). */
    public static final class StatementState {
        public final boolean error;
        public final boolean timeout;
        public final boolean killed;
        public final String errorCode;
        public final String errorMessage;
        public final long affectedRows;
        public final String srQueryId;
        public final String catalog;
        public final String database;

        StatementState(boolean error, boolean timeout, boolean killed, String errorCode, String errorMessage,
                       long affectedRows, String srQueryId, String catalog, String database) {
            this.error = error;
            this.timeout = timeout;
            this.killed = killed;
            this.errorCode = errorCode;
            this.errorMessage = errorMessage;
            this.affectedRows = affectedRows;
            this.srQueryId = srQueryId;
            this.catalog = catalog;
            this.database = database;
        }
    }

    /** The type of an output column from the analyzed statement: StarRocks name, precision, scale. */
    public static final class ColumnType {
        public final String typeName;
        public final int precision;
        public final int scale;

        ColumnType(String typeName, int precision, int scale) {
            this.typeName = typeName;
            this.precision = precision;
            this.scale = scale;
        }
    }

    // ------------------------------------------------------------------------------------------------- session

    /**
     * A context logged in as the service account, the way AuthenticationHandler.authenticate and
     * setAuthenticationResultToContext do it (SR review v2 Q1): qualified user, current user identity, distinguished
     * name, the authentication provider (ConnectProcessor refuses a statement without one), the groups of the group
     * providers, roles, user property. The password is not checked: the bearer token stands for it (C1). Registered
     * in ConnectScheduler so that SHOW PROCESSLIST, KILL and the per-user connection limit see it.
     *
     * <p>As in AuthenticationHandler, a native user is looked up first. When there is none, the account is taken as a
     * directory user (D1209: in the development environment onedata-sr exists only in LDAP,
     * authentication_chain=od_ipa_ldap,native): the first LDAP security integration of authentication_chain gives the
     * provider and the group providers, the identity is ephemeral (no user property), as after an LDAP login. There
     * is no bind (the token stands for the password, D1212); instead every open asks the directory whether the
     * account still exists ({@link ServiceAccountCheck}, D1213: PERMISSION_DENIED when it is absent, UNAVAILABLE when
     * the directory cannot be asked) and resolves its groups again; nothing is cached outside the session. This branch
     * depends on the FE at run time, so the unit tests cover only ServiceAccountCheck; K0b (S1, S11) and the SR1
     * field run in the development environment (T1–T3) verified it.
     *
     * @throws IllegalStateException with the FE's reason when the account is unknown or the scheduler refuses
     */
    public static Session openAsServiceUser(String serviceUser, String remoteHost) {
        double directoryLookupMs = -1;      // native account: no directory lookup (hpdev)
        OdConnectContext ctx = new OdConnectContext();
        GlobalStateMgr gsm = GlobalStateMgr.getCurrentState();
        ctx.setGlobalStateMgr(gsm);
        ctx.setRemoteIP(remoteHost);
        AuthenticationMgr authMgr = gsm.getAuthenticationMgr();
        Map.Entry<UserIdentity, UserAuthenticationInfo> matched;
        try {
            // throws when several identities match (ambiguity is refused on the login path)
            matched = authMgr.getBestMatchedUserIdentityForLogin(serviceUser, remoteHost);
        } catch (AuthenticationException e) {
            throw new IllegalStateException("the service account " + serviceUser + "@" + remoteHost
                    + " cannot log in: " + e.getMessage(), e);
        }
        UserIdentity identity;
        List<String> groupProviders;
        if (matched != null) {
            UserAuthenticationInfo info = matched.getValue();
            AuthenticationProvider provider = AuthPlugin.Server.MYSQL_NATIVE_PASSWORD.name()
                    .equalsIgnoreCase(info.getAuthPlugin())
                    ? AuthenticationProviderFactory.create(info.getAuthPlugin(),
                            new String(info.getPassword(), StandardCharsets.UTF_8))
                    : AuthenticationProviderFactory.create(info.getAuthPlugin(), info.getAuthString());
            if (provider == null) {
                throw new IllegalStateException("no authentication provider for " + serviceUser + " ("
                        + info.getAuthPlugin() + ")");
            }
            ctx.getAccessControlContext().setAuthenticationProvider(provider);
            identity = matched.getKey();
            groupProviders = List.of(Config.group_provider);
        } else {
            DirectoryLogin login = directoryLogin(authMgr, serviceUser, remoteHost);
            // D1213: every OpenSession asks the directory again (three-state lookup of the patches); nothing cached
            long t0 = System.nanoTime();
            try {
                ServiceAccountCheck.require(serviceUser, login.integration,
                        u -> outcome(login.provider.lookupInDirectory(u)));
            } finally {
                directoryLookupMs = (System.nanoTime() - t0) / 1_000_000.0;
            }
            ctx.getAccessControlContext().setAuthenticationProvider(login.provider);
            ctx.setSecurityIntegration(login.integration);
            identity = UserIdentity.createEphemeralUserIdent(serviceUser, remoteHost);
            groupProviders = login.groupProviders;
        }
        ctx.setCurrentUserIdentity(identity);
        ctx.setQualifiedUser(serviceUser);
        ctx.setDistinguishedName(serviceUser);
        Set<String> groups = AuthenticationHandler.resolveGroupsFromProviders(identity, serviceUser, groupProviders);
        ctx.setGroups(groups);
        ctx.setCurrentRoleIds(identity, groups);
        if (!identity.isEphemeral()) {
            UserProperty property = authMgr.getUserProperty(serviceUser);
            ctx.updateByUserProperty(property);
        }
        ConnectScheduler scheduler = ExecuteEnv.getInstance().getScheduler();
        try {
            ctx.setConnectionId(scheduler.getNextConnectionId());
        } catch (ConnectScheduler.ConnectionIdExhaustedException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
        Pair<Boolean, String> registered = scheduler.registerConnection(ctx);
        if (!registered.first) {
            throw new IllegalStateException(registered.second);
        }
        ctx.setStartTime();
        Session session = new Session(ctx);
        session.directoryLookupMs = directoryLookupMs;
        return session;
    }

    /** The patch's lookup result in the terms of {@link ServiceAccountCheck}. */
    private static ServiceAccountCheck.Outcome outcome(LDAPAuthProvider.DirectoryLookup d) {
        if (d == null || d.status() == null) {
            return null;
        }
        switch (d.status()) {
            case FOUND:
                return new ServiceAccountCheck.Outcome(ServiceAccountCheck.Status.FOUND, d.loginNames(), null);
            case ABSENT:
                return new ServiceAccountCheck.Outcome(ServiceAccountCheck.Status.ABSENT, null, null);
            default:
                return new ServiceAccountCheck.Outcome(ServiceAccountCheck.Status.UNAVAILABLE, null, d.failureType());
        }
    }

    /** The LDAP security integration a directory service account logs in through. */
    private static final class DirectoryLogin {
        final String integration;
        final LDAPAuthProvider provider;
        final List<String> groupProviders;

        DirectoryLogin(String integration, LDAPAuthProvider provider, List<String> groupProviders) {
            this.integration = integration;
            this.provider = provider;
            this.groupProviders = groupProviders;
        }
    }

    /** The first LDAP security integration of authentication_chain, as AuthenticationHandler walks it. */
    private static DirectoryLogin directoryLogin(AuthenticationMgr authMgr, String serviceUser, String remoteHost) {
        for (String mechanism : Config.authentication_chain) {
            SecurityIntegration si = authMgr.getSecurityIntegration(mechanism);
            if (si == null) {
                continue;      // "native" has no integration
            }
            AuthenticationProvider provider;
            try {
                provider = si.getAuthenticationProvider();
            } catch (AuthenticationException e) {
                throw new IllegalStateException("security integration " + mechanism + " is unusable: "
                        + e.getMessage(), e);
            }
            if (!(provider instanceof LDAPAuthProvider)) {
                continue;
            }
            // as AuthenticationHandler: no group_provider property = the global default
            List<String> groupProviders = si.getGroupProviderName().isEmpty()
                    ? List.of(Config.group_provider) : si.getGroupProviderName();
            return new DirectoryLogin(mechanism, (LDAPAuthProvider) provider, groupProviders);
        }
        throw new IllegalStateException("the service account " + serviceUser + "@" + remoteHost
                + " is not a native StarRocks user and authentication_chain has no LDAP security integration");
    }

    /** Unregisters the context and releases it (temporary tables included). */
    public static void close(Session session) {
        ExecuteEnv.getInstance().getScheduler().unregisterConnection(session.ctx);
        session.ctx.cleanup();
    }

    // ----------------------------------------------------------------------------------------------- statement

    /**
     * Runs one COM_QUERY on the calling thread through ConnectProcessor.processOnce: parse, analyze, privilege check,
     * execute, audit, and the final OK/EOF/ERR packet, all as for a MySQL connection. {@code customQueryId} is set in
     * the session before and cleared after (D1193, review F2: BEFORE_QUERY and the audit read it from the session);
     * {@code queryTimeoutS} > 0 replaces query_timeout for this statement only.
     */
    public static StatementState run(Session session, String sql, String customQueryId, int queryTimeoutS,
                                     PacketSink sink) throws Exception {
        OdConnectContext ctx = session.ctx;
        int savedTimeout = ctx.getSessionVariable().getQueryTimeoutS();
        ctx.setThreadLocalInfo();
        ctx.channel().setSink(sink);
        try {
            ctx.getSessionVariable().setCustomQueryId(customQueryId == null ? "" : customQueryId);
            if (queryTimeoutS > 0) {
                ctx.getSessionVariable().setQueryTimeoutS(queryTimeoutS);
            }
            byte[] text = sql.getBytes(StandardCharsets.UTF_8);
            byte[] payload = new byte[text.length + 1];
            payload[0] = 0x03;  // COM_QUERY
            System.arraycopy(text, 0, payload, 1, text.length);
            session.processor.processOnce(new RequestPackage(0, ByteBuffer.wrap(payload)));
            QueryState state = ctx.getState();
            boolean error = state.getStateType() == QueryState.MysqlStateType.ERR;
            return new StatementState(error, error && state.getErrType() == QueryState.ErrType.EXEC_TIME_OUT,
                    ctx.isKilled(), error && state.getErrorCode() != null ? state.getErrorCode().name() : null,
                    error ? state.getErrorMessage() : null, state.getAffectedRows(), currentQueryId(session),
                    ctx.getCurrentCatalog(), ctx.getDatabase());
        } finally {
            ctx.getSessionVariable().setCustomQueryId("");
            if (queryTimeoutS > 0) {
                ctx.getSessionVariable().setQueryTimeoutS(savedTimeout);
            }
            ctx.channel().setSink(null);
            ConnectContext.remove();
        }
    }

    /** The StarRocks query id of the statement running in the session (the Registered event). */
    public static String currentQueryId(Session session) {
        return session.ctx.getQueryId() == null ? "" : session.ctx.getQueryId().toString();
    }

    public static String authorizedUser(Session session) {
        UserIdentity u = session.ctx.getCurrentUserIdentity();
        return u == null ? "" : u.toString();
    }

    /** Cancels the running statement and keeps the session (C1: a cancelled stream = Cancel = kill(false)). */
    public static void cancel(Session session, String message) {
        session.ctx.kill(false, message);
    }

    /**
     * The types of the output columns of the statement being executed, from its analyzed query; empty when the
     * statement is not a query (SHOW, DDL) or not analyzed yet, then ResultMeta carries the packet fields only.
     */
    public static List<ColumnType> outputTypes(Session session) {
        List<ColumnType> types = new ArrayList<>();
        StmtExecutor executor = session.processor.currentExecutor();
        StatementBase stmt = executor == null ? null : executor.getParsedStmt();
        if (!(stmt instanceof QueryStatement)) {
            return types;
        }
        try {
            for (Expr e : ((QueryStatement) stmt).getQueryRelation().getOutputExpression()) {
                Type t = e.getType();
                int precision = 0;
                int scale = 0;
                if (t instanceof ScalarType) {
                    precision = ((ScalarType) t).getScalarPrecision();
                    scale = ((ScalarType) t).getScalarScale();
                }
                types.add(new ColumnType(t.toSql(), precision, scale));
            }
        } catch (RuntimeException e) {
            types.clear();
        }
        return types;
    }

    // ------------------------------------------------------------------------------------------- SR2 sampling

    /**
     * A sample of the running statement whose custom_query_id is {@code odQueryId} (C2 field sources):
     * <ul>
     *   <li>the query: QeProcessorImpl.getQueryStatistics, found by its custom_query_id (the key of that map is the
     *   execution id, which is the query id unless the FE retried it);</li>
     *   <li>scanRows, scanBytes, cpuNanos, spillBytes: CurrentQueryInfoProvider (the numbers of
     *   QueryStatisticsInfo; one RPC to the BEs of this query only);</li>
     *   <li>operators and percent: ExplainAnalyzer.analyze(plan, profile), the FE's own count of finished and all
     *   plan nodes of the runtime profile (needs enable_profile; without a profile, or for a short-circuit query, the
     *   counts are 0 and percent is not set); while the profile is not Finished the finished count is kept below the
     *   total ({@link RuntimeSample#clampRunning}, audit-b12 10.12): 100 comes only with the terminal;</li>
     *   <li>peakMemoryBytes: QueryPeakMemoryUsagePerNode of the runtime profile, when it has one.</li>
     * </ul>
     * Null when the FE has no such query (not started yet, or done).
     */
    public static RuntimeSample sample(String odQueryId) {
        if (odQueryId == null || odQueryId.isEmpty()) {
            return null;
        }
        QueryStatisticsItem item = null;
        for (QueryStatisticsItem i : QeProcessorImpl.INSTANCE.getQueryStatistics().values()) {
            if (odQueryId.equals(i.getCustomQueryId())) {
                item = i;
                break;
            }
        }
        if (item == null) {
            return null;
        }
        Long scanRows = null;
        Long scanBytes = null;
        Long cpuNanos = null;
        Long spillBytes = null;
        try {
            CurrentQueryInfoProvider.QueryStatistics q = new CurrentQueryInfoProvider()
                    .getQueryStatistics(Collections.singletonList(item)).get(item.getQueryId());
            if (q != null) {
                scanRows = q.getScanRows();
                scanBytes = q.getScanBytes();
                cpuNanos = q.getCpuCostNs();
                spillBytes = q.getSpillBytes();
            }
        } catch (Exception e) {
            // the BEs did not answer: a sample without statistics (D1179)
        }
        long finished = 0;
        long total = 0;
        Long peak = null;
        ProfileManager.ProfileElement element = ProfileManager.getInstance().getProfileElement(item.getQueryId());
        if (element != null) {
            RuntimeProfile profile = element.getRuntimeProfile();
            if (profile != null) {
                peak = ProfileDigest.peakMemory(node(executionOf(profile)));
                if (element.plan != null) {
                    try {
                        // 10.12: finished stays below the total until the profile is Finished (TC-282)
                        long[] counts = RuntimeSample.progressOf(ExplainAnalyzer.analyze(element.plan, profile));
                        if (counts != null) {
                            finished = counts[0];
                            total = counts[1];
                        }
                    } catch (Exception e) {
                        // pipeline_profile_level is not 1, or the profile is incomplete: no counts
                    }
                }
            }
        }
        return new RuntimeSample(RuntimeSample.percentOf(finished, total), finished, total, scanRows, scanBytes,
                cpuNanos, peak, spillBytes);
    }

    /** The digest of the finished query's profile (GetProfile, QUERY_TERMINAL); null when ProfileManager has none. */
    public static ProfileDigest profile(String srQueryId) {
        if (srQueryId == null || srQueryId.isEmpty()) {
            return null;
        }
        ProfileManager.ProfileElement element = ProfileManager.getInstance().getProfileElement(srQueryId);
        RuntimeProfile profile = element == null ? null : element.getRuntimeProfile();
        return profile == null ? null : ProfileDigest.walk(node(profile));
    }

    private static RuntimeProfile executionOf(RuntimeProfile query) {
        RuntimeProfile e = query.getChild("Execution");
        return e == null ? query : e;
    }

    /** RuntimeProfile as the FE-free tree of {@link ProfileDigest}. */
    static ProfileDigest.Node node(RuntimeProfile p) {
        return new ProfileDigest.Node() {
            @Override
            public String name() {
                return p.getName();
            }

            @Override
            public Long counter(String name) {
                Counter c = p.getCounter(name);
                return c == null ? null : c.getValue();
            }

            @Override
            public String info(String key) {
                return p.getInfoString(key);
            }

            @Override
            public List<ProfileDigest.Node> children() {
                List<ProfileDigest.Node> out = new ArrayList<>();
                for (Pair<RuntimeProfile, Boolean> c : p.getChildList()) {
                    out.add(node(c.first));
                }
                return out;
            }
        };
    }

    public static String redactCredentials(String text) {
        return SqlCredentialRedactor.redact(text);
    }

    /** The fields of an AFTER_QUERY event the collector uses, copied on the audit thread (C2 field sources). */
    public static AuditFacts auditFacts(AuditEvent e, long receivedMs) {
        AuditFacts a = new AuditFacts();
        a.queryId = nonNull(e.queryId);
        a.customQueryId = nonNull(e.customQueryId);
        a.sessionId = nonNull(e.sessionId);
        a.user = nonNull(e.user);
        a.authorizedUser = nonNull(e.authorizedUser);
        a.state = nonNull(e.state);
        a.errorCode = nonNull(e.errorCode);
        a.errorMessage = nonNull(e.errorMessage);
        a.querySource = nonNull(e.querySource);
        a.queryTimeMs = e.queryTime;
        a.pendingTimeMs = e.pendingTimeMs;
        a.returnRows = e.returnRows;
        a.scanRows = e.scanRows;
        a.scanBytes = e.scanBytes;
        a.cpuCostNs = e.cpuCostNs;
        a.memCostBytes = e.memCostBytes;
        a.spilledBytes = e.spilledBytes;
        a.receivedMs = receivedMs;
        return a;
    }

    private static String nonNull(String s) {
        return s == null ? "" : s;
    }

    // ---------------------------------------------------------------------------------------------------- other

    public static boolean hasProfile(String queryId) {
        return queryId != null && !queryId.isEmpty() && ProfileManager.getInstance().hasProfile(queryId);
    }

    public static String feHost() {
        return FrontendOptions.getLocalHostAddress();
    }

    /**
     * C1 server_version_text (K0b F4). {@code com.starrocks.common.Version} holds compile-time constants, so they are
     * read by reflection: a direct reference would be inlined with the values of the FE this plugin was compiled
     * against (port41: "UNKNOWN").
     */
    public static String serverVersionText() {
        try {
            Class<?> v = Class.forName("com.starrocks.common.Version");
            return ServerVersion.text((String) v.getField("STARROCKS_VERSION").get(null),
                    (String) v.getField("STARROCKS_COMMIT_HASH").get(null));
        } catch (ReflectiveOperationException | RuntimeException e) {
            return ServerVersion.UNKNOWN;
        }
    }

    /** The real FE for {@link OdExecService}. */
    static final FeBackend BACKEND = new FeBackend() {
        @Override
        public FeBackend.Session open(String serviceUser, String remoteHost) {
            // FeBackend.Session shadows FeInternals.Session in this body: the FE session type is always qualified
            return openAsServiceUser(serviceUser, remoteHost);
        }

        @Override
        public StatementState run(FeBackend.Session session, String sql, String customQueryId, int queryTimeoutS,
                                  PacketSink sink) throws Exception {
            return FeInternals.run((FeInternals.Session) session, sql, customQueryId, queryTimeoutS, sink);
        }

        @Override
        public String currentQueryId(FeBackend.Session session) {
            return FeInternals.currentQueryId((FeInternals.Session) session);
        }

        @Override
        public String authorizedUser(FeBackend.Session session) {
            return FeInternals.authorizedUser((FeInternals.Session) session);
        }

        @Override
        public void cancel(FeBackend.Session session, String message) {
            FeInternals.cancel((FeInternals.Session) session, message);
        }

        @Override
        public void close(FeBackend.Session session) {
            FeInternals.close((FeInternals.Session) session);
        }

        @Override
        public List<ColumnType> outputTypes(FeBackend.Session session) {
            return FeInternals.outputTypes((FeInternals.Session) session);
        }

        @Override
        public RuntimeSample sample(String odQueryId) {
            return FeInternals.sample(odQueryId);
        }

        @Override
        public ProfileDigest profile(String srQueryId) {
            return FeInternals.profile(srQueryId);
        }

        @Override
        public String redactCredentials(String text) {
            return FeInternals.redactCredentials(text);
        }

        @Override
        public String feHost() {
            return FeInternals.feHost();
        }

        @Override
        public String serverVersionText() {
            return FeInternals.serverVersionText();
        }
    };
}
