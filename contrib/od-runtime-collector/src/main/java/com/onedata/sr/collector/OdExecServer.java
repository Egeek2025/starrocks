// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.ForwardingServerCall;
import io.grpc.Grpc;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The gRPC server of the od execution entry (C1): plaintext on od.exec.port (TLS reserved, D1200), the bearer token
 * of the token file on every call (UNAUTHENTICATED otherwise; the file is read again on every call, so a rotated
 * token takes effect at once and both lines of a two-line file are accepted during a rotation), the
 * {@code od-exec-version} response header, and the plugin's own bounded pools, so no statement runs on a gRPC thread:
 * statements on od.exec.max_running_statements threads (no queue; the limit itself is a semaphore in
 * {@link OdExecService}), session opens on {@value #OPEN_THREADS} threads with a queue of od.exec.max_sessions.
 */
final class OdExecServer {
    private static final Logger LOG = LogManager.getLogger(OdExecServer.class);
    private static final Metadata.Key<String> AUTHORIZATION =
            Metadata.Key.of(Tokens.HEADER, Metadata.ASCII_STRING_MARSHALLER);
    private static final Metadata.Key<String> VERSION =
            Metadata.Key.of(OdExecProtocol.VERSION_HEADER, Metadata.ASCII_STRING_MARSHALLER);

    private final CollectorConfig config;
    private final ThreadPoolExecutor pool;
    private final ScheduledExecutorService timer;
    static final int OPEN_THREADS = 4;

    private final ThreadPoolExecutor openPool;
    /** SR2: the samples of the running statements; {@value #SAMPLER_THREADS} threads bound the concurrent samples. */
    private final ScheduledExecutorService sampler;
    static final int SAMPLER_THREADS = 2;
    private final OdExecService service;
    private Server server;

    OdExecServer(CollectorConfig config, RuntimeCollector collector) {
        this.config = config;
        AtomicInteger n = new AtomicInteger();
        this.pool = new ThreadPoolExecutor(config.maxRunningStatements(), config.maxRunningStatements(), 60,
                TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
                    Thread t = new Thread(r, "od-exec-" + n.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                });
        this.timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "od-exec-idle");
            t.setDaemon(true);
            return t;
        });
        AtomicInteger m = new AtomicInteger();
        this.openPool = new ThreadPoolExecutor(OPEN_THREADS, OPEN_THREADS, 60, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(config.maxSessions()), r -> {
                    Thread t = new Thread(r, "od-exec-open-" + m.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                });
        AtomicInteger k = new AtomicInteger();
        this.sampler = Executors.newScheduledThreadPool(SAMPLER_THREADS, r -> {
            Thread t = new Thread(r, "od-exec-sampler-" + k.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        this.service = new OdExecService(config, FeInternals.BACKEND, pool, openPool, System::currentTimeMillis,
                timer, sampler, collector);
    }

    void start() throws IOException {
        server = NettyServerBuilder.forAddress(new InetSocketAddress(config.bindHost(), config.port()))
                // D1216: explicit keepalive policy (grpc-java's default 5 min / false refuses idle pings)
                .permitKeepAliveTime(config.permitKeepAliveS(), TimeUnit.SECONDS)
                .permitKeepAliveWithoutCalls(config.permitKeepAliveWithoutCalls())
                .addService(ServerInterceptors.intercept(service, new TokenInterceptor()))
                .build()
                .start();
        timer.scheduleAtFixedRate(service::closeIdleSessions, 60, 60, TimeUnit.SECONDS);
        LOG.info("od execution entry listening on {}:{}", config.bindHost(), config.port());
    }

    void stop() {
        timer.shutdownNow();
        sampler.shutdownNow();
        if (server != null) {
            server.shutdownNow();
        }
        service.closeAll();
        pool.shutdownNow();
        openPool.shutdownNow();
    }

    int sessionCount() {
        return service.sessionCount();
    }

    /** UNAUTHENTICATED without a token of the file; adds the version header; puts the peer host in the context. */
    final class TokenInterceptor implements ServerInterceptor {
        @Override
        public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers,
                                                           ServerCallHandler<Q, R> next) {
            String file;
            try {
                file = new String(Files.readAllBytes(config.tokenFile()), StandardCharsets.UTF_8);
            } catch (IOException e) {
                LOG.warn("od execution entry cannot read the token file {}: {}", config.tokenFile(), e.toString());
                file = null;
            }
            if (!Tokens.accepts(file, headers.get(AUTHORIZATION))) {
                call.close(Status.UNAUTHENTICATED.withDescription("missing or wrong bearer token"), new Metadata());
                return new ServerCall.Listener<Q>() { };
            }
            ServerCall<Q, R> withVersion = new ForwardingServerCall.SimpleForwardingServerCall<Q, R>(call) {
                @Override
                public void sendHeaders(Metadata responseHeaders) {
                    responseHeaders.put(VERSION, String.valueOf(OdExecProtocol.VERSION));
                    super.sendHeaders(responseHeaders);
                }
            };
            SocketAddress remote = call.getAttributes().get(Grpc.TRANSPORT_ATTR_REMOTE_ADDR);
            String host = remote instanceof InetSocketAddress
                    ? ((InetSocketAddress) remote).getAddress().getHostAddress() : null;
            Context ctx = Context.current().withValue(OdExecService.PEER_HOST, host);
            return Contexts.interceptCall(ctx, withVersion, headers, next);
        }
    }
}
