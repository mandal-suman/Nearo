package com.nearo.app.spike;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class GattOpQueueTest {

    @Test
    public void enqueue_serializesOperationsOneAtATime() throws Exception {
        ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor();
        try {
            List<String> events = new ArrayList<>();
            GattOpQueue queue = new GattOpQueue(exec, 2_000L, (op, reason) -> events.add("fail:" + op));

            CountDownLatch allDone = new CountDownLatch(1);
            exec.submit(() -> {
                queue.enqueue(new GattOpQueue.Op() {
                    @Override
                    public String name() {
                        return "op1";
                    }

                    @Override
                    public boolean start() {
                        events.add("start:op1");
                        return true;
                    }
                });
                queue.enqueue(new GattOpQueue.Op() {
                    @Override
                    public String name() {
                        return "op2";
                    }

                    @Override
                    public boolean start() {
                        events.add("start:op2");
                        return true;
                    }
                });
                // Before op1 finishes, only op1 has started
                assertEquals(List.of("start:op1"), events);
                assertEquals(2, queue.pendingCount());

                queue.onOpFinished();
                assertEquals(List.of("start:op1", "start:op2"), events);
                assertEquals(1, queue.pendingCount());

                queue.onOpFinished();
                assertEquals(0, queue.pendingCount());
                allDone.countDown();
            });

            assertTrue(allDone.await(2, TimeUnit.SECONDS));
        } finally {
            exec.shutdownNow();
        }
    }

    @Test
    public void timeout_recoversAndStartsNextQueuedOperation() throws Exception {
        ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor();
        try {
            CountDownLatch op2Started = new CountDownLatch(1);
            AtomicInteger failures = new AtomicInteger();

            GattOpQueue queue = new GattOpQueue(exec, 50L, (op, reason) -> failures.incrementAndGet());
            exec.submit(() -> {
                queue.enqueue(new GattOpQueue.Op() {
                    @Override
                    public String name() {
                        return "stuck";
                    }

                    @Override
                    public boolean start() {
                        return true; // Never calls onOpFinished()
                    }
                });
                queue.enqueue(new GattOpQueue.Op() {
                    @Override
                    public String name() {
                        return "second";
                    }

                    @Override
                    public boolean start() {
                        op2Started.countDown();
                        return true;
                    }
                });
            });

            assertTrue(op2Started.await(2, TimeUnit.SECONDS));
            assertEquals(1, failures.get());
        } finally {
            exec.shutdownNow();
        }
    }
}
