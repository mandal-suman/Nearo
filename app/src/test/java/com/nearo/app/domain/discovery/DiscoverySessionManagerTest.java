package com.nearo.app.domain.discovery;

import androidx.annotation.NonNull;

import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.transport.DiscoveryConfig;
import com.nearo.app.transport.fake.FakeTransport;
import com.nearo.app.util.Clock;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.PriorityQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.Delayed;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class DiscoverySessionManagerTest {

    private static final class VirtualClock implements Clock {
        long nowMs = 1_000_000L;

        @Override
        public long currentTimeMillis() {
            return nowMs;
        }

        @Override
        public long monotonicMillis() {
            return nowMs;
        }
    }

    /**
     * Deterministic single-thread virtual scheduler driven by {@link VirtualClock}.
     */
    private static final class VirtualScheduler implements ScheduledExecutorService {
        private final VirtualClock clock;
        private long seq = 0;
        private final PriorityQueue<Task<?>> queue = new PriorityQueue<>();

        VirtualScheduler(VirtualClock clock) {
            this.clock = clock;
        }

        private final class Task<V> implements ScheduledFuture<V> {
            final long runAtMs;
            final long periodMs;
            final boolean fixedDelay;
            final long id;
            final Runnable runnable;
            final boolean[] cancelled;
            boolean done = false;

            Task(long runAtMs, long periodMs, boolean fixedDelay, Runnable runnable, boolean[] cancelled) {
                this.runAtMs = runAtMs;
                this.periodMs = periodMs;
                this.fixedDelay = fixedDelay;
                this.id = seq++;
                this.runnable = runnable;
                this.cancelled = cancelled;
            }

            @Override
            public long getDelay(@NonNull TimeUnit unit) {
                return unit.convert(runAtMs - clock.nowMs, TimeUnit.MILLISECONDS);
            }

            @Override
            public int compareTo(@NonNull Delayed o) {
                Task<?> other = (Task<?>) o;
                int cmp = Long.compare(this.runAtMs, other.runAtMs);
                return cmp != 0 ? cmp : Long.compare(this.id, other.id);
            }

            @Override
            public boolean cancel(boolean mayInterruptIfRunning) {
                cancelled[0] = true;
                return queue.remove(this);
            }

            @Override public boolean isCancelled() { return cancelled[0]; }
            @Override public boolean isDone() { return done || cancelled[0]; }
            @Override public V get() { return null; }
            @Override public V get(long timeout, @NonNull TimeUnit unit) { return null; }
        }

        void runReady() {
            while (!queue.isEmpty() && queue.peek().runAtMs <= clock.nowMs) {
                Task<?> t = queue.poll();
                if (t == null || t.cancelled[0]) continue;
                t.runnable.run();
                if (t.periodMs > 0 && !t.cancelled[0]) {
                    long nextAt = (t.fixedDelay ? clock.nowMs : t.runAtMs) + t.periodMs;
                    queue.add(new Task<>(nextAt, t.periodMs, t.fixedDelay, t.runnable, t.cancelled));
                } else {
                    t.done = true;
                }
            }
        }

        void advanceAndRun(long deltaMs) {
            long target = clock.nowMs + deltaMs;
            while (!queue.isEmpty() && queue.peek().runAtMs <= target) {
                Task<?> next = queue.peek();
                if (next.runAtMs > clock.nowMs) {
                    clock.nowMs = next.runAtMs;
                }
                runReady();
            }
            clock.nowMs = target;
        }

        @Override
        public void execute(@NonNull Runnable command) {
            command.run();
        }

        @NonNull @Override
        public ScheduledFuture<?> schedule(@NonNull Runnable command, long delay, @NonNull TimeUnit unit) {
            Task<Void> t = new Task<>(
                    clock.nowMs + unit.toMillis(delay), 0, false, command, new boolean[]{false});
            queue.add(t);
            return t;
        }

        @NonNull @Override
        public ScheduledFuture<?> scheduleAtFixedRate(
                @NonNull Runnable command, long initialDelay, long period, @NonNull TimeUnit unit) {
            Task<Void> t = new Task<>(
                    clock.nowMs + unit.toMillis(initialDelay),
                    unit.toMillis(period),
                    false,
                    command,
                    new boolean[]{false});
            queue.add(t);
            return t;
        }

        @NonNull @Override public <V> ScheduledFuture<V> schedule(@NonNull Callable<V> callable, long delay, @NonNull TimeUnit unit) { throw new UnsupportedOperationException(); }

        @NonNull @Override
        public ScheduledFuture<?> scheduleWithFixedDelay(
                @NonNull Runnable command, long initialDelay, long delay, @NonNull TimeUnit unit) {
            Task<Void> t = new Task<>(
                    clock.nowMs + unit.toMillis(initialDelay),
                    unit.toMillis(delay),
                    true,
                    command,
                    new boolean[]{false});
            queue.add(t);
            return t;
        }
        @Override public void shutdown() {}
        @NonNull @Override public List<Runnable> shutdownNow() { return List.of(); }
        @Override public boolean isShutdown() { return false; }
        @Override public boolean isTerminated() { return false; }
        @Override public boolean awaitTermination(long timeout, @NonNull TimeUnit unit) { return true; }
        @NonNull @Override public <T> Future<T> submit(@NonNull Callable<T> task) { throw new UnsupportedOperationException(); }
        @NonNull @Override public <T> Future<T> submit(@NonNull Runnable task, T result) { throw new UnsupportedOperationException(); }
        @NonNull @Override public Future<?> submit(@NonNull Runnable task) { throw new UnsupportedOperationException(); }
        @NonNull @Override public <T> List<Future<T>> invokeAll(@NonNull Collection<? extends Callable<T>> tasks) { throw new UnsupportedOperationException(); }
        @NonNull @Override public <T> List<Future<T>> invokeAll(@NonNull Collection<? extends Callable<T>> tasks, long timeout, @NonNull TimeUnit unit) { throw new UnsupportedOperationException(); }
        @NonNull @Override public <T> T invokeAny(@NonNull Collection<? extends Callable<T>> tasks) { throw new UnsupportedOperationException(); }
        @NonNull @Override public <T> T invokeAny(@NonNull Collection<? extends Callable<T>> tasks, long timeout, @NonNull TimeUnit unit) { throw new UnsupportedOperationException(); }
    }

    @Test
    public void session_rotatesEphemeralIdDiscoversPeerAndAutoStopsOnTimeout() {
        VirtualClock clock = new VirtualClock();
        VirtualScheduler scheduler = new VirtualScheduler(clock);
        FakeTransport.Network net = new FakeTransport.Network(clock, 7L);
        FakeTransport alice = net.createEndpoint("alice");
        FakeTransport bob = net.createEndpoint("bob");

        AtomicInteger counter = new AtomicInteger(1);
        EphemeralIdGenerator seqIds = () -> {
            byte[] out = new byte[ProtocolConstants.EPHEMERAL_ID_BYTES];
            out[0] = (byte) counter.getAndIncrement();
            return out;
        };

        DiscoverySessionManager manager = new DiscoverySessionManager(
                alice,
                scheduler,
                clock,
                seqIds,
                new SightingAggregator(clock),
                25 * 60_000L,
                15 * 60_000L);

        AtomicReference<DiscoverySessionState> latest = new AtomicReference<>();
        manager.setObserver(latest::set);
        assertEquals(DiscoverySessionState.Status.INITIAL, latest.get().getStatus());
        assertFalse(latest.get().isDiscoverable());

        // Start session + turn on discoverable
        manager.startSession();
        manager.setDiscoverable(true);
        assertEquals(DiscoverySessionState.Status.DISCOVERING, latest.get().getStatus());
        assertTrue(latest.get().isDiscoverable());
        byte[] id1 = manager.getCurrentEphemeralIdCopy();
        assertNotNull(id1);

        // Bob advertises -> Alice discovers Bob
        bob.startDiscovery(new DiscoveryConfig(
                true, true, new byte[]{9, 9, 9, 9, 9, 9, 9, 9}, 60_000L));
        assertEquals(1, latest.get().getPeers().size());
        assertEquals("Nearby user #1", latest.get().getPeers().get(0).getOpaqueLabel());

        // Advance 15 min -> ephemeral ID rotates
        scheduler.advanceAndRun(15 * 60_000L);
        byte[] id2 = manager.getCurrentEphemeralIdCopy();
        assertNotNull(id2);
        assertFalse(Arrays.equals(id1, id2));

        // Advance remaining 10 min -> session auto-pauses
        scheduler.advanceAndRun(10 * 60_000L);
        assertEquals(DiscoverySessionState.Status.PAUSED, latest.get().getStatus());

        // Stop session clears ephemeral ID and peers
        manager.stopSession();
        assertNull(manager.getCurrentEphemeralIdCopy());
        assertEquals(DiscoverySessionState.Status.INITIAL, latest.get().getStatus());
        assertTrue(latest.get().getPeers().isEmpty());
    }

    @Test
    public void scanThrottleGuard_capsStartsPerWindowAndRecoversAfterWindow() {
        VirtualClock clock = new VirtualClock();
        ScanThrottleGuard guard = new ScanThrottleGuard(clock, 4, 30_000L);

        assertTrue(guard.tryAcquire());
        assertTrue(guard.tryAcquire());
        assertTrue(guard.tryAcquire());
        assertTrue(guard.tryAcquire());
        assertFalse(guard.tryAcquire());

        clock.nowMs += 30_001L;
        assertTrue(guard.tryAcquire());
    }

    @Test
    public void multipleObserversAndDynamicTimeout_notifyBothAndHonorUpdatedTimeout() {
        VirtualClock clock = new VirtualClock();
        VirtualScheduler scheduler = new VirtualScheduler(clock);
        FakeTransport.Network network = new FakeTransport.Network(clock, 7L);
        FakeTransport transport = network.createEndpoint("Alice");
        AtomicInteger idCounter = new AtomicInteger(1);

        DiscoverySessionManager manager = new DiscoverySessionManager(
                transport,
                scheduler,
                clock,
                () -> new byte[]{(byte) idCounter.getAndIncrement(), 0, 0, 0, 0, 0, 0, 1},
                new SightingAggregator(clock),
                10 * 60_000L,
                15 * 60_000L);

        AtomicReference<DiscoverySessionState> obs1 = new AtomicReference<>();
        AtomicReference<DiscoverySessionState> obs2 = new AtomicReference<>();
        DiscoverySessionManager.StateObserver listener1 = obs1::set;
        DiscoverySessionManager.StateObserver listener2 = obs2::set;

        manager.addObserver(listener1);
        manager.addObserver(listener2);
        manager.startSession();
        manager.setSessionTimeoutMinutes(5);

        assertEquals(DiscoverySessionState.Status.DISCOVERING, obs1.get().getStatus());
        assertEquals(DiscoverySessionState.Status.DISCOVERING, obs2.get().getStatus());

        // Removing listener1 leaves listener2 active
        manager.removeObserver(listener1);
        scheduler.advanceAndRun(5 * 60_000L);
        assertEquals(DiscoverySessionState.Status.DISCOVERING, obs1.get().getStatus());
        assertEquals(DiscoverySessionState.Status.PAUSED, obs2.get().getStatus());
    }
}
