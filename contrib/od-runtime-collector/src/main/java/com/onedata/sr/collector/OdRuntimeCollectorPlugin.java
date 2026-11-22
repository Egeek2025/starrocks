// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import com.starrocks.plugin.AuditEvent;
import com.starrocks.plugin.AuditPlugin;
import com.starrocks.plugin.Plugin;
import com.starrocks.plugin.PluginContext;
import com.starrocks.plugin.PluginException;
import com.starrocks.plugin.PluginInfo;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The runtime collector FE plugin. {@link #init} loads and checks the configuration and starts the od execution
 * entry (C1, {@link OdExecServer}) on od.exec.port; {@link #close} stops it and closes its sessions (SR1). SR2: the
 * plugin takes the AFTER_QUERY events ({@link #eventFilter}) and hands them to the {@link RuntimeCollector}, which
 * sends the C2 runtime events to Kafka when od.kafka.bootstrap_servers is set (QUERY_TERMINAL for od and direct
 * queries, PROGRESS_SNAPSHOT for od statements). {@link #exec} runs on the FE's single audit thread and never
 * blocks: it copies the event's fields and returns.
 *
 * <p>The K0 probe switches (od.k0.*) are gone: the entry always impersonates with EXECUTE AS EXTERNAL USER, and a
 * configuration that still names an od.k0.* key is refused (SR1 item 1).
 *
 * <p>The configuration is the file named by the environment variable {@value #CONF_ENV} of the FE process when it is
 * set, else {@value #CONF_FILE} in the plugin directory (the zip ships the development defaults there). An invalid
 * configuration fails the INSTALL PLUGIN with the list of problems.
 */
public class OdRuntimeCollectorPlugin extends Plugin implements AuditPlugin {
    public static final String CONF_ENV = "OD_RUNTIME_COLLECTOR_CONF";
    public static final String CONF_FILE = "od-runtime-collector.conf";

    private static final Logger LOG = LogManager.getLogger(OdRuntimeCollectorPlugin.class);

    private volatile CollectorConfig config;
    private volatile Path configFile;
    private volatile OdExecServer server;
    private volatile RuntimeCollector collector;
    private volatile EventSender sender;
    private volatile ScheduledExecutorService eventTimer;

    @Override
    public void init(PluginInfo info, PluginContext ctx) throws PluginException {
        // idempotent (Plugin.init): a second init reloads the same file
        Path file = configFile(System.getenv(CONF_ENV), ctx.getPluginPath());
        try {
            config = CollectorConfig.load(file);
        } catch (IOException | IllegalArgumentException e) {
            throw new PluginException("od-runtime-collector cannot load " + file + ": " + e.getMessage(), e);
        }
        configFile = file;
        if (server == null) {
            startEntry();
        }
        LOG.info("od-runtime-collector {} started: protocol version {}, proto sha256 {}, configuration {} {}",
                info == null ? "" : info.getVersion(), OdExecProtocol.VERSION, OdExecProtocol.PROTO_SHA256, file,
                config.summary());
    }

    private void startEntry() throws PluginException {
        try {
            String feHost = FeInternals.feHost();
            EventSender out = null;
            if (config.kafkaEnabled()) {
                out = new EventSender(new KafkaTransport(config, feHost), EventSender.CAPACITY);
                out.start();
            }
            ScheduledExecutorService t = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread th = new Thread(r, "od-collector-events");
                th.setDaemon(true);
                return th;
            });
            RuntimeCollector c = new RuntimeCollector(config, feHost, FeInternals.BACKEND, out, t,
                    System::currentTimeMillis);
            // R2-2: the counters in fe.log once a minute when they changed (SHOW PLUGINS does not show status())
            t.scheduleAtFixedRate(c::logCountersIfChanged, 60, 60, TimeUnit.SECONDS);
            sender = out;
            eventTimer = t;
            collector = c;
            OdExecServer s = new OdExecServer(config, c);
            s.start();
            server = s;
        } catch (IOException | RuntimeException e) {
            stopEvents();
            throw new PluginException("od-runtime-collector cannot start the od execution entry on "
                    + config.bindHost() + ":" + config.port() + ": " + e.getMessage(), e);
        }
    }

    /** The environment variable wins; else the file in the plugin directory. */
    static Path configFile(String fromEnv, String pluginPath) {
        if (fromEnv != null && !fromEnv.trim().isEmpty()) {
            return Paths.get(fromEnv.trim());
        }
        return Paths.get(pluginPath, CONF_FILE);
    }

    @Override
    public void close() throws IOException {
        OdExecServer s = server;
        if (s != null) {
            s.stop();
            server = null;
        }
        stopEvents();
        LOG.info("od-runtime-collector stopped");
    }

    /** Stops the collector: what waits for a profile is not sent; the queue is not drained (best effort, C2). */
    private void stopEvents() {
        collector = null;
        ScheduledExecutorService t = eventTimer;
        if (t != null) {
            t.shutdownNow();
            eventTimer = null;
        }
        EventSender out = sender;
        if (out != null) {
            out.close();
            sender = null;
        }
    }

    /** SR2: the AFTER_QUERY events, for QUERY_TERMINAL (C2); BEFORE_QUERY is not needed (D1195). */
    @Override
    public boolean eventFilter(AuditEvent.EventType type) {
        return type == AuditEvent.EventType.AFTER_QUERY;
    }

    @Override
    public void exec(AuditEvent event) {
        RuntimeCollector c = collector;
        if (c == null || event == null || event.type != AuditEvent.EventType.AFTER_QUERY) {
            return;
        }
        try {
            c.afterQuery(FeInternals.auditFacts(event, System.currentTimeMillis()));
        } catch (RuntimeException e) {
            LOG.warn("od-runtime-collector skipped an audit event: {}", e.toString());
        }
    }

    @Override
    public Map<String, String> status() {
        Map<String, String> status = new LinkedHashMap<>();
        status.put("protocol_version", String.valueOf(OdExecProtocol.VERSION));
        status.put("proto_sha256", OdExecProtocol.PROTO_SHA256);
        status.put("config_file", String.valueOf(configFile));
        OdExecServer s = server;
        status.put("od_exec", s == null ? "stopped" : "listening, sessions " + s.sessionCount());
        RuntimeCollector rc = collector;
        if (rc != null) {
            status.putAll(rc.status());
        }
        CollectorConfig c = config;
        if (c != null) {
            status.putAll(c.summary());
        }
        return status;
    }
}
