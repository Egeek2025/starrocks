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

/**
 * The runtime collector FE plugin. Stage 12.1 (SR1): {@link #init} loads and checks the configuration and starts the
 * od execution entry (C1, {@link OdExecServer}) on od.exec.port; {@link #close} stops it and closes its sessions. It
 * takes no audit event yet ({@link #eventFilter} is false for every type): sampling, GetProfile and the runtime
 * events (C2) come in stage 12.2.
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
            OdExecServer s = new OdExecServer(config);
            s.start();
            server = s;
        } catch (IOException | RuntimeException e) {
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
        LOG.info("od-runtime-collector stopped");
    }

    /** Stage 12.2 takes the AFTER_QUERY events (C2); SR1 takes none. */
    @Override
    public boolean eventFilter(AuditEvent.EventType type) {
        return false;
    }

    @Override
    public void exec(AuditEvent event) {
    }

    @Override
    public Map<String, String> status() {
        Map<String, String> status = new LinkedHashMap<>();
        status.put("protocol_version", String.valueOf(OdExecProtocol.VERSION));
        status.put("proto_sha256", OdExecProtocol.PROTO_SHA256);
        status.put("config_file", String.valueOf(configFile));
        OdExecServer s = server;
        status.put("od_exec", s == null ? "stopped" : "listening, sessions " + s.sessionCount());
        CollectorConfig c = config;
        if (c != null) {
            status.putAll(c.summary());
        }
        return status;
    }
}
