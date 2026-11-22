// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Sends the runtime events (C2) without ever holding up a query (SR2 item 3): {@link #offer} puts the event into a
 * bounded queue and returns at once; a full queue drops the event and counts it. One background thread hands the
 * events to the {@link Transport} (Kafka in the plugin, {@link KafkaTransport}); a failed or slow send only delays
 * the queue. The counters go to SHOW PLUGINS (status) and the log.
 */
final class EventSender {
    private static final Logger LOG = LogManager.getLogger(EventSender.class);

    static final int CAPACITY = 10_000;

    /** Where the events go; {@code send} may block (the background thread waits), {@code done} reports the result. */
    interface Transport {
        void send(String key, String value, Consumer<Exception> done) throws Exception;

        void close();
    }

    private static final class Event {
        final String key;
        final String value;

        Event(String key, String value) {
            this.key = key;
            this.value = value;
        }
    }

    private final Transport transport;
    private final BlockingQueue<Event> queue;
    private final Thread thread;
    private volatile boolean stopped;
    final AtomicLong offered = new AtomicLong();
    final AtomicLong dropped = new AtomicLong();
    final AtomicLong sent = new AtomicLong();
    final AtomicLong failed = new AtomicLong();

    EventSender(Transport transport, int capacity) {
        this.transport = transport;
        this.queue = new ArrayBlockingQueue<>(capacity);
        this.thread = new Thread(this::loop, "od-collector-sender");
        this.thread.setDaemon(true);
    }

    void start() {
        thread.start();
    }

    /** Never blocks: false (and counted) when the queue is full or the sender is stopped. */
    boolean offer(String key, String value) {
        offered.incrementAndGet();
        if (stopped || !queue.offer(new Event(key, value))) {
            long n = dropped.incrementAndGet();
            if (n == 1 || n % 1000 == 0) {
                LOG.warn("od runtime events dropped: {} so far (queue of {} full or sender stopped)", n,
                        queue.size() + queue.remainingCapacity());
            }
            return false;
        }
        return true;
    }

    private void loop() {
        while (!stopped) {
            Event e;
            try {
                e = queue.poll(500, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return;
            }
            if (e == null) {
                continue;
            }
            try {
                transport.send(e.key, e.value, error -> {
                    if (error == null) {
                        sent.incrementAndGet();
                    } else {
                        failed(error);
                    }
                });
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return;
            } catch (Throwable ex) {
                failed(ex);     // R2-1: whatever the transport throws, the sender thread goes on
            }
        }
    }

    private void failed(Throwable e) {
        long n = failed.incrementAndGet();
        if (n == 1 || n % 1000 == 0) {
            LOG.warn("od runtime event not sent ({} failed so far): {}", n, e.toString());
        }
    }

    int queued() {
        return queue.size();
    }

    void close() {
        stopped = true;
        thread.interrupt();
        try {
            thread.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try {
            transport.close();
        } catch (RuntimeException e) {
            LOG.warn("od runtime event transport did not close: {}", e.toString());
        }
    }

    Map<String, String> status() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("od_kafka_offered", String.valueOf(offered.get()));
        m.put("od_kafka_sent", String.valueOf(sent.get()));
        m.put("od_kafka_dropped", String.valueOf(dropped.get()));
        m.put("od_kafka_failed", String.valueOf(failed.get()));
        m.put("od_kafka_queued", String.valueOf(queued()));
        return m;
    }
}
