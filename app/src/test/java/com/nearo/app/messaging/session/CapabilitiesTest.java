package com.nearo.app.messaging.session;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.domain.connections.RequestRateLimiter;
import com.nearo.app.domain.discovery.ProximityBucket;
import com.nearo.app.domain.model.Contact;
import com.nearo.app.domain.model.PendingRequest;
import com.nearo.app.domain.model.TrustState;
import com.nearo.app.messaging.frame.Frame;
import com.nearo.app.messaging.frame.FrameCodec;
import com.nearo.app.messaging.frame.FramePayloads;
import com.nearo.app.messaging.frame.FrameType;
import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.transport.Callback;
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
import com.southernstorm.noise.protocol.DHState;
import com.southernstorm.noise.protocol.Noise;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CapabilitiesTest {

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
        @NonNull @Override public <V> ScheduledFuture<V> schedule(@NonNull Callable<V> callable, long delay, @NonNull TimeUnit unit) { throw new UnsupportedOperationException(); }
    }

    private static final class MemoryContactStore implements ContactStore {
        private final Map<String, Contact> byPubHex = new HashMap<>();
        private final Set<String> blocked = new HashSet<>();
        private long nextId = 1;

        @Override public boolean isBlocked(@NonNull byte[] publicKey) {
            return blocked.contains(Hex.encode(publicKey));
        }

        @Nullable @Override public Contact findByPublicKey(@NonNull byte[] publicKey) {
            return byPubHex.get(Hex.encode(publicKey));
        }

        @NonNull @Override public Contact upsertAcceptedContact(
                @NonNull byte[] publicKey, @NonNull String displayName, int avatarId,
                @NonNull String bio, @NonNull TrustState defaultTrustState, long nowMs) {
            String hex = Hex.encode(publicKey);
            Contact existing = byPubHex.get(hex);
            long id = existing != null ? existing.getId() : nextId++;
            TrustState trust = existing != null ? existing.getTrustState() : defaultTrustState;
            Contact c = new Contact(id, publicKey, "fp", displayName, avatarId, bio, trust,
                    blocked.contains(hex), existing != null ? existing.getCreatedAt() : nowMs, nowMs);
            byPubHex.put(hex, c);
            return c;
        }

        @Override public void setBlocked(@NonNull byte[] publicKey, boolean isBlocked, long nowMs) {
            if (isBlocked) blocked.add(Hex.encode(publicKey));
            else blocked.remove(Hex.encode(publicKey));
        }

        @Override public void markVerified(@NonNull byte[] publicKey) {}
        @Override public void deleteContact(long contactId) {}
    }

    private static final class KeyPairProvider implements NoiseSession.LocalKeyProvider {
        final byte[] priv;
        final byte[] pub;

        KeyPairProvider() throws Exception {
            DHState dh = Noise.createDH("25519");
            dh.generateKeyPair();
            priv = new byte[dh.getPrivateKeyLength()];
            pub = new byte[dh.getPublicKeyLength()];
            dh.getPrivateKey(priv, 0);
            dh.getPublicKey(pub, 0);
            dh.destroy();
        }

        @NonNull @Override
        public Outcome<Void> populateLocalKeyPair(@NonNull com.southernstorm.noise.protocol.HandshakeState state) {
            state.getLocalKeyPair().setPrivateKey(priv, 0);
            return Outcome.success(null);
        }
    }

    @Test
    public void encodeDecodeRoundTripAndDefaults() {
        Capabilities defaults = Capabilities.defaultV1_1();
        Outcome<byte[]> enc = Capabilities.encode(defaults);
        assertTrue(enc.isSuccess());

        Outcome<Capabilities> dec = Capabilities.decode(enc.requireValue());
        assertTrue(dec.isSuccess());
        assertEquals(defaults, dec.requireValue());

        Capabilities full = new Capabilities(
                1, 1, 2, 1, 2048,
                new int[]{0x0001, 0x0005},
                new int[]{0x0002, 0x0003, 0x0100},
                new int[]{0x01, 0x02});
        Outcome<byte[]> fullEnc = Capabilities.encode(full);
        assertTrue(fullEnc.isSuccess());
        assertEquals(full, Capabilities.decode(fullEnc.requireValue()).requireValue());
    }

    @Test
    public void decodeRejectsAllMalformedCases() {
        assertEquals(ErrorCode.FRAME_INVALID, Capabilities.decode(null).getError());
        assertEquals(ErrorCode.FRAME_INVALID, Capabilities.decode(new byte[]{1, 1, 1}).getError());

        // Unsupported capVersion
        byte[] badVer = Capabilities.encode(Capabilities.defaultV1_1()).requireValue();
        badVer[0] = 0x02;
        assertEquals(ErrorCode.UNSUPPORTED_VERSION, Capabilities.decode(badVer).getError());

        // minProto > maxProto
        byte[] badRange = new byte[]{1, 2, 1, 1, 0x04, 0x00, 0, 0, 1, 1};
        assertEquals(ErrorCode.FRAME_INVALID, Capabilities.decode(badRange).getError());

        // minProto == 0
        byte[] zeroProto = new byte[]{1, 0, 1, 1, 0x04, 0x00, 0, 0, 1, 1};
        assertEquals(ErrorCode.FRAME_INVALID, Capabilities.decode(zeroProto).getError());

        // maxFrameBytes < 512
        byte[] smallFrame = new byte[]{1, 1, 1, 1, 0x01, (byte) 0xFF, 0, 0, 1, 1};
        assertEquals(ErrorCode.FRAME_INVALID, Capabilities.decode(smallFrame).getError());

        // Trailing unread byte
        byte[] valid = Capabilities.encode(Capabilities.defaultV1_1()).requireValue();
        byte[] trailing = new byte[valid.length + 1];
        System.arraycopy(valid, 0, trailing, 0, valid.length);
        assertEquals(ErrorCode.FRAME_INVALID, Capabilities.decode(trailing).getError());

        // Unsorted / duplicate mandatory features
        byte[] dupMandatory = ByteBuffer.allocate(14).order(ByteOrder.BIG_ENDIAN)
                .put((byte) 1).put((byte) 1).put((byte) 1).put((byte) 1)
                .putShort((short) 4096)
                .put((byte) 2).putShort((short) 5).putShort((short) 5)
                .put((byte) 0)
                .put((byte) 1).put((byte) 1)
                .array();
        assertEquals(ErrorCode.FRAME_INVALID, Capabilities.decode(dupMandatory).getError());

        // Feature present in both mandatory and optional
        byte[] overlap = ByteBuffer.allocate(14).order(ByteOrder.BIG_ENDIAN)
                .put((byte) 1).put((byte) 1).put((byte) 1).put((byte) 1)
                .putShort((short) 4096)
                .put((byte) 1).putShort((short) 1)
                .put((byte) 1).putShort((short) 1)
                .put((byte) 1).put((byte) 1)
                .array();
        assertEquals(ErrorCode.FRAME_INVALID, Capabilities.decode(overlap).getError());

        // Zero transports
        byte[] noTransport = new byte[]{1, 1, 1, 1, 0x10, 0x00, 0, 0, 0};
        assertEquals(ErrorCode.FRAME_INVALID, Capabilities.decode(noTransport).getError());
    }

    @Test
    public void decodeFuzzNeverThrows() {
        Random rng = new Random(0xC0FFEE42L);
        for (int i = 0; i < 5_000; i++) {
            int len = rng.nextInt(128);
            byte[] data = new byte[len];
            rng.nextBytes(data);
            Outcome<Capabilities> out = Capabilities.decode(data);
            if (out.isSuccess()) {
                assertTrue(Capabilities.encode(out.requireValue()).isSuccess());
            }
        }
    }

    @Test
    public void negotiateHandlesMatchingAndIncompatiblePeers() {
        Capabilities a = new Capabilities(
                1, 1, 2, 1, 4096,
                new int[]{0x0001},
                new int[]{0x0002, 0x0003},
                new int[]{0x01, 0x02});
        Capabilities b = new Capabilities(
                1, 1, 1, 1, 2048,
                new int[0],
                new int[]{0x0001, 0x0003, 0x0009},
                new int[]{0x01});

        Outcome<Capabilities.SessionCapabilities> ok = Capabilities.negotiate(a, b);
        assertTrue(ok.isSuccess());
        Capabilities.SessionCapabilities sc = ok.requireValue();
        assertEquals(1, sc.getNegotiatedProtocolVersion());
        assertEquals(2048, sc.getMaxFrameBytes());
        assertArrayEquals(new int[]{0x0001, 0x0003}, sc.getActiveOptionalFeatures());
        assertArrayEquals(new int[]{0x01}, sc.getCommonTransports());
        assertFalse(sc.isLegacyFallback());

        // Incompatible protocol version range
        Capabilities futureOnly = new Capabilities(
                1, 2, 3, 1, 4096, new int[0], new int[0], new int[]{0x01});
        assertEquals(ErrorCode.UNSUPPORTED_VERSION, Capabilities.negotiate(b, futureOnly).getError());

        // Unsupported mandatory feature
        Capabilities requiresUnknown = new Capabilities(
                1, 1, 1, 1, 4096, new int[]{0x00FF}, new int[0], new int[]{0x01});
        assertEquals(ErrorCode.CAPABILITY_MISMATCH, Capabilities.negotiate(b, requiresUnknown).getError());

        // No common transport
        Capabilities lanOnly = new Capabilities(
                1, 1, 1, 1, 4096, new int[0], new int[0], new int[]{0x02});
        assertEquals(ErrorCode.CAPABILITY_MISMATCH, Capabilities.negotiate(b, lanOnly).getError());

        // Higher unsupported security profile
        Capabilities higherProfile = new Capabilities(
                1, 1, 1, 2, 4096, new int[0], new int[0], new int[]{0x01});
        assertEquals(ErrorCode.CAPABILITY_MISMATCH, Capabilities.negotiate(b, higherProfile).getError());
    }

    @Test
    public void sessionManagerRejectsIncompatiblePeerAndDuplicateCapabilities() throws Exception {
        VirtualClock clock = new VirtualClock();
        VirtualScheduler scheduler = new VirtualScheduler(clock);
        KeyPairProvider aliceKeys = new KeyPairProvider();
        KeyPairProvider bobKeys = new KeyPairProvider();

        FakeTransport.Network net = new FakeTransport.Network(clock, 1L);
        FakeTransport aliceTransport = net.createEndpoint("alice");
        FakeTransport bobTransport = net.createEndpoint("bob");
        PeerHandle bobHandle = new PeerHandle("bob");

        AtomicReference<ErrorCode> aliceErr = new AtomicReference<>();
        AtomicReference<ErrorCode> bobErr = new AtomicReference<>();

        ConnectionSessionManager alice = new ConnectionSessionManager(
                aliceTransport, scheduler, clock, aliceKeys, new MemoryContactStore(),
                () -> new FramePayloads.Profile("Alice", 0, ""),
                new RequestRateLimiter(clock),
                Capabilities.defaultV1_1());
        ConnectionSessionManager bob = new ConnectionSessionManager(
                bobTransport, scheduler, clock, bobKeys, new MemoryContactStore(),
                () -> new FramePayloads.Profile("Bob", 0, ""),
                new RequestRateLimiter(clock),
                new Capabilities(1, 1, 1, 1, 4096, new int[]{0x00FF}, new int[0], new int[]{0x01}));

        alice.setListener(new ConnectionSessionManager.Listener() {
            @Override public void onPendingRequestsChanged(@NonNull List<PendingRequest> requests) {}
            @Override public void onEstablishedLinksChanged(@NonNull Map<String, LinkId> links) {}
            @Override public void onConnectionError(@NonNull ErrorCode error) { aliceErr.set(error); }
        });
        bob.setListener(new ConnectionSessionManager.Listener() {
            @Override public void onPendingRequestsChanged(@NonNull List<PendingRequest> requests) {}
            @Override public void onEstablishedLinksChanged(@NonNull Map<String, LinkId> links) {}
            @Override public void onConnectionError(@NonNull ErrorCode error) { bobErr.set(error); }
        });

        aliceTransport.setListener(new Transport.Listener() {
            @Override public void onStateChanged(@NonNull TransportState state) {}
            @Override public void onSighting(@NonNull PeerSighting sighting) {}
            @Override public void onLinkEvent(@NonNull LinkEvent event) { alice.onLinkEvent(event); }
            @Override public void onFrame(@NonNull LinkId linkId, @NonNull byte[] frame) { alice.onFrame(linkId, frame); }
        });
        bobTransport.setListener(new Transport.Listener() {
            @Override public void onStateChanged(@NonNull TransportState state) {}
            @Override public void onSighting(@NonNull PeerSighting sighting) {}
            @Override public void onLinkEvent(@NonNull LinkEvent event) { bob.onLinkEvent(event); }
            @Override public void onFrame(@NonNull LinkId linkId, @NonNull byte[] frame) { bob.onFrame(linkId, frame); }
        });

        alice.sendConnectionRequest(bobHandle, ProximityBucket.NEAR, "Nearby user #1");
        assertEquals(ErrorCode.CAPABILITY_MISMATCH, aliceErr.get());
        assertEquals(0, alice.activeLinkCount());
        assertEquals(0, bob.activeLinkCount());
    }

    @Test
    public void sessionManagerFallsBackOnFreshLinkForLegacyV1PeerWithoutNonceDesync() throws Exception {
        VirtualClock clock = new VirtualClock();
        VirtualScheduler scheduler = new VirtualScheduler(clock);
        KeyPairProvider aliceKeys = new KeyPairProvider();
        KeyPairProvider legacyKeys = new KeyPairProvider();

        FakeTransport.Network net = new FakeTransport.Network(clock, 2L);
        FakeTransport aliceTransport = net.createEndpoint("alice");
        FakeTransport legacyTransport = net.createEndpoint("legacy");
        PeerHandle legacyHandle = new PeerHandle("legacy");

        AtomicInteger legacyConnectCount = new AtomicInteger(0);
        AtomicInteger legacyReceivedCapCount = new AtomicInteger(0);
        AtomicInteger legacyReceivedConnReqCount = new AtomicInteger(0);
        AtomicReference<NoiseSession> legacyNoiseRef = new AtomicReference<>();

        ConnectionSessionManager alice = new ConnectionSessionManager(
                aliceTransport, scheduler, clock, aliceKeys, new MemoryContactStore(),
                () -> new FramePayloads.Profile("Alice", 0, ""),
                new RequestRateLimiter(clock),
                Capabilities.defaultV1_1());

        aliceTransport.setListener(new Transport.Listener() {
            @Override public void onStateChanged(@NonNull TransportState state) {}
            @Override public void onSighting(@NonNull PeerSighting sighting) {}
            @Override public void onLinkEvent(@NonNull LinkEvent event) { alice.onLinkEvent(event); }
            @Override public void onFrame(@NonNull LinkId linkId, @NonNull byte[] frame) { alice.onFrame(linkId, frame); }
        });

        // Simulate a v1.0.0 peer: drops 0x0A BEFORE decryptWithAd() (leaving Noise nonce unchanged).
        legacyTransport.setListener(new Transport.Listener() {
            @Override public void onStateChanged(@NonNull TransportState state) {}
            @Override public void onSighting(@NonNull PeerSighting sighting) {}

            @Override
            public void onLinkEvent(@NonNull LinkEvent event) {
                if (event.getType() == LinkEvent.Type.CONNECTED) {
                    legacyConnectCount.incrementAndGet();
                    legacyNoiseRef.set(NoiseSession.create(false, legacyKeys).requireValue());
                } else if (legacyNoiseRef.get() != null) {
                    legacyNoiseRef.get().destroy();
                    legacyNoiseRef.set(null);
                }
            }

            @Override
            public void onFrame(@NonNull LinkId linkId, @NonNull byte[] rawFrame) {
                NoiseSession ns = legacyNoiseRef.get();
                if (ns == null) return;
                if (!ns.isEstablished()) {
                    Frame f = FrameCodec.decode(rawFrame).requireValue();
                    NoiseSession.HandshakeStepResult step =
                            ns.onInboundHandshake(f.getPayload()).requireValue();
                    if (step.getOutboundHandshakePayload() != null) {
                        byte[] encoded = FrameCodec.encode(
                                Frame.v1(FrameType.HANDSHAKE, step.getOutboundHandshakePayload()))
                                .requireValue();
                        legacyTransport.send(linkId, encoded, r -> {});
                    }
                    return;
                }
                // Match v1.0.0 behavior: FrameCodec.decode() runs BEFORE decryptWithAd()!
                Outcome<Frame> decoded = FrameCodec.decode(rawFrame);
                if (decoded.isSuccess() && decoded.requireValue().getType() == FrameType.CAPABILITIES) {
                    legacyReceivedCapCount.incrementAndGet();
                    // Dropped without calling decryptWithAd()!
                    return;
                }
                Outcome<Frame> opened = ns.openFrame(rawFrame);
                assertTrue("Legacy Noise nonce must stay synchronized on fallback link",
                        opened.isSuccess());
                if (opened.requireValue().getType() == FrameType.CONN_REQUEST) {
                    legacyReceivedConnReqCount.incrementAndGet();
                }
            }
        });

        alice.sendConnectionRequest(legacyHandle, ProximityBucket.NEAR, "Nearby user #1");
        assertEquals(1, legacyConnectCount.get());
        assertEquals(1, legacyReceivedCapCount.get());
        assertEquals(0, legacyReceivedConnReqCount.get());

        // Advance past NEGOTIATION_TIMEOUT_MS -> triggers fresh-link Option A fallback.
        scheduler.advanceAndRun(ProtocolConstants.NEGOTIATION_TIMEOUT_MS + 100);

        assertEquals(2, legacyConnectCount.get());
        assertEquals(1, legacyReceivedCapCount.get()); // NOT sent on second link
        assertEquals(1, legacyReceivedConnReqCount.get()); // Decrypted cleanly with nonce 0!
        Capabilities.SessionCapabilities sc = alice.getSessionCapabilities(legacyKeys.pub);
        assertNotNull(sc);
        assertTrue(sc.isLegacyFallback());
    }

    @Test
    public void duplicateCapabilitiesFramePostEstablishmentClosesLink() throws Exception {
        VirtualClock clock = new VirtualClock();
        VirtualScheduler scheduler = new VirtualScheduler(clock);
        KeyPairProvider aliceKeys = new KeyPairProvider();
        KeyPairProvider peerKeys = new KeyPairProvider();

        FakeTransport.Network net = new FakeTransport.Network(clock, 3L);
        FakeTransport aliceTransport = net.createEndpoint("alice");
        FakeTransport peerTransport = net.createEndpoint("peer");
        PeerHandle peerHandle = new PeerHandle("peer");

        AtomicReference<ErrorCode> aliceErr = new AtomicReference<>();
        AtomicReference<NoiseSession> peerNoiseRef = new AtomicReference<>();

        ConnectionSessionManager alice = new ConnectionSessionManager(
                aliceTransport, scheduler, clock, aliceKeys, new MemoryContactStore(),
                () -> new FramePayloads.Profile("Alice", 0, ""),
                new RequestRateLimiter(clock),
                Capabilities.defaultV1_1());
        alice.setListener(new ConnectionSessionManager.Listener() {
            @Override public void onPendingRequestsChanged(@NonNull List<PendingRequest> requests) {}
            @Override public void onEstablishedLinksChanged(@NonNull Map<String, LinkId> links) {}
            @Override public void onConnectionError(@NonNull ErrorCode error) { aliceErr.set(error); }
        });
        aliceTransport.setListener(new Transport.Listener() {
            @Override public void onStateChanged(@NonNull TransportState state) {}
            @Override public void onSighting(@NonNull PeerSighting sighting) {}
            @Override public void onLinkEvent(@NonNull LinkEvent event) { alice.onLinkEvent(event); }
            @Override public void onFrame(@NonNull LinkId linkId, @NonNull byte[] frame) { alice.onFrame(linkId, frame); }
        });

        peerTransport.setListener(new Transport.Listener() {
            @Override public void onStateChanged(@NonNull TransportState state) {}
            @Override public void onSighting(@NonNull PeerSighting sighting) {}

            @Override
            public void onLinkEvent(@NonNull LinkEvent event) {
                if (event.getType() == LinkEvent.Type.CONNECTED) {
                    peerNoiseRef.set(NoiseSession.create(false, peerKeys).requireValue());
                } else if (peerNoiseRef.get() != null) {
                    peerNoiseRef.get().destroy();
                    peerNoiseRef.set(null);
                }
            }

            @Override
            public void onFrame(@NonNull LinkId linkId, @NonNull byte[] rawFrame) {
                NoiseSession ns = peerNoiseRef.get();
                if (ns == null) return;
                if (!ns.isEstablished()) {
                    Frame f = FrameCodec.decode(rawFrame).requireValue();
                    NoiseSession.HandshakeStepResult step =
                            ns.onInboundHandshake(f.getPayload()).requireValue();
                    if (step.getOutboundHandshakePayload() != null) {
                        byte[] encoded = FrameCodec.encode(
                                Frame.v1(FrameType.HANDSHAKE, step.getOutboundHandshakePayload()))
                                .requireValue();
                        peerTransport.send(linkId, encoded, r -> {});
                    }
                    if (step.isComplete()) {
                        byte[] caps = Capabilities.encode(Capabilities.defaultV1_1()).requireValue();
                        byte[] sealed1 = ns.sealFrame(FrameType.CAPABILITIES, caps).requireValue();
                        peerTransport.send(linkId, sealed1, r -> {});
                    }
                    return;
                }
                Outcome<Frame> opened = ns.openFrame(rawFrame);
                if (opened.isSuccess() && opened.requireValue().getType() == FrameType.CAPABILITIES) {
                    // Post-negotiation: inject an unsolicited second CAPABILITIES frame.
                    byte[] caps = Capabilities.encode(Capabilities.defaultV1_1()).requireValue();
                    byte[] sealed2 = ns.sealFrame(FrameType.CAPABILITIES, caps).requireValue();
                    peerTransport.send(linkId, sealed2, r -> {});
                }
            }
        });

        alice.sendConnectionRequest(peerHandle, ProximityBucket.NEAR, "Nearby user #1");
        assertEquals(ErrorCode.FRAME_INVALID, aliceErr.get());
        assertEquals(0, alice.activeLinkCount());
        assertNull(alice.getSessionCapabilities(peerKeys.pub));
    }
}
