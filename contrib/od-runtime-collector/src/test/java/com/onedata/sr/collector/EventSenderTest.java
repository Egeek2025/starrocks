// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Sending never holds up a query (SR2 item 3): a bounded queue, a background thread, a full queue drops and counts.
 * The transport is a stand-in that blocks like a Kafka broker that does not answer. Revert item: K39 a full queue
 * throws instead of dropping.
 */
public class EventSenderTest {

    /** Blocks every send until released; records what it sent. */
    static final class StuckTransport implements EventSender.Transport {
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch first = new CountDownLatch(1);
        final List<String> sent = new CopyOnWriteArrayList<>();
        volatile Exception fail;

        @Override
        public void send(String key, String value, Consumer<Exception> done) throws Exception {
            first.countDown();
            release.await(20, TimeUnit.SECONDS);
            if (fail != null) {
                throw fail;
            }
            sent.add(key + "=" + value);
            done.accept(null);
        }

        @Override
        public void close() {
            release.countDown();
        }
    }

    @Test
    public void testAFullQueueDropsAndCountsWithoutBlocking() throws Exception {
        StuckTransport t = new StuckTransport();
        EventSender s = new EventSender(t, 3);
        s.start();
        try {
            Assertions.assertTrue(s.offer("k0", "v0"));
            Assertions.assertTrue(t.first.await(5, TimeUnit.SECONDS), "the sender took the first event");
            Assertions.assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
                for (int i = 1; i <= 10; i++) {
                    s.offer("k" + i, "v" + i);
                }
            });
            Assertions.assertEquals(11, s.offered.get());
            Assertions.assertEquals(7, s.dropped.get(), "3 queued, 1 being sent, 7 dropped");
            Assertions.assertEquals(3, s.queued());
            t.release.countDown();
            long deadline = System.currentTimeMillis() + 5000;
            while (s.sent.get() < 4 && System.currentTimeMillis() < deadline) {
                Thread.sleep(10);
            }
            Assertions.assertEquals(4, s.sent.get());
            Assertions.assertEquals(List.of("k0=v0", "k1=v1", "k2=v2", "k3=v3"), t.sent);
            Assertions.assertEquals("7", s.status().get("od_kafka_dropped"));
        } finally {
            s.close();
        }
    }

    @Test
    public void testAFailedSendIsCountedAndTheNextOneGoes() throws Exception {
        StuckTransport t = new StuckTransport();
        t.release.countDown();
        t.fail = new IllegalStateException("broker down");
        EventSender s = new EventSender(t, 10);
        s.start();
        try {
            s.offer("a", "1");
            long deadline = System.currentTimeMillis() + 5000;
            while (s.failed.get() < 1 && System.currentTimeMillis() < deadline) {
                Thread.sleep(10);
            }
            Assertions.assertEquals(1, s.failed.get());
            t.fail = null;
            s.offer("b", "2");
            while (s.sent.get() < 1 && System.currentTimeMillis() < deadline) {
                Thread.sleep(10);
            }
            Assertions.assertEquals(List.of("b=2"), t.sent);
        } finally {
            s.close();
        }
        Assertions.assertFalse(s.offer("c", "3"), "a stopped sender takes nothing");
    }
}
