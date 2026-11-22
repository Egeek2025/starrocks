// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * The configuration of the plugin (od-runtime-collector.conf, Java properties). Parsing collects every problem and
 * reports them together in one {@link CollectorConfigException}: a missing required key, a value that is not a number,
 * a boolean or a path, a number out of its range, an unknown key under {@code od.} (the removed K0 keys under
 * {@code od.k0.} with their own message), TLS switched on (reserved, D1200).
 * Values are trimmed; an empty value of an optional key means its default.
 *
 * <p>The keys and their defaults are not part of C1/C2; the deployment contract (C4) names the values it sets.
 */
public final class CollectorConfig {
    public static final String PORT = "od.exec.port";
    public static final String BIND_HOST = "od.exec.bind_host";
    public static final String TOKEN_FILE = "od.exec.token_file";
    public static final String SERVICE_USER = "od.exec.service_user";
    public static final String TLS_ENABLED = "od.exec.tls.enabled";
    public static final String MAX_SESSIONS = "od.exec.max_sessions";
    public static final String MAX_RUNNING_STATEMENTS = "od.exec.max_running_statements";
    public static final String IDLE_TIMEOUT_MS = "od.exec.idle_timeout_ms";
    public static final String MAX_BATCH_ROWS = "od.exec.max_batch_rows";
    public static final String MAX_BATCH_BYTES = "od.exec.max_batch_bytes";
    public static final String PROGRESS_INTERVAL_MS = "od.exec.progress_interval_ms";
    /** gRPC server keepalive policy (D1216): the shortest client ping interval allowed, in seconds. */
    public static final String PERMIT_KEEPALIVE_S = "od.exec.permit_keepalive_s";
    /** gRPC server keepalive policy (D1216): whether a client may ping while it has no call open. */
    public static final String PERMIT_KEEPALIVE_WITHOUT_CALLS = "od.exec.permit_keepalive_without_calls";
    public static final String CLUSTER_ID = "od.cluster_id";
    public static final String KAFKA_BOOTSTRAP_SERVERS = "od.kafka.bootstrap_servers";
    public static final String KAFKA_TOPIC = "od.kafka.topic";
    public static final String KAFKA_SNAPSHOT_INTERVAL_MS = "od.kafka.snapshot_interval_ms";
    /**
     * The K0 probe keys (od.k0.probe.enabled, .samples and the service-account switch) are gone in SR1 (batch12
     * section 7 item 1): any key under this prefix is refused with its own message, so a K0 configuration cannot be installed
     * by mistake and the service-account bypass of K0a has no way back in.
     */
    static final String REMOVED_K0_PREFIX = "od.k0.";

    /** Every key the plugin reads; another key under {@code od.} is a misspelling. */
    static final Set<String> KNOWN_KEYS = Collections.unmodifiableSet(new TreeSet<>(List.of(PORT, BIND_HOST,
            TOKEN_FILE, SERVICE_USER, TLS_ENABLED, MAX_SESSIONS, MAX_RUNNING_STATEMENTS, IDLE_TIMEOUT_MS,
            MAX_BATCH_ROWS, MAX_BATCH_BYTES, PROGRESS_INTERVAL_MS, PERMIT_KEEPALIVE_S, PERMIT_KEEPALIVE_WITHOUT_CALLS,
            CLUSTER_ID, KAFKA_BOOTSTRAP_SERVERS, KAFKA_TOPIC,
            KAFKA_SNAPSHOT_INTERVAL_MS)));

    private static final Pattern CLUSTER_ID_RULE = Pattern.compile("[A-Za-z0-9_.-]{1,64}");

    private final int port;
    private final String bindHost;
    private final Path tokenFile;
    private final String serviceUser;
    private final int maxSessions;
    private final int maxRunningStatements;
    private final long idleTimeoutMs;
    private final int maxBatchRows;
    private final long maxBatchBytes;
    private final long progressIntervalMs;
    private final long permitKeepAliveS;
    private final boolean permitKeepAliveWithoutCalls;
    private final String clusterId;
    private final String kafkaBootstrapServers;
    private final String kafkaTopic;
    private final long kafkaSnapshotIntervalMs;

    private CollectorConfig(Reader r) {
        port = (int) r.integer(PORT, null, 1, 65535);
        bindHost = r.text(BIND_HOST, "0.0.0.0");
        tokenFile = r.absolutePath(TOKEN_FILE);
        serviceUser = r.user(SERVICE_USER);
        r.tlsReserved(TLS_ENABLED);
        maxSessions = (int) r.integer(MAX_SESSIONS, 64L, 1, 10_000);
        maxRunningStatements = (int) r.integer(MAX_RUNNING_STATEMENTS, 16L, 1, 10_000);
        // a little longer than the Kyuubi session idle timeout (PT6H), D1202
        idleTimeoutMs = r.integer(IDLE_TIMEOUT_MS, 22_200_000L, 60_000, 7L * 24 * 3600 * 1000);
        maxBatchRows = (int) r.integer(MAX_BATCH_ROWS, 1024L, 1, 1_000_000);
        maxBatchBytes = r.integer(MAX_BATCH_BYTES, 1_048_576L, 1024, 64L * 1024 * 1024);
        progressIntervalMs = r.integer(PROGRESS_INTERVAL_MS, 2000L, 100, 60_000);
        // grpc-java's defaults are 5 min and false: a client that pings more often, or with no call open, gets
        // GOAWAY too_many_pings; the Kyuubi engine pings every 6 min (D1216)
        permitKeepAliveS = r.integer(PERMIT_KEEPALIVE_S, 60L, 1, 3600);
        permitKeepAliveWithoutCalls = r.bool(PERMIT_KEEPALIVE_WITHOUT_CALLS, true);
        clusterId = r.clusterId(CLUSTER_ID);
        kafkaBootstrapServers = r.text(KAFKA_BOOTSTRAP_SERVERS, "");
        kafkaTopic = r.text(KAFKA_TOPIC, "etlmeta_runtime_events");
        kafkaSnapshotIntervalMs = r.integer(KAFKA_SNAPSHOT_INTERVAL_MS, 10_000L, 1000, 600_000);
        r.unknownKeys();
        r.throwIfAny();
    }

    /** Parses the key/value pairs of the configuration file; throws with every problem found. */
    public static CollectorConfig parse(Map<String, String> values) {
        return new CollectorConfig(new Reader(values));
    }

    public static CollectorConfig load(Path file) throws IOException {
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            props.load(in);
        }
        Map<String, String> values = new HashMap<>();
        for (String key : props.stringPropertyNames()) {
            values.put(key, props.getProperty(key));
        }
        try {
            return parse(values);
        } catch (CollectorConfigException e) {
            throw new CollectorConfigException(file + ": " + e.getMessage());
        }
    }

    public int port() {
        return port;
    }

    public String bindHost() {
        return bindHost;
    }

    public Path tokenFile() {
        return tokenFile;
    }

    public String serviceUser() {
        return serviceUser;
    }

    public int maxSessions() {
        return maxSessions;
    }

    public int maxRunningStatements() {
        return maxRunningStatements;
    }

    public long idleTimeoutMs() {
        return idleTimeoutMs;
    }

    public int maxBatchRows() {
        return maxBatchRows;
    }

    public long maxBatchBytes() {
        return maxBatchBytes;
    }

    public long progressIntervalMs() {
        return progressIntervalMs;
    }

    public long permitKeepAliveS() {
        return permitKeepAliveS;
    }

    public boolean permitKeepAliveWithoutCalls() {
        return permitKeepAliveWithoutCalls;
    }

    public String clusterId() {
        return clusterId;
    }

    public boolean kafkaEnabled() {
        return !kafkaBootstrapServers.isEmpty();
    }

    public String kafkaBootstrapServers() {
        return kafkaBootstrapServers;
    }

    public String kafkaTopic() {
        return kafkaTopic;
    }

    public long kafkaSnapshotIntervalMs() {
        return kafkaSnapshotIntervalMs;
    }

    /** For the startup log and SHOW PLUGINS: the configuration without secrets (the token file is a path only). */
    public Map<String, String> summary() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(PORT, String.valueOf(port));
        m.put(BIND_HOST, bindHost);
        m.put(TOKEN_FILE, tokenFile.toString());
        m.put(SERVICE_USER, serviceUser);
        m.put(MAX_SESSIONS, String.valueOf(maxSessions));
        m.put(MAX_RUNNING_STATEMENTS, String.valueOf(maxRunningStatements));
        m.put(CLUSTER_ID, clusterId);
        m.put(KAFKA_BOOTSTRAP_SERVERS, kafkaBootstrapServers.isEmpty() ? "(disabled)" : kafkaBootstrapServers);
        m.put(KAFKA_TOPIC, kafkaTopic);
        return m;
    }

    /** One problem or more of a configuration; the message lists them all, one per line. */
    public static final class CollectorConfigException extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        CollectorConfigException(String message) {
            super(message);
        }
    }

    /** Reads the values and records the problems; the constructor throws once at the end. */
    private static final class Reader {
        private final Map<String, String> values;
        private final List<String> errors = new ArrayList<>();

        Reader(Map<String, String> values) {
            this.values = values == null ? Map.of() : values;
        }

        private String raw(String key) {
            String v = values.get(key);
            return v == null ? null : v.trim();
        }

        /** The value of a required key, or null after recording that it is missing. */
        private String required(String key) {
            String v = raw(key);
            if (v == null || v.isEmpty()) {
                errors.add(key + " is required");
                return null;
            }
            return v;
        }

        String text(String key, String def) {
            String v = raw(key);
            return v == null || v.isEmpty() ? def : v;
        }

        /** A decimal integer in [min, max]; {@code def == null} makes the key required. */
        long integer(String key, Long def, long min, long max) {
            String v = def == null ? required(key) : raw(key);
            if (v == null || v.isEmpty()) {
                return def == null ? 0 : def;
            }
            long n;
            try {
                n = Long.parseLong(v);
            } catch (NumberFormatException e) {
                errors.add(key + " is not an integer: " + v);
                return def == null ? 0 : def;
            }
            if (n < min || n > max) {
                errors.add(key + " must be between " + min + " and " + max + ": " + v);
            }
            return n;
        }

        Path absolutePath(String key) {
            String v = required(key);
            if (v == null) {
                return null;
            }
            Path p = Paths.get(v);
            if (!p.isAbsolute()) {
                errors.add(key + " must be an absolute path: " + v);
            }
            return p;
        }

        String user(String key) {
            String v = required(key);
            if (v != null && !UserNames.isValid(v)) {
                errors.add(key + " is not a valid user name (letters, digits and _ . - only, 1 to 128 characters, "
                        + "not starting with . or -)");
            }
            return v;
        }

        String clusterId(String key) {
            String v = required(key);
            if (v != null && !CLUSTER_ID_RULE.matcher(v).matches()) {
                errors.add(key + " must be 1 to 64 letters, digits or _ . -: " + v);
            }
            return v;
        }

        /** true or false (any case); empty means the default. */
        boolean bool(String key, boolean def) {
            String v = raw(key);
            if (v == null || v.isEmpty()) {
                return def;
            }
            switch (v.toLowerCase(Locale.ROOT)) {
                case "true":
                    return true;
                case "false":
                    return false;
                default:
                    errors.add(key + " must be true or false: " + v);
                    return def;
            }
        }

        /** D1200: the switch is part of the configuration already, but phase 1 has no TLS. */
        void tlsReserved(String key) {
            String v = raw(key);
            if (v == null || v.isEmpty()) {
                return;
            }
            String b = v.toLowerCase(Locale.ROOT);
            if ("true".equals(b)) {
                errors.add(key + "=true is not supported yet: TLS is reserved for the production rollout (D1200)");
            } else if (!"false".equals(b)) {
                errors.add(key + " must be true or false: " + v);
            }
        }

        void unknownKeys() {
            for (String key : new TreeSet<>(values.keySet())) {
                if (key.startsWith(REMOVED_K0_PREFIX)) {
                    errors.add(key + " is a K0 probe key: removed in SR1, the od execution entry has no K0 switches");
                } else if (key.startsWith("od.") && !KNOWN_KEYS.contains(key)) {
                    errors.add("unknown key " + key);
                }
            }
        }

        void throwIfAny() {
            if (!errors.isEmpty()) {
                throw new CollectorConfigException("invalid od-runtime-collector configuration:\n  "
                        + String.join("\n  ", errors));
            }
        }
    }
}
