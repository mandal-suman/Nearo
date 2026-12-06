package com.nearo.app.messaging.session;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.crypto.Fingerprint;
import com.nearo.app.domain.connections.RequestRateLimiter;
import com.nearo.app.domain.discovery.ProximityBucket;
import com.nearo.app.domain.model.Contact;
import com.nearo.app.domain.model.PendingRequest;
import com.nearo.app.domain.model.TrustState;
import com.nearo.app.messaging.frame.FramePayloads;
import com.nearo.app.transport.LinkEvent;
import com.nearo.app.transport.LinkId;
import com.nearo.app.transport.PeerHandle;
import com.nearo.app.transport.PeerSighting;
import com.nearo.app.transport.Transport;
import com.nearo.app.transport.TransportState;
import com.nearo.app.transport.fake.FakeTransport;
import com.nearo.app.util.Clock;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Hex;
import com.nearo.app.util.Outcome;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Delayed;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ConnectionSessionManagerTest {

    private static final class VirtualClock implements Clock {
        long nowMs = 1_000_000L;

        @Override public long currentTimeMillis() { return nowMs; }
        @Override public long monotonicMillis() { return nowMs; }
    }

    private static final class VirtualScheduler implements ScheduledExecutorService {
        private final VirtualClock clock;
        private long seq = 0;
        private final PriorityQueue<Task<?>> queue = new PriorityQueue<>();

        VirtualScheduler(VirtualClock clock) {
            this.clock = clock;
        }

        private final class Task<V> implements ScheduledFuture<V> {
            final long runAtMs;
            final long id;
            final Runnable runnable;
            boolean cancelled = false;
            boolean done = false;

            Task(long runAtMs, Runnable runnable) {
                this.runAtMs = runAtMs;
                this.id = seq++;
                this.runnable = runnable;
            }

            @Override public long getDelay(@NonNull TimeUnit unit) {
                return unit.convert(runAtMs - clock.nowMs, TimeUnit.MILLISECONDS);
            }

            @Override public int compareTo(@NonNull Delayed o) {
                Task<?> other = (Task<?>) o;
                int cmp = Long.compare(this.runAtMs, other.runAtMs);
                return cmp != 0 ? cmp : Long.compare(this.id, other.id);
            }

            @Override public boolean cancel(boolean mayInterruptIfRunning) {
                cancelled = true;
                return queue.remove(this);
            }

            @Override public boolean isCancelled() { return cancelled; }
            @Override public boolean isDone() { return done || cancelled; }
            @Override public V get() { return null; }
            @Override public V get(long timeout, @NonNull TimeUnit unit) { return null; }
        }

        void advanceAndRun(long deltaMs) {
            long target = clock.nowMs + deltaMs;
            while (!queue.isEmpty() && queue.peek().runAtMs <= target) {
                Task<?> t = queue.poll();
                if (t == null || t.cancelled) continue;
                clock.nowMs = Math.max(clock.nowMs, t.runAtMs);
                t.runnable.run();
                t.done = true;
            }
            clock.nowMs = target;
        }

        @Override public void execute(@NonNull Runnable command) { command.run(); }
        @NonNull @Override public ScheduledFuture<?> schedule(@NonNull Runnable command, long delay, @NonNull TimeUnit unit) {
            Task<Void> t = new Task<>(clock.nowMs + unit.toMillis(delay), command);
            queue.add(t);
            return t;
        }
        @NonNull @Override public ScheduledFuture<?> scheduleAtFixedRate(@NonNull Runnable command, long initialDelay, long period, @NonNull TimeUnit unit) { throw new UnsupportedOperationException(); }
        @NonNull @Override public <V> ScheduledFuture<V> schedule(@NonNull Callable<V> callable, long delay, @NonNull TimeUnit unit) { throw new UnsupportedOperationException(); }
        @NonNull @Override public ScheduledFuture<?> scheduleWithFixedDelay(@NonNull Runnable command, long initialDelay, long delay, @NonNull TimeUnit unit) { throw new UnsupportedOperationException(); }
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

    private static final class InMemoryContactStore implements ContactStore {
        final Map<String, Contact> contacts = new HashMap<>();
        final Set<String> blocked = new HashSet<>();
        long nextId = 1;

        @Override public boolean isBlocked(@NonNull byte[] publicKey) {
            return blocked.contains(Hex.encode(publicKey));
        }

        @Nullable @Override public Contact findByPublicKey(@NonNull byte[] publicKey) {
            return contacts.get(Hex.encode(publicKey));
        }

        @NonNull @Override
        public Contact upsertAcceptedContact(
                @NonNull byte[] publicKey,
                @NonNull String displayName,
                int avatarId,
                @NonNull String bio,
                @NonNull TrustState defaultTrustState,
                long nowMs) {
            String key = Hex.encode(publicKey);
            Contact existing = contacts.get(key);
            long id = existing != null ? existing.getId() : nextId++;
            TrustState trust = existing != null ? existing.getTrustState() : defaultTrustState;
            Contact saved = new Contact(
                    id, publicKey, Fingerprint.safetyNumber(publicKey),
                    displayName, avatarId, bio, trust, isBlocked(publicKey),
                    existing != null ? existing.getCreatedAt() : nowMs, nowMs);
            contacts.put(key, saved);
            return saved;
        }

        @Override public void markVerified(@NonNull byte[] publicKey) {
            Contact c = contacts.get(Hex.encode(publicKey));
            if (c != null) {
                contacts.put(Hex.encode(publicKey), new Contact(
                        c.getId(), c.getPublicKey(), c.getFingerprint(),
                        c.getDisplayName(), c.getAvatarId(), c.getBio(),
                        TrustState.VERIFIED, c.isBlocked(), c.getCreatedAt(), c.getLastConnectedAt()));
            }
        }

        @Override public void setBlocked(@NonNull byte[] publicKey, boolean isBlocked, long nowMs) {
            String key = Hex.encode(publicKey);
            if (isBlocked) blocked.add(key); else blocked.remove(key);
        }

        @Override public void deleteContact(long contactId) {
            contacts.values().removeIf(c -> c.getId() == contactId);
        }
    }

    private static NoiseSession.LocalKeyProvider fixedKey(byte seed) {
        return hs -> {
            byte[] priv = new byte[32];
            priv[0] = seed;
            hs.getLocalKeyPair().setPrivateKey(priv, 0);
            return Outcome.success(null);
        };
    }

    private static void wireTransport(FakeTransport transport, ConnectionSessionManager mgr) {
        transport.setListener(new Transport.Listener() {
            @Override public void onSighting(@NonNull PeerSighting sighting) {}
            @Override public void onLinkEvent(@NonNull LinkEvent event) { mgr.onLinkEvent(event); }
            @Override public void onFrame(@NonNull LinkId link, @NonNull byte[] frame) { mgr.onFrame(link, frame); }
            @Override public void onStateChanged(@NonNull TransportState state) {}
        });
    }

    @Test
    public void fullConsentFlow_exchangesNoiseXXRequestAcceptAndProfiles() {
        VirtualClock clock = new VirtualClock();
        VirtualScheduler scheduler = new VirtualScheduler(clock);
        FakeTransport.Network net = new FakeTransport.Network(clock, 1L);
        FakeTransport transportA = net.createEndpoint("alice");
        FakeTransport transportB = net.createEndpoint("bob");

        InMemoryContactStore storeA = new InMemoryContactStore();
        InMemoryContactStore storeB = new InMemoryContactStore();

        ConnectionSessionManager alice = new ConnectionSessionManager(
                transportA, scheduler, clock, fixedKey((byte) 0x11), storeA,
                () -> new FramePayloads.Profile("Alice", 1, "Bio A"),
                new RequestRateLimiter(clock));
        ConnectionSessionManager bob = new ConnectionSessionManager(
                transportB, scheduler, clock, fixedKey((byte) 0x22), storeB,
                () -> new FramePayloads.Profile("Bob", 2, "Bio B"),
                new RequestRateLimiter(clock));

        wireTransport(transportA, alice);
        wireTransport(transportB, bob);

        AtomicReference<List<PendingRequest>> bobRequests = new AtomicReference<>(List.of());
        bob.setListener(new ConnectionSessionManager.Listener() {
            @Override public void onPendingRequestsChanged(@NonNull List<PendingRequest> requests) {
                bobRequests.set(requests);
            }
            @Override public void onEstablishedLinksChanged(@NonNull Map<String, LinkId> established) {}
            @Override public void onConnectionError(@NonNull ErrorCode error) {}
        });

        // Alice sends request -> Bob receives opaque request (no profile yet)
        alice.sendConnectionRequest(new PeerHandle("bob"), ProximityBucket.NEAR, "Nearby user #1");
        assertEquals(1, bobRequests.get().size());
        PendingRequest inbound = bobRequests.get().get(0);
        assertEquals(PendingRequest.Direction.INCOMING, inbound.getDirection());
        assertNotNull(inbound.getSafetyNumber());
        assertTrue(storeA.contacts.isEmpty());
        assertTrue(storeB.contacts.isEmpty());

        // Bob accepts -> both sides exchange profiles and store contacts as UNVERIFIED
        bob.acceptRequest(inbound.getRequestIdHex());
        assertEquals(1, storeA.contacts.size());
        assertEquals(1, storeB.contacts.size());

        Contact bobInAlice = storeA.contacts.values().iterator().next();
        Contact aliceInBob = storeB.contacts.values().iterator().next();
        assertEquals("Bob", bobInAlice.getDisplayName());
        assertEquals(2, bobInAlice.getAvatarId());
        assertEquals("Bio B", bobInAlice.getBio());
        assertEquals(TrustState.UNVERIFIED, bobInAlice.getTrustState());

        assertEquals("Alice", aliceInBob.getDisplayName());
        assertEquals(1, aliceInBob.getAvatarId());
        assertEquals(TrustState.UNVERIFIED, aliceInBob.getTrustState());

        // QR/safety number upgrade marks VERIFIED
        alice.markContactVerified(bobInAlice.getPublicKey());
        assertEquals(TrustState.VERIFIED, storeA.findByPublicKey(bobInAlice.getPublicKey()).getTrustState());
    }

    @Test
    public void blockedPeer_dropsSilentlyAfterHandshakeWithoutSendingReject() {
        VirtualClock clock = new VirtualClock();
        VirtualScheduler scheduler = new VirtualScheduler(clock);
        FakeTransport.Network net = new FakeTransport.Network(clock, 2L);
        FakeTransport transportA = net.createEndpoint("alice");
        FakeTransport transportB = net.createEndpoint("bob");

        InMemoryContactStore storeA = new InMemoryContactStore();
        InMemoryContactStore storeB = new InMemoryContactStore();

        ConnectionSessionManager alice = new ConnectionSessionManager(
                transportA, scheduler, clock, fixedKey((byte) 0x33), storeA,
                () -> new FramePayloads.Profile("Alice", 0, ""),
                new RequestRateLimiter(clock));
        ConnectionSessionManager bob = new ConnectionSessionManager(
                transportB, scheduler, clock, fixedKey((byte) 0x44), storeB,
                () -> new FramePayloads.Profile("Bob", 0, ""),
                new RequestRateLimiter(clock));

        wireTransport(transportA, alice);
        wireTransport(transportB, bob);

        // First connect so Bob learns Alice's key, then Bob blocks Alice
        AtomicReference<List<PendingRequest>> bobRequests = new AtomicReference<>(List.of());
        bob.setListener(new ConnectionSessionManager.Listener() {
            @Override public void onPendingRequestsChanged(@NonNull List<PendingRequest> requests) {
                bobRequests.set(requests);
            }
            @Override public void onEstablishedLinksChanged(@NonNull Map<String, LinkId> e) {}
            @Override public void onConnectionError(@NonNull ErrorCode error) {}
        });

        alice.sendConnectionRequest(new PeerHandle("bob"), ProximityBucket.NEAR, "Nearby user #1");
        byte[] alicePub = bobRequests.get().get(0).getPeerPublicKey();
        assertNotNull(alicePub);
        bob.blockPeer(alicePub);
        assertEquals(0, bob.activeLinkCount());

        // Subsequent connection attempt from Alice is silently dropped after Noise handshake
        alice.sendConnectionRequest(new PeerHandle("bob"), ProximityBucket.NEAR, "Nearby user #1");
        assertTrue(bobRequests.get().isEmpty());
        assertEquals(0, bob.activeLinkCount());
    }

    @Test
    public void simultaneousTieBreakTimeoutAndMalformedFuzz_holdInvariants() {
        byte[] low = new byte[]{0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00};
        byte[] high = new byte[]{0x02, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00};
        assertFalse(ConnectionSessionManager.shouldAbortOutgoingOnSimultaneous(low, high));
        assertTrue(ConnectionSessionManager.shouldAbortOutgoingOnSimultaneous(high, low));

        // Handshake timeout drops unauthenticated link
        VirtualClock clock = new VirtualClock();
        VirtualScheduler scheduler = new VirtualScheduler(clock);
        FakeTransport.Network net = new FakeTransport.Network(clock, 3L);
        FakeTransport transportA = net.createEndpoint("alice");
        FakeTransport transportB = net.createEndpoint("bob");
        transportA.setFaultConfig(new FakeTransport.FaultConfig(1.0, 0.0, 0.0, 0, null));

        ConnectionSessionManager alice = new ConnectionSessionManager(
                transportA, scheduler, clock, fixedKey((byte) 0x55), new InMemoryContactStore(),
                () -> new FramePayloads.Profile("Alice", 0, ""),
                new RequestRateLimiter(clock));
        wireTransport(transportA, alice);

        AtomicReference<ErrorCode> err = new AtomicReference<>();
        alice.setListener(new ConnectionSessionManager.Listener() {
            @Override public void onPendingRequestsChanged(@NonNull List<PendingRequest> requests) {}
            @Override public void onEstablishedLinksChanged(@NonNull Map<String, LinkId> e) {}
            @Override public void onConnectionError(@NonNull ErrorCode error) { err.set(error); }
        });

        alice.sendConnectionRequest(new PeerHandle("bob"), ProximityBucket.FAR, "Nearby user #2");
        assertEquals(1, alice.activeLinkCount());
        scheduler.advanceAndRun(10_001L);
        assertEquals(0, alice.activeLinkCount());
        assertEquals(ErrorCode.HANDSHAKE_FAILED, err.get());

        // Fuzz malformed handshake frames
        Random rng = new Random(42L);
        transportA.setFaultConfig(FakeTransport.FaultConfig.reliable());
        LinkId fuzzLink = new LinkId("fuzz-1");
        alice.onLinkEvent(new LinkEvent(
                LinkEvent.Type.CONNECTED, fuzzLink, new PeerHandle("evil"), false, null));
        for (int i = 0; i < 1_000; i++) {
            byte[] raw = new byte[rng.nextInt(300)];
            rng.nextBytes(raw);
            alice.onFrame(fuzzLink, raw);
        }
        assertNull(transportB.getState().getError());
    }
}
