package com.nearo.app.messaging.chat;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.crypto.Fingerprint;
import com.nearo.app.data.repo.RoomChatRepository;
import com.nearo.app.domain.connections.RequestRateLimiter;
import com.nearo.app.domain.discovery.ProximityBucket;
import com.nearo.app.domain.model.BlockedKey;
import com.nearo.app.domain.model.Contact;
import com.nearo.app.domain.model.Message;
import com.nearo.app.domain.model.MessageDirection;
import com.nearo.app.domain.model.MessageState;
import com.nearo.app.domain.model.PendingRequest;
import com.nearo.app.domain.model.TrustState;
import com.nearo.app.messaging.frame.Frame;
import com.nearo.app.messaging.frame.FramePayloads;
import com.nearo.app.messaging.frame.FrameType;
import com.nearo.app.messaging.session.ConnectionSessionManager;
import com.nearo.app.messaging.session.ContactStore;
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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Delayed;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class ChatManagerFakeTransportTest {

    private static final class VirtualClock implements Clock {
        long nowMs = 5_000_000L;
        @Override public long currentTimeMillis() { return nowMs; }
        @Override public long monotonicMillis() { return nowMs; }
    }

    private static final class ImmediateExecutor implements ScheduledExecutorService {
        @Override public void execute(Runnable command) { command.run(); }
        @Override public void shutdown() {}
        @Override public List<Runnable> shutdownNow() { return List.of(); }
        @Override public boolean isShutdown() { return false; }
        @Override public boolean isTerminated() { return false; }
        @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return true; }
        @Override public <T> Future<T> submit(Callable<T> task) { throw new UnsupportedOperationException(); }
        @Override public <T> Future<T> submit(Runnable task, T result) { throw new UnsupportedOperationException(); }
        @Override public Future<?> submit(Runnable task) { throw new UnsupportedOperationException(); }
        @Override public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks) { throw new UnsupportedOperationException(); }
        @Override public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks, long timeout, TimeUnit unit) { throw new UnsupportedOperationException(); }
        @Override public <T> T invokeAny(Collection<? extends Callable<T>> tasks) { throw new UnsupportedOperationException(); }
        @Override public <T> T invokeAny(Collection<? extends Callable<T>> tasks, long timeout, TimeUnit unit) { throw new UnsupportedOperationException(); }
        @Override public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
            return new NoopScheduledFuture<>();
        }
        @Override public <V> ScheduledFuture<V> schedule(Callable<V> callable, long delay, TimeUnit unit) { throw new UnsupportedOperationException(); }
        @Override public ScheduledFuture<?> scheduleAtFixedRate(Runnable command, long initialDelay, long period, TimeUnit unit) { throw new UnsupportedOperationException(); }
        @Override public ScheduledFuture<?> scheduleWithFixedDelay(Runnable command, long initialDelay, long delay, TimeUnit unit) { throw new UnsupportedOperationException(); }

        private static final class NoopScheduledFuture<V> implements ScheduledFuture<V> {
            @Override public long getDelay(TimeUnit unit) { return 0; }
            @Override public int compareTo(Delayed o) { return 0; }
            @Override public boolean cancel(boolean mayInterruptIfRunning) { return true; }
            @Override public boolean isCancelled() { return false; }
            @Override public boolean isDone() { return false; }
            @Override public V get() { return null; }
            @Override public V get(long timeout, TimeUnit unit) { return null; }
        }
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
        @NonNull @Override public Contact upsertAcceptedContact(
                @NonNull byte[] publicKey, @NonNull String displayName, int avatarId,
                @NonNull String bio, @NonNull TrustState defaultTrustState, long nowMs) {
            String hex = Hex.encode(publicKey);
            Contact prev = contacts.get(hex);
            Contact c = new Contact(
                    prev != null ? prev.getId() : nextId++,
                    publicKey,
                    Fingerprint.safetyNumber(publicKey),
                    displayName,
                    avatarId,
                    bio,
                    prev != null ? prev.getTrustState() : defaultTrustState,
                    blocked.contains(hex),
                    prev != null ? prev.getCreatedAt() : nowMs,
                    nowMs);
            contacts.put(hex, c);
            return c;
        }
        @Override public void markVerified(@NonNull byte[] publicKey) {}
        @Override public void setBlocked(@NonNull byte[] publicKey, boolean b, long nowMs) {
            if (b) blocked.add(Hex.encode(publicKey)); else blocked.remove(Hex.encode(publicKey));
        }
        @Override public void deleteContact(long contactId) {}
    }

    private static final class InMemoryMessageStore implements MessageStore {
        final Map<String, List<Message>> messagesByPeer = new HashMap<>();
        final Map<String, String> ownerById = new HashMap<>();
        final Map<String, Long> outSeq = new HashMap<>();
        final Map<String, Long> inSeq = new HashMap<>();
        @Nullable String activePeerHex = null;

        @Override
        public long allocateNextOutgoingSeq(@NonNull byte[] peerPublicKey) {
            String hex = Hex.encode(peerPublicKey);
            long next = outSeq.getOrDefault(hex, 0L) + 1L;
            outSeq.put(hex, next);
            return next;
        }

        @Override
        public long getMaxInboundSeq(@NonNull byte[] peerPublicKey) {
            return inSeq.getOrDefault(Hex.encode(peerPublicKey), 0L);
        }

        @Nullable
        @Override
        public Message findMessage(@NonNull String messageIdHex) {
            String hex = ownerById.get(messageIdHex);
            return hex != null ? findInList(messagesByPeer.get(hex), messageIdHex) : null;
        }

        @Nullable
        @Override
        public Message findMessageForPeer(@NonNull byte[] peerPublicKey, @NonNull String messageIdHex) {
            String hex = Hex.encode(peerPublicKey);
            if (!hex.equals(ownerById.get(messageIdHex))) {
                return null;
            }
            return findInList(messagesByPeer.get(hex), messageIdHex);
        }

        @Override
        public void saveOutgoingMessage(@NonNull byte[] peerPublicKey, @NonNull Message message) {
            String hex = Hex.encode(peerPublicKey);
            List<Message> list = messagesByPeer.computeIfAbsent(hex, k -> new ArrayList<>());
            list.add(message);
            sortInPlace(list);
            ownerById.put(message.getId(), hex);
        }

        @Override
        public void updateOutgoingState(
                @NonNull byte[] peerPublicKey,
                @NonNull String messageIdHex,
                @NonNull MessageState state) {
            Message existing = findMessageForPeer(peerPublicKey, messageIdHex);
            if (existing != null) {
                updateOutgoingDelivery(
                        peerPublicKey, messageIdHex, state,
                        existing.getRetryCount(), existing.getNextRetryAt());
            }
        }

        @Override
        public void updateOutgoingDelivery(
                @NonNull byte[] peerPublicKey,
                @NonNull String messageIdHex,
                @NonNull MessageState state,
                int retryCount,
                long nextRetryAt) {
            String hex = Hex.encode(peerPublicKey);
            List<Message> list = messagesByPeer.get(hex);
            if (list == null) return;
            for (int i = 0; i < list.size(); i++) {
                Message m = list.get(i);
                if (m.getId().equals(messageIdHex)) {
                    if (m.getState() == MessageState.DELIVERED) return;
                    list.set(i, new Message(
                            m.getId(), m.getConversationId(), m.getDirection(), m.getSeq(),
                            m.getBody(), m.getSentAt(), m.getReceivedAt(), state,
                            retryCount, nextRetryAt));
                    return;
                }
            }
        }

        @Override
        public void reconcileInterruptedSending() {}

        @NonNull
        @Override
        public List<Message> getPendingOutgoingForPeer(@NonNull byte[] peerPublicKey) {
            return List.of();
        }

        @NonNull
        @Override
        public List<byte[]> getPeersWithPendingOutgoing() {
            return List.of();
        }

        @Override
        public boolean saveIncomingMessage(
                @NonNull byte[] peerPublicKey,
                @NonNull Message message,
                boolean incrementUnread) {
            if (ownerById.containsKey(message.getId())) {
                return false;
            }
            String hex = Hex.encode(peerPublicKey);
            List<Message> list = messagesByPeer.computeIfAbsent(hex, k -> new ArrayList<>());
            list.add(message);
            sortInPlace(list);
            ownerById.put(message.getId(), hex);
            inSeq.put(hex, Math.max(inSeq.getOrDefault(hex, 0L), message.getSeq()));
            return true;
        }

        @Override
        public boolean isConversationActive(@NonNull byte[] peerPublicKey) {
            return Hex.encode(peerPublicKey).equals(activePeerHex);
        }

        @NonNull
        @Override
        public List<Message> getMessagesForPeer(@NonNull byte[] peerPublicKey) {
            List<Message> list = messagesByPeer.get(Hex.encode(peerPublicKey));
            return list != null ? new ArrayList<>(list) : List.of();
        }

        private static Message findInList(List<Message> list, String id) {
            if (list == null) return null;
            for (Message m : list) {
                if (m.getId().equals(id)) return m;
            }
            return null;
        }

        private static void sortInPlace(List<Message> list) {
            List<Message> merged = RoomChatRepository.mergeByStreamSeqAndLocalTime(list);
            list.clear();
            list.addAll(merged);
        }
    }

    private static final class PeerNode {
        final byte[] priv = new byte[32];
        final byte[] pub = new byte[32];
        final FakeTransport transport;
        final InMemoryContactStore contactStore = new InMemoryContactStore();
        final InMemoryMessageStore messageStore = new InMemoryMessageStore();
        final ConnectionSessionManager sessionMgr;
        final ChatManager chatMgr;
        final List<PendingRequest> requests = new ArrayList<>();

        PeerNode(String nodeId, FakeTransport.Network network, VirtualClock clock, ImmediateExecutor exec) {
            try {
                DHState dh = Noise.createDH("25519");
                dh.generateKeyPair();
                dh.getPrivateKey(priv, 0);
                dh.getPublicKey(pub, 0);
                dh.destroy();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            this.transport = network.createEndpoint(nodeId);
            this.sessionMgr = new ConnectionSessionManager(
                    transport,
                    exec,
                    clock,
                    state -> {
                        state.getLocalKeyPair().setPrivateKey(priv, 0);
                        return Outcome.success(null);
                    },
                    contactStore,
                    () -> new FramePayloads.Profile(nodeId, 0, "Bio " + nodeId),
                    new RequestRateLimiter(clock));
            this.sessionMgr.addListener(new ConnectionSessionManager.Listener() {
                @Override public void onPendingRequestsChanged(@NonNull List<PendingRequest> reqs) {
                    requests.clear();
                    requests.addAll(reqs);
                }
                @Override public void onEstablishedLinksChanged(@NonNull Map<String, LinkId> map) {}
                @Override public void onConnectionError(@NonNull ErrorCode error) {}
            });
            this.transport.setListener(new Transport.Listener() {
                @Override public void onSighting(@NonNull PeerSighting sighting) {}
                @Override public void onLinkEvent(@NonNull LinkEvent event) { sessionMgr.onLinkEvent(event); }
                @Override public void onFrame(@NonNull LinkId link, @NonNull byte[] frame) { sessionMgr.onFrame(link, frame); }
                @Override public void onStateChanged(@NonNull TransportState state) {}
            });
            this.chatMgr = new ChatManager(sessionMgr, contactStore, messageStore, exec, clock);
        }
    }

    private static void connectAndAccept(PeerNode alice, PeerNode bob) {
        alice.sessionMgr.sendConnectionRequest(new PeerHandle("Bob"), ProximityBucket.NEAR, "Nearby user #1");
        assertEquals(1, bob.requests.size());
        bob.sessionMgr.acceptRequest(bob.requests.get(0).getRequestIdHex());
        assertNotNull(alice.contactStore.findByPublicKey(bob.pub));
        assertNotNull(bob.contactStore.findByPublicKey(alice.pub));
    }

    @Test
    public void roundTrip_sanitizesDeliveredMessageAndMarksDelivered() {
        VirtualClock clock = new VirtualClock();
        FakeTransport.Network network = new FakeTransport.Network(clock, 11L);
        ImmediateExecutor exec = new ImmediateExecutor();
        PeerNode alice = new PeerNode("Alice", network, clock, exec);
        PeerNode bob = new PeerNode("Bob", network, clock, exec);

        connectAndAccept(alice, bob);

        AtomicReference<Outcome<Message>> out = new AtomicReference<>();
        alice.chatMgr.sendMessage(bob.pub, "Hello\u202E Bob!\n", out::set);
        assertTrue(out.get().isSuccess());

        List<Message> aliceMsgs = alice.messageStore.getMessagesForPeer(bob.pub);
        List<Message> bobMsgs = bob.messageStore.getMessagesForPeer(alice.pub);
        assertEquals(1, aliceMsgs.size());
        assertEquals(1, bobMsgs.size());
        assertEquals(MessageState.DELIVERED, aliceMsgs.get(0).getState());
        assertEquals("Hello Bob!", bobMsgs.get(0).getBody());
    }

    @Test
    public void offlineSend_queuesMessageUntilConnectedAndRetriesToDelivered() {
        VirtualClock clock = new VirtualClock();
        FakeTransport.Network network = new FakeTransport.Network(clock, 22L);
        ImmediateExecutor exec = new ImmediateExecutor();
        PeerNode alice = new PeerNode("Alice", network, clock, exec);
        PeerNode bob = new PeerNode("Bob", network, clock, exec);

        // Make Alice and Bob known contacts without an active link yet
        alice.contactStore.upsertAcceptedContact(bob.pub, "Bob", 0, "", TrustState.UNVERIFIED, clock.nowMs);
        bob.contactStore.upsertAcceptedContact(alice.pub, "Alice", 0, "", TrustState.UNVERIFIED, clock.nowMs);

        alice.chatMgr.sendMessage(bob.pub, "Offline hello", null);
        List<Message> queued = alice.messageStore.getMessagesForPeer(bob.pub);
        assertEquals(1, queued.size());
        assertEquals(MessageState.QUEUED, queued.get(0).getState());

        // Reconnect and retry queued message
        alice.transport.connect(new PeerHandle("Bob"), r -> {});
        alice.chatMgr.retryMessage(bob.pub, queued.get(0).getId(), null);

        List<Message> after = alice.messageStore.getMessagesForPeer(bob.pub);
        assertEquals(MessageState.DELIVERED, after.get(0).getState());
        assertEquals(1, bob.messageStore.getMessagesForPeer(alice.pub).size());
    }

    @Test
    public void fakeTransportFaults_duplicateAndReorderAndAckLossAndDisconnectMidSend() {
        VirtualClock clock = new VirtualClock();
        FakeTransport.Network network = new FakeTransport.Network(clock, 33L);
        ImmediateExecutor exec = new ImmediateExecutor();
        PeerNode alice = new PeerNode("Alice", network, clock, exec);
        PeerNode bob = new PeerNode("Bob", network, clock, exec);

        connectAndAccept(alice, bob);

        // 1. Wire-level duplicate delivery rejected by Noise AEAD before storage; no duplicate row.
        alice.transport.setFaultConfig(new FakeTransport.FaultConfig(0.0, 1.0, 0.0, 0, null));
        alice.chatMgr.sendMessage(bob.pub, "Dup check", null);
        assertEquals(1, bob.messageStore.getMessagesForPeer(alice.pub).size());

        // Re-connect cleanly if Noise rejected duplicate ciphertext nonce on link
        alice.transport.setFaultConfig(FakeTransport.FaultConfig.reliable());
        if (!alice.sessionMgr.isAcceptedLinkActive(bob.pub)) {
            alice.transport.connect(new PeerHandle("Bob"), r -> {});
        }

        // 2. ACK loss + disconnect/reconnect + manual retry recovery (triggers dedup + ACK resend)
        bob.transport.setFaultConfig(new FakeTransport.FaultConfig(1.0, 0.0, 0.0, 0, null));
        alice.chatMgr.sendMessage(bob.pub, "Ack dropped", null);
        List<Message> aliceMsgs = alice.messageStore.getMessagesForPeer(bob.pub);
        Message second = aliceMsgs.get(1);
        assertEquals(MessageState.SENT, second.getState());

        // Re-establish clean Noise link (Noise stream cipher drops require a fresh link on retry)
        alice.transport.disconnect(alice.sessionMgr.isAcceptedLinkActive(bob.pub)
                ? aliceLinkFor(alice, bob) : new LinkId("none"));
        bob.transport.setFaultConfig(FakeTransport.FaultConfig.reliable());
        alice.transport.connect(new PeerHandle("Bob"), r -> {});
        alice.chatMgr.retryMessage(bob.pub, second.getId(), null);
        assertEquals(MessageState.DELIVERED, alice.messageStore.findMessage(second.getId()).getState());
        assertEquals(2, bob.messageStore.getMessagesForPeer(alice.pub).size());
        assertTrue(bob.chatMgr.getRejectedDuplicateCount() >= 1);

        // 3. Disconnect mid-send marks FAILED, retry after reconnect delivers
        alice.transport.setFaultConfig(new FakeTransport.FaultConfig(0.0, 0.0, 0.0, 1, null));
        AtomicReference<Outcome<Message>> failOut = new AtomicReference<>();
        alice.chatMgr.sendMessage(bob.pub, "Mid-send drop", failOut::set);
        assertTrue(failOut.get().isFailure());
        List<Message> msgsAfterFail = alice.messageStore.getMessagesForPeer(bob.pub);
        Message failedMsg = msgsAfterFail.get(2);
        assertEquals(MessageState.FAILED, failedMsg.getState());

        alice.transport.setFaultConfig(FakeTransport.FaultConfig.reliable());
        alice.transport.connect(new PeerHandle("Bob"), r -> {});
        alice.chatMgr.retryMessage(bob.pub, failedMsg.getId(), null);
        assertEquals(MessageState.DELIVERED, alice.messageStore.findMessage(failedMsg.getId()).getState());
        assertEquals(3, bob.messageStore.getMessagesForPeer(alice.pub).size());
    }

    @Test
    public void reorderedSequence_isAcceptedWithinWindowAndSortedBySeq() {
        VirtualClock clock = new VirtualClock();
        FakeTransport.Network network = new FakeTransport.Network(clock, 37L);
        ImmediateExecutor exec = new ImmediateExecutor();
        PeerNode alice = new PeerNode("Alice", network, clock, exec);
        PeerNode bob = new PeerNode("Bob", network, clock, exec);

        connectAndAccept(alice, bob);

        byte[] id2 = new byte[16];
        id2[0] = 2;
        byte[] id1 = new byte[16];
        id1[0] = 1;
        byte[] p2 = FramePayloads.encodeMessage(
                new FramePayloads.Message(id2, 2L, clock.nowMs, "Second")).requireValue();
        byte[] p1 = FramePayloads.encodeMessage(
                new FramePayloads.Message(id1, 1L, clock.nowMs, "First")).requireValue();

        alice.sessionMgr.sendEncryptedFrame(bob.pub, FrameType.MESSAGE, p2, r -> {});
        alice.sessionMgr.sendEncryptedFrame(bob.pub, FrameType.MESSAGE, p1, r -> {});

        List<Message> stored = bob.messageStore.getMessagesForPeer(alice.pub);
        assertEquals(2, stored.size());
        assertEquals("First", stored.get(0).getBody());
        assertEquals("Second", stored.get(1).getBody());
    }

    private static LinkId aliceLinkFor(PeerNode alice, PeerNode bob) {
        AtomicReference<LinkId> ref = new AtomicReference<>();
        ConnectionSessionManager.Listener capture = new ConnectionSessionManager.Listener() {
            @Override public void onPendingRequestsChanged(@NonNull List<PendingRequest> r) {}
            @Override public void onEstablishedLinksChanged(@NonNull Map<String, LinkId> map) {
                ref.set(map.get(Hex.encode(bob.pub)));
            }
            @Override public void onConnectionError(@NonNull ErrorCode error) {}
        };
        alice.sessionMgr.addListener(capture);
        alice.sessionMgr.removeListener(capture);
        return ref.get();
    }

    @Test
    public void replayProtection_blocksReplayedAndMalformedAndOutOfWindowMessages() {
        VirtualClock clock = new VirtualClock();
        FakeTransport.Network network = new FakeTransport.Network(clock, 44L);
        ImmediateExecutor exec = new ImmediateExecutor();
        PeerNode alice = new PeerNode("Alice", network, clock, exec);
        PeerNode bob = new PeerNode("Bob", network, clock, exec);

        connectAndAccept(alice, bob);

        // Simulate receiving seq=70 then seq=2 (outside 64 window [7..70])
        byte[] id70 = new byte[16];
        id70[0] = 70;
        byte[] id2 = new byte[16];
        id2[0] = 2;
        byte[] p70 = FramePayloads.encodeMessage(new FramePayloads.Message(id70, 70L, clock.nowMs, "Seventy")).requireValue();
        byte[] p2 = FramePayloads.encodeMessage(new FramePayloads.Message(id2, 2L, clock.nowMs, "Old")).requireValue();

        ConnectionSessionManager.Listener bobListener = new ConnectionSessionManager.Listener() {
            @Override public void onPendingRequestsChanged(@NonNull List<PendingRequest> r) {}
            @Override public void onEstablishedLinksChanged(@NonNull Map<String, LinkId> m) {}
            @Override public void onConnectionError(@NonNull ErrorCode error) {}
        };
        // Deliver directly via ChatManager listener hook by simulating encrypted app frames via linkId
        alice.sessionMgr.sendEncryptedFrame(bob.pub, FrameType.MESSAGE, p70, r -> {});
        alice.sessionMgr.sendEncryptedFrame(bob.pub, FrameType.MESSAGE, p2, r -> {});
        // Duplicate seq with a brand new messageId
        byte[] id70DupSeq = new byte[16];
        id70DupSeq[0] = 71;
        byte[] p70Dup = FramePayloads.encodeMessage(new FramePayloads.Message(id70DupSeq, 70L, clock.nowMs, "DupSeq")).requireValue();
        alice.sessionMgr.sendEncryptedFrame(bob.pub, FrameType.MESSAGE, p70Dup, r -> {});

        // Malformed message payload
        alice.sessionMgr.sendEncryptedFrame(bob.pub, FrameType.MESSAGE, new byte[]{1, 2, 3}, r -> {});

        List<Message> stored = bob.messageStore.getMessagesForPeer(alice.pub);
        assertEquals(1, stored.size());
        assertEquals("Seventy", stored.get(0).getBody());
        assertEquals(1, bob.chatMgr.getRejectedOutOfWindowCount());
        assertEquals(1, bob.chatMgr.getRejectedDuplicateCount());
        assertEquals(1, bob.chatMgr.getRejectedMalformedCount());
    }

    @Test
    public void streamMerge_preservesSenderAndReceiverSeqOrderAcrossTimeInterleaving() {
        List<Message> raw = List.of(
                new Message("o2", 1, MessageDirection.OUT, 2, "O2", 20, 20, MessageState.DELIVERED, 0, 0),
                new Message("i2", 1, MessageDirection.IN, 2, "I2", 15, 25, MessageState.DELIVERED, 0, 0),
                new Message("o1", 1, MessageDirection.OUT, 1, "O1", 10, 10, MessageState.DELIVERED, 0, 0),
                new Message("i1", 1, MessageDirection.IN, 1, "I1", 12, 30, MessageState.DELIVERED, 0, 0)
        );
        List<Message> sorted = RoomChatRepository.mergeByStreamSeqAndLocalTime(raw);
        assertEquals(List.of("o1", "o2", "i1", "i2"),
                List.of(sorted.get(0).getId(), sorted.get(1).getId(),
                        sorted.get(2).getId(), sorted.get(3).getId()));
    }
}
