// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import com.onedata.runtime.v1.CloseSessionRequest;
import com.onedata.runtime.v1.Column;
import com.onedata.runtime.v1.ExecuteEvent;
import com.onedata.runtime.v1.ExecuteRequest;
import com.onedata.runtime.v1.OdExecGrpc;
import com.onedata.runtime.v1.OpenSessionRequest;
import com.onedata.runtime.v1.OpenSessionResponse;
import com.onedata.runtime.v1.Row;
import com.onedata.runtime.v1.Terminal;
import io.grpc.ClientInterceptor;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.stub.ClientCallStreamObserver;
import io.grpc.stub.ClientResponseObserver;
import io.grpc.stub.MetadataUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The field driver of the od execution entry (K0, then SR1): a gRPC client that runs scenarios against an installed
 * plugin and writes what came back to {@code <od.k0.out>/<scenario>.txt}, one file per scenario, the same lines on
 * stdout, and one line per scenario in {@code <od.k0.out>/INDEX.txt} (SR1: every scenario is on disk, the K0b S11 gap).
 * It records, it does not judge. Without the property {@code od.k0.scenario} it is skipped, so plugin-ut never runs
 * it; K0b and SR1 run it with plain java inside the FE container ({@link #main}, cycle.sh plugin-k0-pack). The
 * {@code od.k0.*} names are JVM properties of this driver only, not plugin configuration (the plugin refuses od.k0.*
 * keys since SR1).
 *
 * <p>Properties: od.k0.scenario, od.k0.target (host:port), od.k0.token_file, od.k0.user, od.k0.denied_user,
 * od.k0.ghost_user, od.k0.db, od.k0.out, od.k0.repeat.
 *
 * <p>K0 scenarios (K0a on hpdev, K0b in the development environment; their reports are in onedata-platform
 * .scratch/engine-run-metrics/k0/): select ddl dml error null types session running audit big denied baduser badtoken
 * reserved busy, k0b-*. The K0a service-account bypass is gone, so on a cluster without a directory every session is
 * refused; the K0a scenarios that need a session now run only where EXECUTE AS EXTERNAL USER succeeds.
 *
 * <p>SR1 scenarios (audit-b12 section 8, development environment): sr1-identity (current_user(), catalog() not
 * current_catalog() (K0a), SHOW type names, server_version_text), sr1-denied (D1214: od.k0.denied_user defaults to
 * onedata-ops, an IPA account outside the IMPERSONATE policy user=od_*), sr1-ghost (directory guard), sr1-cancel
 * (Cancel RPC), sr1-batch-limit (max_batch_rows above the server cap), busy and reserved as in K0.
 *
 * <p>SR2 scenarios (audit-b12 section 10.5): sr2-progress (a long query with enable_profile: Progress events, then
 * GetProfile after the Terminal, tried 5 times 1 s apart), sr2-ends (FAILED and TIMEOUT), sr2-secret (errors of
 * statements that carry a password literal; nothing is created: the statements do not parse or name no table),
 * sr2c-first (one SUCCEEDED and one FAILED statement, run right after INSTALL PLUGIN). Each
 * prints the od query ids, so the Kafka events of the same statements can be found.
 */
@EnabledIfSystemProperty(named = "od.k0.scenario", matches = ".+")
public class K0Driver {
    private static final String[] ALL = {"select", "ddl", "dml", "error", "null", "types", "session", "running",
        "audit", "big", "denied", "baduser", "badtoken", "reserved", "busy"};

    private final String target = System.getProperty("od.k0.target", "127.0.0.1:9070");
    private final String user = System.getProperty("od.k0.user", "od_ops_user");
    private final String deniedUser = System.getProperty("od.k0.denied_user", "onedata-ops");
    private final String ghostUser = System.getProperty("od.k0.ghost_user", "od_ghost_zz");
    private final String db = System.getProperty("od.k0.db", "k0db");
    private PrintWriter out;
    private int batchRows = 1024;
    private int queryTimeoutS;

    /** K0b runs the driver with plain java inside the FE container (no maven there): same properties as the test. */
    public static void main(String[] args) throws Exception {
        if (System.getProperty("od.k0.scenario", "").isEmpty()) {
            throw new IllegalArgumentException("-Dod.k0.scenario=<scenario[,scenario...]> is required");
        }
        new K0Driver().run();
    }

    @Test
    public void run() throws Exception {
        String scenario = System.getProperty("od.k0.scenario");
        Path dir = Paths.get(System.getProperty("od.k0.out", "target/k0"));
        Files.createDirectories(dir);
        String[] list = "all".equals(scenario) ? ALL : scenario.split(",");
        for (String s : list) {
            try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(dir.resolve(s + ".txt"),
                    StandardCharsets.UTF_8))) {
                out = w;
                line("# K0 scenario " + s + " against " + target + " at " + java.time.Instant.now());
                try {
                    scenario(s);
                } catch (StatusRuntimeException e) {
                    line("GRPC " + e.getStatus().getCode() + " " + e.getStatus().getDescription());
                } catch (Exception e) {
                    line("DRIVER ERROR " + e);
                }
            }
            String done = java.time.Instant.now() + " " + s + " -> " + dir.resolve(s + ".txt");
            Files.writeString(dir.resolve("INDEX.txt"), done + "\n", StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
            System.out.println("scenario " + done);
        }
    }

    private void scenario(String s) throws Exception {
        switch (s) {
            case "select":
                withSession(Map.of(), id -> exec(id, "select 1 as a, 'x' as b, 1.5 as c", 0, 20));
                break;
            case "ddl":
                withSession(Map.of(), id -> {
                    exec(id, "create table if not exists " + db + ".k0_ddl (k int, v string) duplicate key(k) "
                            + "distributed by hash(k) buckets 1 properties('replication_num' = '1')", 0, 5);
                    exec(id, "drop table if exists " + db + ".k0_ddl", 0, 5);
                });
                break;
            case "dml":
                withSession(Map.of(), id -> {
                    exec(id, "create table if not exists " + db + ".k0_dml (k int) duplicate key(k) distributed by "
                            + "hash(k) buckets 1 properties('replication_num' = '1')", 0, 5);
                    exec(id, "insert into " + db + ".k0_dml values (1), (2)", 0, 5);
                    exec(id, "select count(*) from " + db + ".k0_dml", 0, 5);
                    line("NOTE single FE cluster: a DML forwarded to the leader is not covered here (record it as "
                            + "\"不涉及\" when the cluster has one FE)");
                });
                break;
            case "error":
                withSession(Map.of(), id -> {
                    exec(id, "select * from " + db + ".no_such_table", 0, 5);
                    exec(id, "selec 1", 0, 5);
                    exec(id, "select cast('abc' as int) + 1/0", 0, 5);
                });
                break;
            case "null":
                withSession(Map.of(), id -> exec(id, "select null as n, cast(null as int) as i, '' as e, "
                        + "cast(null as varchar) as s", 0, 5));
                break;
            case "types":
                withSession(Map.of(), id -> {
                    exec(id, "create table if not exists " + db + ".k0_types (id int, b boolean, l largeint, "
                            + "d decimal(38, 9), dt datetime, bin varbinary, j json, a array<int>, m map<int, string>) "
                            + "duplicate key(id) distributed by hash(id) buckets 1 "
                            + "properties('replication_num' = '1')", 0, 5);
                    exec(id, "truncate table " + db + ".k0_types", 0, 5);
                    exec(id, "insert into " + db + ".k0_types values (1, true, 170141183460469231731687303715884105727, "
                            + "12345678901234567890.123456789, '2026-11-21 12:34:56', x'00ff10', "
                            + "parse_json('{\"a\": [1, null], \"s\": \"x\"}'), [1, null, 3], map{1: 'a', 2: null}), "
                            + "(2, false, -170141183460469231731687303715884105728, -0.000000001, '0001-01-01 00:00:00', "
                            + "x'', parse_json('null'), [], map{}), (3, null, null, null, null, null, null, null, null)",
                            0, 5);
                    exec(id, "select * from " + db + ".k0_types order by id", 0, 10);
                    exec(id, "select cast(1 as tinyint), cast(1 as smallint), cast(1 as bigint), cast(1.5 as float), "
                            + "cast(1.5 as double), cast('2026-11-21' as date), cast(1 as decimal(10, 2)), "
                            + "cast('x' as char(3)), named_struct('a', 1, 'b', 'x')", 0, 5);
                });
                break;
            case "session":
                withSession(Map.of("query_timeout", "123"), id -> {
                    exec(id, "select @@query_timeout, database(), current_user()", 0, 5);
                    exec(id, "use " + db, 0, 5);
                    exec(id, "set query_mem_limit = 1073741824", 0, 5);
                    // K0a: current_catalog() does not exist in StarRocks, catalog() does
                    exec(id, "select @@query_mem_limit, database(), catalog()", 0, 5);
                });
                break;
            case "running":
                withSession(Map.of(), id -> {
                    exec(id, "show running queries", 0, 20);
                    exec(id, "show processlist", 0, 50);
                });
                break;
            case "audit":
                withSession(Map.of("enable_profile", "true"), id -> {
                    String q = UUID.randomUUID().toString();
                    line("QUERY_ID " + q + " (look it up in k0-samples/audit.jsonl: customQueryId, user, "
                            + "authorizedUser, profileAtAudit)");
                    exec(id, "select count(*) from " + db + ".k0_types", q, 0, 5);
                });
                break;
            case "big":
                withSession(Map.of(), id -> exec(id, "select generate_series, repeat('x', 64) from "
                        + "TABLE(generate_series(1, 200000))", UUID.randomUUID().toString(), 50, 3));
                break;
            case "denied":
                open(deniedUser, Map.of());
                break;
            case "baduser":
                open("od_x_a`@`h` with no revert; select 1; -- ", Map.of());
                break;
            case "badtoken":
                try (Client c = new Client("wrong-" + UUID.randomUUID())) {
                    try {
                        c.stub().openSession(OpenSessionRequest.newBuilder().setUser(user).setClientVersion(1).build());
                        line("UNEXPECTED: the wrong token was accepted");
                    } catch (StatusRuntimeException e) {
                        line("GRPC " + e.getStatus().getCode() + " " + e.getStatus().getDescription());
                    }
                }
                break;
            case "reserved":
                withSession(Map.of(), id -> exec(id, "set custom_query_id = 'x'", 0, 5));
                break;
            case "sr1-identity":
                withSession(Map.of(), id -> {
                    exec(id, "select current_user(), current_group(), catalog(), database()", 0, 5);
                    exec(id, "show processlist", 0, 20);
                });
                break;
            case "sr1-denied":
                closeUnexpected(open(deniedUser, Map.of()));
                break;
            case "sr1-ghost":
                closeUnexpected(open(ghostUser, Map.of()));
                break;
            case "sr1-cancel":
                withSession(Map.of(), id -> {
                    String q = UUID.randomUUID().toString();
                    Thread t = new Thread(() -> {
                        try {
                            exec(id, "select sleep(20)", q, 0, 5);
                        } catch (Exception e) {
                            line("DRIVER ERROR " + e);
                        }
                    });
                    t.start();
                    Thread.sleep(2000);
                    try (Client c = new Client(token())) {
                        line("CANCEL other id -> found=" + c.stub().cancel(com.onedata.runtime.v1.CancelRequest
                                .newBuilder().setSessionId(id).setQueryId("not-" + q).build()).getFound());
                        long t0 = System.currentTimeMillis();
                        line("CANCEL " + q + " -> found=" + c.stub().cancel(com.onedata.runtime.v1.CancelRequest
                                .newBuilder().setSessionId(id).setQueryId(q).build()).getFound());
                        t.join(30_000);
                        line("CANCEL_TO_END_MS " + (System.currentTimeMillis() - t0));
                    }
                    exec(id, "select 1 as after_cancel", 0, 5);
                });
                break;
            case "sr1-batch-limit":
                withSession(Map.of(), id -> {
                    batchRows = 1_000_000;
                    try {
                        exec(id, "select 1 as above_the_cap", 0, 5);
                    } finally {
                        batchRows = 1024;
                    }
                    exec(id, "select 1 as within_the_cap", 0, 5);
                });
                break;
            case "sr2-progress":
                withSession(Map.of("enable_profile", "true"), id -> {
                    String q = UUID.randomUUID().toString();
                    exec(id, "select count(*), sum(generate_series % 7) from TABLE(generate_series(1, 2000000000))",
                            q, 0, 5);
                    profile(id, q);
                    String q2 = UUID.randomUUID().toString();
                    exec(id, "select sleep(15)", q2, 0, 5);
                    profile(id, q2);
                });
                break;
            case "sr2c-first":
                // sr2c (audit-b12 10.9.5): one SUCCEEDED and one FAILED statement right after INSTALL PLUGIN
                withSession(Map.of(), id -> {
                    exec(id, "select 1 as sr2c_first", UUID.randomUUID().toString(), 0, 5);
                    exec(id, "select * from no_such_db_zz.no_such_table", UUID.randomUUID().toString(), 0, 5);
                });
                break;
            case "sr2-ends":
                withSession(Map.of("enable_profile", "true"), id -> {
                    exec(id, "select * from no_such_db_zz.no_such_table", UUID.randomUUID().toString(), 0, 5);
                    queryTimeoutS = 1;
                    try {
                        exec(id, "select sleep(5)", UUID.randomUUID().toString(), 0, 5);
                    } finally {
                        queryTimeoutS = 0;
                    }
                });
                break;
            case "sr2-secret":
                withSession(Map.of(), id -> {
                    exec(id, "select 'password=''K0secret''' as p from no_such_db_zz.t", UUID.randomUUID().toString(),
                            0, 5);
                    exec(id, "selec password='K0secret'", UUID.randomUUID().toString(), 0, 5);
                });
                break;
            case "busy":
                withSession(Map.of(), id -> {
                    Thread t = new Thread(() -> {
                        try {
                            exec(id, "select sleep(3)", 0, 5);
                        } catch (Exception e) {
                            line("DRIVER ERROR " + e);
                        }
                    });
                    t.start();
                    Thread.sleep(500);
                    exec(id, "select 2", 0, 5);
                    t.join();
                });
                break;
            case "k0b-identity":
                withSession(Map.of(), id -> {
                    exec(id, "select current_user(), current_group(), current_role()", 0, 5);
                    exec(id, "select 1 as a, 'x' as b", 0, 5);
                });
                break;
            case "k0b-denied":
                closeUnexpected(open(deniedUser, Map.of()));
                break;
            case "k0b-ghost":
                closeUnexpected(open(ghostUser, Map.of()));
                break;
            case "k0b-audit":
                withSession(Map.of("enable_profile", "true"), id -> {
                    String q1 = UUID.randomUUID().toString();
                    String q2 = UUID.randomUUID().toString();
                    line("QUERY_ID " + q1 + " " + q2 + " (look them up in k0-samples/audit.jsonl: customQueryId, user, "
                            + "authorizedUser, profileAtAudit)");
                    exec(id, "select current_user()", q1, 0, 5);
                    exec(id, "select count(*) from TABLE(generate_series(1, 3000000))", q2, 0, 5);
                });
                break;
            case "k0b-running":
                // session A runs a long statement; session B, same user, looks at it (the step script runs a root
                // statement at the same time, see audit-b12 K0b)
                withSession(Map.of(), a -> {
                    Thread t = new Thread(() -> {
                        try {
                            exec(a, "select sleep(10)", 0, 5);
                        } catch (Exception e) {
                            line("DRIVER ERROR " + e);
                        }
                    });
                    t.start();
                    Thread.sleep(2000);
                    withSession(Map.of(), b -> {
                        exec(b, "show running queries", 0, 20);
                        exec(b, "show processlist", 0, 50);
                    });
                    t.join();
                });
                break;
            case "k0b-open-latency": {
                // D1213: every OpenSession asks the directory about the service account; the plugin writes the
                // lookup time of each open to k0-samples/sessions.jsonl, the driver times the whole OpenSession
                int n = Integer.getInteger("od.k0.repeat", 20);
                List<Double> ms = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    long t0 = System.nanoTime();
                    String id = open(user, Map.of());
                    double d = (System.nanoTime() - t0) / 1_000_000.0;
                    if (id == null) {
                        line("STOP: open " + i + " failed");
                        break;
                    }
                    ms.add(d);
                    try (Client c = new Client(token())) {
                        c.stub().closeSession(CloseSessionRequest.newBuilder().setSessionId(id).build());
                    }
                }
                java.util.Collections.sort(ms);
                if (!ms.isEmpty()) {
                    line("OPEN_MS n=" + ms.size() + " p50=" + ms.get((ms.size() - 1) / 2) + " p95="
                            + ms.get((int) Math.ceil(ms.size() * 0.95) - 1) + " max=" + ms.get(ms.size() - 1)
                            + " all=" + ms);
                }
                break;
            }
            case "k0b-sa-absent":
                // the plugin is installed with od.exec.service_user naming an account the directory does not have
                closeUnexpected(open(user, Map.of()));
                break;
            case "k0b-restart-before": {
                String id = open(user, Map.of());
                if (id != null) {
                    exec(id, "select 1 as before_restart", 0, 5);
                    Files.writeString(Paths.get(System.getProperty("od.k0.out", "target/k0"), "restart-session.txt"),
                            id + "\n", StandardCharsets.UTF_8);
                    line("KEPT OPEN " + id + " (restart the FE, then run k0b-restart-after)");
                }
                break;
            }
            case "k0b-restart-after": {
                String id = Files.readString(Paths.get(System.getProperty("od.k0.out", "target/k0"),
                        "restart-session.txt"), StandardCharsets.UTF_8).trim();
                line("OLD SESSION " + id);
                exec(id, "select 1 as after_restart_old_session", 0, 5);
                withSession(Map.of(), n -> exec(n, "select 1 as after_restart_new_session", 0, 5));
                break;
            }
            default:
                line("unknown scenario " + s);
        }
    }

    // ---------------------------------------------------------------------------------------------- helpers

    private synchronized void line(String s) {
        out.println(s);
        out.flush();
        System.out.println(s);
    }

    interface SessionBody {
        void run(String sessionId) throws Exception;
    }

    private void withSession(Map<String, String> vars, SessionBody body) throws Exception {
        String id = open(user, vars);
        if (id == null) {
            return;
        }
        try (Client c = new Client(token())) {
            body.run(id);
            c.stub().closeSession(CloseSessionRequest.newBuilder().setSessionId(id).build());
            line("CLOSED " + id);
        }
    }

    /** A session that should have been refused: recorded, closed at once, nothing executed in it. */
    private void closeUnexpected(String id) throws Exception {
        if (id == null) {
            return;
        }
        line("UNEXPECTED: the session was opened; closing it without executing anything");
        try (Client c = new Client(token())) {
            c.stub().closeSession(CloseSessionRequest.newBuilder().setSessionId(id).build());
            line("CLOSED " + id);
        }
    }

    private String open(String u, Map<String, String> vars) throws Exception {
        try (Client c = new Client(token())) {
            OpenSessionRequest.Builder r = OpenSessionRequest.newBuilder().setUser(u).putAllSessionVars(vars)
                    .setDatabase(db).setKyuubiSessionId("k0-" + UUID.randomUUID()).setClientVersion(1);
            try {
                OpenSessionResponse resp = c.stub().openSession(r.build());
                line("OPEN user=" + u + " vars=" + vars + " -> " + resp.toString().replace('\n', ' '));
                return resp.getSessionId();
            } catch (StatusRuntimeException e) {
                line("OPEN user=" + u + " -> GRPC " + e.getStatus().getCode() + " " + e.getStatus().getDescription());
                return null;
            }
        }
    }

    /** GetProfile after the Terminal (K0b: the profile comes after the audit), at most 5 tries 1 s apart. */
    private void profile(String sessionId, String queryId) throws Exception {
        try (Client c = new Client(token())) {
            for (int i = 1; i <= 5; i++) {
                com.onedata.runtime.v1.ProfileSummary p = c.stub().getProfile(com.onedata.runtime.v1.GetProfileRequest
                        .newBuilder().setSessionId(sessionId).setQueryId(queryId).build());
                line("  PROFILE " + queryId + " try=" + i + " " + p.toString().replace('\n', ' '));
                if (p.getProfileAvailable()) {
                    return;
                }
                Thread.sleep(1000);
            }
        } catch (StatusRuntimeException e) {
            line("  PROFILE " + queryId + " GRPC " + e.getStatus().getCode() + " " + e.getStatus().getDescription());
        }
    }

    private void exec(String sessionId, String sql, long slowMs, int printRows) throws Exception {
        exec(sessionId, sql, UUID.randomUUID().toString(), slowMs, printRows);
    }

    /**
     * Runs one statement with manual flow control: one message requested at a time, {@code slowMs} of sleep before
     * each request for the first 200 messages (back pressure on the server).
     */
    private void exec(String sessionId, String sql, String queryId, long slowMs, int printRows) throws Exception {
        line("EXEC " + queryId + " " + sql);
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> failure = new AtomicReference<>();
        Map<String, Long> counts = new LinkedHashMap<>();
        List<String> rows = new ArrayList<>();
        long t0 = System.currentTimeMillis();
        try (Client c = new Client(token())) {
            ExecuteRequest.Builder rb = ExecuteRequest.newBuilder().setSessionId(sessionId).setSql(sql)
                    .setQueryId(queryId).setMaxBatchRows(batchRows).setMaxBatchBytes(1 << 20);
            if (queryTimeoutS > 0) {
                rb.setQueryTimeoutS(queryTimeoutS);
            }
            ExecuteRequest req = rb.build();
            c.async().execute(req, new ClientResponseObserver<ExecuteRequest, ExecuteEvent>() {
                private ClientCallStreamObserver<ExecuteRequest> call;
                private long received;

                @Override
                public void beforeStart(ClientCallStreamObserver<ExecuteRequest> requestStream) {
                    call = requestStream;
                    requestStream.disableAutoRequestWithInitial(1);
                }

                @Override
                public void onNext(ExecuteEvent e) {
                    counts.merge(e.getBodyCase().name(), 1L, Long::sum);
                    switch (e.getBodyCase()) {
                        case REGISTERED:
                            line("  REGISTERED seq=" + e.getSeq() + " " + e.getRegistered().toString().replace('\n', ' '));
                            break;
                        case RESULT_META:
                            for (Column col : e.getResultMeta().getColumnsList()) {
                                line("  COLUMN " + col.getName() + " mysql_type=" + col.getMysqlType() + " type_name="
                                        + col.getTypeName() + " precision=" + col.getPrecision() + " scale="
                                        + col.getScale() + " nullable=" + col.getNullable() + " flags=0x"
                                        + Integer.toHexString(col.getFlags()));
                            }
                            break;
                        case ROW_BATCH:
                            for (Row r : e.getRowBatch().getRowsList()) {
                                if (rows.size() < printRows) {
                                    rows.add(render(r));
                                }
                            }
                            counts.merge("ROWS", (long) e.getRowBatch().getRowsCount(), Long::sum);
                            break;
                        case PROGRESS:
                            line("  PROGRESS seq=" + e.getSeq() + " " + e.getProgress().toString().replace('\n', ' '));
                            break;
                        case TERMINAL:
                            Terminal t = e.getTerminal();
                            line("  TERMINAL seq=" + e.getSeq() + " " + t.toString().replace('\n', ' '));
                            break;
                        default:
                            break;
                    }
                    received++;
                    if (slowMs > 0 && received < 200) {
                        try {
                            Thread.sleep(slowMs);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    call.request(1);
                }

                @Override
                public void onError(Throwable t) {
                    failure.set(t instanceof StatusRuntimeException
                            ? "GRPC " + ((StatusRuntimeException) t).getStatus().getCode() + " "
                                    + ((StatusRuntimeException) t).getStatus().getDescription() : t.toString());
                    done.countDown();
                }

                @Override
                public void onCompleted() {
                    done.countDown();
                }
            });
            if (!done.await(10, TimeUnit.MINUTES)) {
                line("  TIMEOUT waiting for the stream");
            }
        }
        for (String r : rows) {
            line("  ROW " + r);
        }
        if (failure.get() != null) {
            line("  STREAM ERROR " + failure.get());
        }
        line("  COUNTS " + counts + " elapsedMs=" + (System.currentTimeMillis() - t0));
    }

    private static String render(Row r) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < r.getCellsCount(); i++) {
            if (i > 0) {
                sb.append(" | ");
            }
            if (r.getCells(i).getVCase() == com.onedata.runtime.v1.Cell.VCase.IS_NULL) {
                sb.append("NULL");
            } else {
                byte[] b = r.getCells(i).getText().toByteArray();
                sb.append('"').append(new String(b, StandardCharsets.UTF_8).replace("\n", "\\n")).append("\" hex=")
                        .append(HexFormat.of().formatHex(b));
            }
        }
        return sb.toString();
    }

    private static String token() throws IOException {
        List<String> tokens = Tokens.parse(new String(Files.readAllBytes(
                Paths.get(System.getProperty("od.k0.token_file", "target/k0-token"))), StandardCharsets.UTF_8));
        if (tokens.isEmpty()) {
            throw new IOException("the token file has no token");
        }
        return tokens.get(0);
    }

    /** A channel with the bearer token. */
    private final class Client implements AutoCloseable {
        private final ManagedChannel channel;
        private final ClientInterceptor auth;

        Client(String token) {
            channel = NettyChannelBuilder.forTarget(target).usePlaintext().maxInboundMessageSize(64 << 20).build();
            Metadata h = new Metadata();
            h.put(Metadata.Key.of(Tokens.HEADER, Metadata.ASCII_STRING_MARSHALLER), Tokens.SCHEME + token);
            auth = MetadataUtils.newAttachHeadersInterceptor(h);
        }

        OdExecGrpc.OdExecBlockingStub stub() {
            return OdExecGrpc.newBlockingStub(channel).withInterceptors(auth).withDeadlineAfter(5, TimeUnit.MINUTES);
        }

        OdExecGrpc.OdExecStub async() {
            return OdExecGrpc.newStub(channel).withInterceptors(auth);
        }

        @Override
        public void close() throws InterruptedException {
            channel.shutdown().awaitTermination(10, TimeUnit.SECONDS);
        }
    }
}
