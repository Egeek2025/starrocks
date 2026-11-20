// Copyright 2021-present StarRocks, Inc. All rights reserved.
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     https://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.starrocks.common.profile;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The timers of a query are read while another thread merges into them: the error branch of StmtExecutor builds the
 * planner profile (getAllTimerWithOrder) while the query-deploy thread merges the DeployScanRanges timer of its fork
 * (AllAtOnceExecutionSchedule.DeployScanRangesTask, mergeFrom). Before the readers were synchronized, the read threw
 * ConcurrentModificationException or ArrayIndexOutOfBoundsException, and that exception replaced the error of the
 * failed query ("Unknown error", phase 2 batch 9 L9).
 */
public class TimeWatcherTest {

    private static final int MERGES_PER_ROUND = 2000;
    private static final long DEADLINE_MILLIS = 2000;

    /**
     * Rounds of a writer that merges {@link #MERGES_PER_ROUND} new timers into a fresh watcher, each new name a
     * structural change of the backing table, and a reader that reads the watcher in a loop until the writer is done.
     * The rounds repeat until a read fails or {@link #DEADLINE_MILLIS} has passed, so the case runs about two seconds
     * when the readers are synchronized; without the lock a round is a few milliseconds of overlapping structural
     * changes and iterations, and the first rounds already fail (red: drop the synchronized of
     * getAllTimerWithOrder, H20).
     * The writer also stops at the deadline and the reader yields between reads: with the lock, a reader that spins
     * on the monitor can starve the writer under load (h2-green: one round ran past 60 s), which the production path
     * never does because it reads once.
     */
    @Test
    public void testReadWhileMergingDoesNotThrow() throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        long deadline = System.currentTimeMillis() + DEADLINE_MILLIS;
        int rounds = 0;
        while (failure.get() == null && System.currentTimeMillis() < deadline) {
            rounds++;
            TimeWatcher target = new TimeWatcher();
            CountDownLatch start = new CountDownLatch(1);
            AtomicBoolean writing = new AtomicBoolean(true);
            AtomicInteger merged = new AtomicInteger();
            Thread writer = new Thread(() -> {
                try {
                    start.await();
                    for (int i = 0; i < MERGES_PER_ROUND && System.currentTimeMillis() < deadline; i++) {
                        TimeWatcher fork = target.fork(false);
                        try (Timer ignored = fork.scope(System.nanoTime(), "timer" + i)) {
                            // an empty scope, as a fork of DeployScanRangesTask records one
                        }
                        target.mergeFrom(fork);
                        merged.incrementAndGet();
                    }
                } catch (Throwable e) {
                    failure.compareAndSet(null, e);
                } finally {
                    writing.set(false);
                }
            }, "time-watcher-writer");
            Thread reader = new Thread(() -> {
                try {
                    start.await();
                    int k = 0;
                    while (writing.get()) {
                        target.getAllTimerWithOrder();
                        target.getTimer("timer" + (k++ % MERGES_PER_ROUND));
                        Thread.yield();
                    }
                } catch (Throwable e) {
                    failure.compareAndSet(null, e);
                }
            }, "time-watcher-reader");
            writer.start();
            reader.start();
            start.countDown();
            writer.join(TimeUnit.SECONDS.toMillis(30));
            reader.join(TimeUnit.SECONDS.toMillis(30));
            Assertions.assertFalse(writer.isAlive() || reader.isAlive(), "the round did not finish");
            if (failure.get() == null) {
                Assertions.assertEquals(merged.get(), target.getAllTimerWithOrder().size());
            }
        }
        Throwable e = failure.get();
        Assertions.assertNull(e, "a read failed while merging (round " + rounds + "): " + e);
    }
}
