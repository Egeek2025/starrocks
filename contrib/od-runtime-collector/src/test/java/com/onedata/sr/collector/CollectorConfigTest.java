// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import com.onedata.sr.collector.CollectorConfig.CollectorConfigException;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

/**
 * The configuration of the plugin. Revert items (plan-audit/toggle-fixes-k.py): K1 the required keys
 * ({@link #testMissingRequiredKeysAreAllReported}), K2 the ranges ({@link #testValuesOutOfRange}), K3 the unknown keys
 * ({@link #testUnknownKeyUnderOdIsAnError}), K4 the reserved TLS switch ({@link #testTlsIsReserved}), K18 the removed
 * K0 keys ({@link #testTheK0KeysAreRefused}).
 */
public class CollectorConfigTest {

    /** The smallest valid configuration: the required keys only. */
    private static Map<String, String> minimal() {
        Map<String, String> m = new HashMap<>();
        m.put(CollectorConfig.PORT, "9070");
        m.put(CollectorConfig.TOKEN_FILE, "/opt/starrocks/fe/conf/od-exec.token");
        m.put(CollectorConfig.SERVICE_USER, "onedata-sr");
        m.put(CollectorConfig.CLUSTER_ID, "onedata-dev");
        return m;
    }

    private static Map<String, String> with(String key, String value) {
        Map<String, String> m = minimal();
        m.put(key, value);
        return m;
    }

    private static String rejected(Map<String, String> values) {
        return Assertions.assertThrows(CollectorConfigException.class, () -> CollectorConfig.parse(values),
                String.valueOf(values)).getMessage();
    }

    private static void assertRejected(Map<String, String> values, String expected) {
        String message = rejected(values);
        Assertions.assertTrue(message.contains(expected), message);
    }

    @Test
    public void testDefaults() {
        CollectorConfig c = CollectorConfig.parse(minimal());
        Assertions.assertEquals(9070, c.port());
        Assertions.assertEquals("0.0.0.0", c.bindHost());
        Assertions.assertEquals(Paths.get("/opt/starrocks/fe/conf/od-exec.token"), c.tokenFile());
        Assertions.assertEquals("onedata-sr", c.serviceUser());
        Assertions.assertEquals(64, c.maxSessions());
        Assertions.assertEquals(16, c.maxRunningStatements());
        Assertions.assertEquals(22_200_000L, c.idleTimeoutMs());
        Assertions.assertEquals(1024, c.maxBatchRows());            // D1204
        Assertions.assertEquals(1_048_576L, c.maxBatchBytes());     // D1204
        Assertions.assertEquals(2000L, c.progressIntervalMs());     // D1180
        Assertions.assertEquals(60L, c.permitKeepAliveS());         // D1216
        Assertions.assertTrue(c.permitKeepAliveWithoutCalls());     // D1216
        Assertions.assertEquals("onedata-dev", c.clusterId());
        Assertions.assertFalse(c.kafkaEnabled());
        Assertions.assertEquals("etlmeta_runtime_events", c.kafkaTopic());   // D1181
        Assertions.assertEquals(10_000L, c.kafkaSnapshotIntervalMs());       // C2: 10 s
    }

    @Test
    public void testTheKeepAlivePolicy() {
        // K50 (D1216): the keys and their values reach the server builder (OdExecServer.start)
        Map<String, String> m = minimal();
        m.put(CollectorConfig.PERMIT_KEEPALIVE_S, "30");
        m.put(CollectorConfig.PERMIT_KEEPALIVE_WITHOUT_CALLS, "FALSE");
        CollectorConfig c = CollectorConfig.parse(m);
        Assertions.assertEquals(30L, c.permitKeepAliveS());
        Assertions.assertFalse(c.permitKeepAliveWithoutCalls());
        assertRejected(with(CollectorConfig.PERMIT_KEEPALIVE_WITHOUT_CALLS, "yes"),
                CollectorConfig.PERMIT_KEEPALIVE_WITHOUT_CALLS + " must be true or false");
        assertRejected(with(CollectorConfig.PERMIT_KEEPALIVE_S, "0"), CollectorConfig.PERMIT_KEEPALIVE_S + " must be");
    }

    @Test
    public void testValuesAreTrimmedAndEmptyOptionalMeansDefault() {
        Map<String, String> m = minimal();
        m.put(CollectorConfig.PORT, " 9071 ");
        m.put(CollectorConfig.MAX_SESSIONS, "");
        m.put(CollectorConfig.KAFKA_BOOTSTRAP_SERVERS, " kafka:9092 ");
        m.put(CollectorConfig.TLS_ENABLED, "FALSE");
        CollectorConfig c = CollectorConfig.parse(m);
        Assertions.assertEquals(9071, c.port());
        Assertions.assertEquals(64, c.maxSessions());
        Assertions.assertTrue(c.kafkaEnabled());
        Assertions.assertEquals("kafka:9092", c.kafkaBootstrapServers());
    }

    @Test
    public void testMissingRequiredKeysAreAllReported() {
        String message = rejected(new HashMap<>());
        for (String key : new String[] {CollectorConfig.PORT, CollectorConfig.TOKEN_FILE, CollectorConfig.SERVICE_USER,
                CollectorConfig.CLUSTER_ID}) {
            Assertions.assertTrue(message.contains(key + " is required"), message);
        }
        // an empty value is missing as well
        assertRejected(with(CollectorConfig.SERVICE_USER, "  "), CollectorConfig.SERVICE_USER + " is required");
        assertRejected(with(CollectorConfig.PORT, ""), CollectorConfig.PORT + " is required");
    }

    @Test
    public void testValuesOutOfRange() {
        assertRejected(with(CollectorConfig.PORT, "0"), CollectorConfig.PORT + " must be between 1 and 65535");
        assertRejected(with(CollectorConfig.PORT, "65536"), CollectorConfig.PORT + " must be between 1 and 65535");
        assertRejected(with(CollectorConfig.MAX_SESSIONS, "0"), CollectorConfig.MAX_SESSIONS + " must be between");
        assertRejected(with(CollectorConfig.MAX_BATCH_BYTES, "1023"), CollectorConfig.MAX_BATCH_BYTES + " must be");
        assertRejected(with(CollectorConfig.IDLE_TIMEOUT_MS, "59999"), CollectorConfig.IDLE_TIMEOUT_MS + " must be");
        assertRejected(with(CollectorConfig.PROGRESS_INTERVAL_MS, "60001"),
                CollectorConfig.PROGRESS_INTERVAL_MS + " must be");
        // the bounds themselves are accepted
        Assertions.assertEquals(1, CollectorConfig.parse(with(CollectorConfig.PORT, "1")).port());
        Assertions.assertEquals(65535, CollectorConfig.parse(with(CollectorConfig.PORT, "65535")).port());
    }

    @Test
    public void testValuesOfTheWrongForm() {
        assertRejected(with(CollectorConfig.PORT, "abc"), CollectorConfig.PORT + " is not an integer: abc");
        assertRejected(with(CollectorConfig.PORT, "90 70"), CollectorConfig.PORT + " is not an integer");
        assertRejected(with(CollectorConfig.MAX_BATCH_ROWS, "1e3"), CollectorConfig.MAX_BATCH_ROWS + " is not an");
        assertRejected(with(CollectorConfig.TOKEN_FILE, "conf/od-exec.token"),
                CollectorConfig.TOKEN_FILE + " must be an absolute path");
        assertRejected(with(CollectorConfig.SERVICE_USER, "onedata sr"),
                CollectorConfig.SERVICE_USER + " is not a valid user name");
        assertRejected(with(CollectorConfig.SERVICE_USER, "a`b"), CollectorConfig.SERVICE_USER + " is not a valid");
        assertRejected(with(CollectorConfig.CLUSTER_ID, "dev cluster"), CollectorConfig.CLUSTER_ID + " must be 1 to 64");
        assertRejected(with(CollectorConfig.TLS_ENABLED, "yes"), CollectorConfig.TLS_ENABLED + " must be true or false");
    }

    @Test
    public void testAllProblemsAreReportedTogether() {
        Map<String, String> m = with(CollectorConfig.PORT, "0");
        m.put(CollectorConfig.MAX_SESSIONS, "abc");
        m.put(CollectorConfig.CLUSTER_ID, "a b");
        String message = rejected(m);
        Assertions.assertTrue(message.contains(CollectorConfig.PORT), message);
        Assertions.assertTrue(message.contains(CollectorConfig.MAX_SESSIONS), message);
        Assertions.assertTrue(message.contains(CollectorConfig.CLUSTER_ID), message);
    }

    @Test
    public void testUnknownKeyUnderOdIsAnError() {
        assertRejected(with("od.exec.prot", "9070"), "unknown key od.exec.prot");
        assertRejected(with("od.kafka.topics", "x"), "unknown key od.kafka.topics");
        // keys outside od. are not the plugin's
        Assertions.assertEquals(9070, CollectorConfig.parse(with("log.level", "debug")).port());
    }

    @Test
    public void testTlsIsReserved() {
        assertRejected(with(CollectorConfig.TLS_ENABLED, "true"), CollectorConfig.TLS_ENABLED + "=true is not supported");
        assertRejected(with(CollectorConfig.TLS_ENABLED, "TRUE"), "is not supported yet");
        Assertions.assertEquals(9070, CollectorConfig.parse(with(CollectorConfig.TLS_ENABLED, "false")).port());
    }

    @Test
    public void testTheK0KeysAreRefused() {
        // SR1 item 1 (K18): the K0 probe switches, the service-account bypass of K0a among them, cannot be configured
        for (String key : new String[] {"od.k0.probe.enabled", "od.k0.probe.samples",
                "od.k0.probe.run_as_service_user_for", "od.k0.anything"}) {
            assertRejected(with(key, "true"), key + " is a K0 probe key: removed in SR1");
        }
        // the K0a and K0b configurations of the batch 12 plan, as they were installed, cannot be loaded any more
        Map<String, String> k0a = minimal();
        k0a.put("od.k0.probe.enabled", "true");
        k0a.put("od.k0.probe.samples", "true");
        k0a.put("od.k0.probe.run_as_service_user_for", "k0_user");
        String message = rejected(k0a);
        Assertions.assertTrue(message.contains("od.k0.probe.run_as_service_user_for is a K0 probe key"), message);
    }

    @Test
    public void testTheShippedConfigurationIsValid() throws IOException {
        // the file in the zip: the development defaults must load, or INSTALL PLUGIN fails
        CollectorConfig c = CollectorConfig.load(Paths.get(System.getProperty("od.plugin.dir", "src/main/plugin"),
                OdRuntimeCollectorPlugin.CONF_FILE));
        Assertions.assertEquals(9070, c.port());
        Assertions.assertEquals("onedata-sr", c.serviceUser());
        Assertions.assertFalse(c.kafkaEnabled());
        Assertions.assertEquals(64, c.maxSessions());
        Assertions.assertEquals(22_200_000L, c.idleTimeoutMs());
    }

    @Test
    public void testLoadNamesTheFile(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("bad.conf");
        Files.write(file, "od.exec.port=x\n".getBytes(StandardCharsets.UTF_8));
        CollectorConfigException e = Assertions.assertThrows(CollectorConfigException.class,
                () -> CollectorConfig.load(file));
        Assertions.assertTrue(e.getMessage().startsWith(file.toString()), e.getMessage());
    }

    @Test
    public void testSummaryHasNoSecret() {
        Map<String, String> summary = CollectorConfig.parse(minimal()).summary();
        // only the path of the token file, never its content (the plugin does not even read it in 12.0)
        Assertions.assertEquals("/opt/starrocks/fe/conf/od-exec.token", summary.get(CollectorConfig.TOKEN_FILE));
        Assertions.assertEquals("(disabled)", summary.get(CollectorConfig.KAFKA_BOOTSTRAP_SERVERS));
    }

    @Test
    public void testTheConfigFileOfTheEnvironmentWins() {
        Assertions.assertEquals(Paths.get("/etc/od/collector.conf"),
                OdRuntimeCollectorPlugin.configFile(" /etc/od/collector.conf ", "/opt/fe/plugins/od_runtime_collector"));
        Assertions.assertEquals(Paths.get("/opt/fe/plugins/od_runtime_collector", OdRuntimeCollectorPlugin.CONF_FILE),
                OdRuntimeCollectorPlugin.configFile("", "/opt/fe/plugins/od_runtime_collector"));
        Assertions.assertEquals(Paths.get("/opt/fe/plugins/od_runtime_collector", OdRuntimeCollectorPlugin.CONF_FILE),
                OdRuntimeCollectorPlugin.configFile(null, "/opt/fe/plugins/od_runtime_collector"));
    }
}
