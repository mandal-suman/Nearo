package com.nearo.app.messaging.outbox;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.crypto.Fingerprint;
import com.nearo.app.data.repo.RoomChatRepository;
import com.nearo.app.domain.connections.RequestRateLimiter;
import com.nearo.app.domain.discovery.ProximityBucket;
import com.nearo.app.domain.model.Contact;
import com.nearo.app.domain.model.Message;
import com.nearo.app.domain.model.MessageDirection;
import com.nearo.app.domain.model.MessageState;
import com.nearo.app.domain.model.PendingRequest;
import com.nearo.app.domain.model.TrustState;
import com.nearo.app.messaging.chat.ChatManager;
import com.nearo.app.messaging.chat.MessageStore;
import com.nearo.app.messaging.frame.FramePayloads;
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
import java.util.Collection;
import java.util.Comparator;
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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class OutboxManagerTest {

    private static final class VirtualClock implements Clock {
        long nowMs = 10_000_000L;
        @Override public long currentTimeMillis() { return nowMs; }
        @Override public long monotonicMillis() { return nowMs; }
    }

    private static final class ImmediateExecutor implements ScheduledExecutorService {
        private final java.util.ArrayDeque<Runnable> queue = new java.util.ArrayDeque<>();
        private boolean running = false;

        @Override public void execute(Runnable command) {
            queue.addLast(command);
            if (running) {
                return;
            }
            running = true;
            try {
                while (!queue.isEmpty()) {
                    Runnable next = queue.pollFirst();
                    if (next != null) {
                        next.run();
                    }
                }
            } finally {
                running = false;
            }
        }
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

        @Override public long allocateNextOutgoingSeq(@NonNull byte[] peerPublicKey) {
            String hex = Hex.encode(peerPublicKey);
            long next = outSeq.getOrDefault(hex, 0L) + 1L;
            outSeq.put(hex, next);
            return next;
        }

        @Override public long getMaxInboundSeq(@NonNull byte[] peerPublicKey) {
            return inSeq.getOrDefault(Hex.encode(peerPublicKey), 0L);
        }

        @Nullable @Override public Message findMessage(@NonNull String messageIdHex) {
            String hex = ownerById.get(messageIdHex);
            return hex != null ? findInList(messagesByPeer.get(hex), messageIdHex) : null;
        }

        @Nullable @Override public Message findMessageForPeer(@NonNull byte[] peerPublicKey, @NonNull String messageIdHex) {
            String hex = Hex.encode(peerPublicKey);
            if (!hex.equals(ownerById.get(messageIdHex))) return null;
            return findInList(messagesByPeer.get(hex), messageIdHex);
        }

        @Override public void saveOutgoingMessage(@NonNull byte[] peerPublicKey, @NonNull Message message) {
            String hex = Hex.encode(peerPublicKey);
            List<Message> list = messagesByPeer.computeIfAbsent(hex, k -> new ArrayList<>());
            list.add(message);
            sortInPlace(list);
            ownerById.put(message.getId(), hex);
            outSeq.put(hex, Math.max(outSeq.getOrDefault(hex, 0L), message.getSeq()));
        }

        @Override public void updateOutgoingState(@NonNull byte[] peerPublicKey, @NonNull String messageIdHex, @NonNull MessageState state) {
            Message existing = findMessageForPeer(peerPublicKey, messageIdHex);
            if (existing != null) {
                updateOutgoingDelivery(peerPublicKey, messageIdHex, state, existing.getRetryCount(), existing.getNextRetryAt());
            }
        }

        @Override public void updateOutgoingDelivery(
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
                if (m.getId().equals(messageIdHex) && m.getDirection() == MessageDirection.OUT) {
                    if (m.getState() == MessageState.DELIVERED) return;
                    list.set(i, new Message(
                            m.getId(), m.getConversationId(), m.getDirection(), m.getSeq(),
                            m.getBody(), m.getSentAt(), m.getReceivedAt(), state,
                            retryCount, nextRetryAt));
                    return;
                }
            }
        }

        @Override public void reconcileInterruptedSending() {
            for (List<Message> list : messagesByPeer.values()) {
                for (int i = 0; i < list.size(); i++) {
                    Message m = list.get(i);
                    if (m.getDirection() == MessageDirection.OUT && m.getState() == MessageState.SENDING) {
                        list.set(i, new Message(
                                m.getId(), m.getConversationId(), m.getDirection(), m.getSeq(),
                                m.getBody(), m.getSentAt(), m.getReceivedAt(), MessageState.QUEUED,
                                m.getRetryCount(), 0L));
                    }
                }
            }
        }

        @NonNull @Override public List<Message> getPendingOutgoingForPeer(@NonNull byte[] peerPublicKey) {
            List<Message> list = messagesByPeer.get(Hex.encode(peerPublicKey));
            List<Message> out = new ArrayList<>();
            if (list != null) {
                for (Message m : list) {
                    if (m.getDirection() == MessageDirection.OUT && (m.getState() == MessageState.QUEUED
                            || m.getState() == MessageState.SENDING || m.getState() == MessageState.SENT)) {
                        out.add(m);
                    }
                }
            }
            out.sort(Comparator.comparingLong(Message::getSeq));
            return out;
        }

        @NonNull @Override public List<byte[]> getPeersWithPendingOutgoing() {
            List<byte[]> peers = new ArrayList<>();
            for (Map.Entry<String, List<Message>> e : messagesByPeer.entrySet()) {
                for (Message m : e.getValue()) {
                    if (m.getDirection() == MessageDirection.OUT && (m.getState() == MessageState.QUEUED
                            || m.getState() == MessageState.SENDING || m.getState() == MessageState.SENT)) {
                        peers.add(Hex.decodeOrNull(e.getKey()));
                        break;
                    }
                }
            }
            return peers;
        }

        @Override public boolean saveIncomingMessage(@NonNull byte[] peerPublicKey, @NonNull Message message, boolean incrementUnread) {
            if (ownerById.containsKey(message.getId())) return false;
            String hex = Hex.encode(peerPublicKey);
            List<Message> list = messagesByPeer.computeIfAbsent(hex, k -> new ArrayList<>());
            list.add(message);
            sortInPlace(list);
            ownerById.put(message.getId(), hex);
            inSeq.put(hex, Math.max(inSeq.getOrDefault(hex, 0L), message.getSeq()));
            return true;
        }

        @Override public boolean isConversationActive(@NonNull byte[] peerPublicKey) { return true; }

        @NonNull @Override public List<Message> getMessagesForPeer(@NonNull byte[] peerPublicKey) {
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
        final OutboxManager outboxMgr;
        final List<PendingRequest> requests = new ArrayList<>();
        @Nullable LinkId activeLinkId;

        PeerNode(
                String nodeId,
                FakeTransport.Network network,
                VirtualClock clock,
                ImmediateExecutor exec,
                RetryPolicy policy) {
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
                    transport, exec, clock,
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
                @Override public void onEstablishedLinksChanged(@NonNull Map<String, LinkId> map) {
                    activeLinkId = map.isEmpty() ? null : map.values().iterator().next();
                }
                @Override public void onConnectionError(@NonNull ErrorCode error) {}
            });
            this.transport.setListener(new Transport.Listener() {
                @Override public void onSighting(@NonNull PeerSighting sighting) {}
                @Override public void onLinkEvent(@NonNull LinkEvent event) { sessionMgr.onLinkEvent(event); }
                @Override public void onFrame(@NonNull LinkId link, @NonNull byte[] frame) { sessionMgr.onFrame(link, frame); }
                @Override public void onStateChanged(@NonNull TransportState state) {}
            });
            this.chatMgr = new ChatManager(sessionMgr, contactStore, messageStore, exec, clock, policy);
            this.outboxMgr = new OutboxManager(chatMgr, sessionMgr, messageStore, policy, exec, clock);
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
    public void queuedMessages_flushStrictlyInOrderUponReconnect() {
        VirtualClock clock = new VirtualClock();
        FakeTransport.Network network = new FakeTransport.Network(clock, 1L);
        ImmediateExecutor exec = new ImmediateExecutor();
        RetryPolicy policy = new RetryPolicy(3, 1000L, 4000L, 10_000L);
        PeerNode alice = new PeerNode("Alice", network, clock, exec, policy);
        PeerNode bob = new PeerNode("Bob", network, clock, exec, policy);

        alice.contactStore.upsertAcceptedContact(bob.pub, "Bob", 0, "", TrustState.UNVERIFIED, clock.nowMs);
        bob.contactStore.upsertAcceptedContact(alice.pub, "Alice", 0, "", TrustState.UNVERIFIED, clock.nowMs);

        for (int i = 1; i <= 5; i++) {
            alice.chatMgr.sendMessage(bob.pub, "Msg " + i, null);
        }
        assertEquals(5, alice.messageStore.getPendingOutgoingForPeer(bob.pub).size());

        // Reconnect and verify OutboxManager automatically flushes 1..5 in exact seq order
        alice.transport.connect(new PeerHandle("Bob"), r -> {});

        List<Message> bobReceived = bob.messageStore.getMessagesForPeer(alice.pub);
        assertEquals(5, bobReceived.size());
        for (int i = 0; i < 5; i++) {
            assertEquals(i + 1L, bobReceived.get(i).getSeq());
            assertEquals("Msg " + (i + 1), bobReceived.get(i).getBody());
        }
        for (Message m : alice.messageStore.getMessagesForPeer(bob.pub)) {
            assertEquals(MessageState.DELIVERED, m.getState());
        }
    }

    @Test
    public void retryTimingWithClock_backsOffAndMarksFailedAtRetryCapThenManualRetryDelivers() {
        VirtualClock clock = new VirtualClock();
        FakeTransport.Network network = new FakeTransport.Network(clock, 2L);
        ImmediateExecutor exec = new ImmediateExecutor();
        RetryPolicy policy = new RetryPolicy(3, 1000L, 4000L, 10_000L);
        PeerNode alice = new PeerNode("Alice", network, clock, exec, policy);
        PeerNode bob = new PeerNode("Bob", network, clock, exec, policy);

        connectAndAccept(alice, bob);
        // Disconnect so Alice has lastPeerHandle for Bob, then simulate connect failures
        alice.transport.disconnect(alice.activeLinkId);
        alice.transport.setFaultConfig(new FakeTransport.FaultConfig(0, 0, 0, 0, ErrorCode.CONNECT_TIMEOUT));

        alice.chatMgr.sendMessage(bob.pub, "Retry me", null);
        alice.outboxMgr.triggerRetrySweep();

        Message afterAttempt1 = alice.messageStore.getMessagesForPeer(bob.pub).get(0);
        assertEquals(MessageState.QUEUED, afterAttempt1.getState());
        assertEquals(1, afterAttempt1.getRetryCount());
        assertEquals(clock.nowMs + 1000L, afterAttempt1.getNextRetryAt());

        // Before backoff elapses -> no retry attempt
        clock.nowMs += 500L;
        alice.outboxMgr.triggerRetrySweep();
        assertEquals(1, alice.messageStore.getMessagesForPeer(bob.pub).get(0).getRetryCount());

        // At +1000ms -> attempt 2 fails -> retryCount=2, next delay 2000ms
        clock.nowMs += 500L;
        alice.outboxMgr.triggerRetrySweep();
        Message afterAttempt2 = alice.messageStore.getMessagesForPeer(bob.pub).get(0);
        assertEquals(2, afterAttempt2.getRetryCount());
        assertEquals(clock.nowMs + 2000L, afterAttempt2.getNextRetryAt());

        // At +2000ms -> attempt 3 fails -> retryCount=3 (cap reached), next delay 4000ms
        clock.nowMs += 2000L;
        alice.outboxMgr.triggerRetrySweep();
        Message afterAttempt3 = alice.messageStore.getMessagesForPeer(bob.pub).get(0);
        assertEquals(MessageState.QUEUED, afterAttempt3.getState());
        assertEquals(3, afterAttempt3.getRetryCount());

        // At +4000ms -> retryCount == maxRetries(3) -> transitions to FAILED
        clock.nowMs += 4000L;
        alice.outboxMgr.triggerRetrySweep();
        Message afterCap = alice.messageStore.getMessagesForPeer(bob.pub).get(0);
        assertEquals(MessageState.FAILED, afterCap.getState());

        // Peer returns in range; manual retry delivers
        alice.transport.setFaultConfig(FakeTransport.FaultConfig.reliable());
        alice.transport.connect(new PeerHandle("Bob"), r -> {});
        alice.chatMgr.retryMessage(bob.pub, afterCap.getId(), null);
        assertEquals(MessageState.DELIVERED, alice.messageStore.findMessage(afterCap.getId()).getState());
        assertEquals(1, bob.messageStore.getMessagesForPeer(alice.pub).size());
    }

    @Test
    public void interruptedSending_reconcilesToQueuedAndDeliversOnReconnect() {
        VirtualClock clock = new VirtualClock();
        FakeTransport.Network network = new FakeTransport.Network(clock, 3L);
        ImmediateExecutor exec = new ImmediateExecutor();
        RetryPolicy policy = RetryPolicy.standard();
        PeerNode alice = new PeerNode("Alice", network, clock, exec, policy);
        PeerNode bob = new PeerNode("Bob", network, clock, exec, policy);

        alice.contactStore.upsertAcceptedContact(bob.pub, "Bob", 0, "", TrustState.UNVERIFIED, clock.nowMs);
        bob.contactStore.upsertAcceptedContact(alice.pub, "Alice", 0, "", TrustState.UNVERIFIED, clock.nowMs);

        byte[] msgId = new byte[16];
        msgId[0] = 0x55;
        alice.messageStore.saveOutgoingMessage(bob.pub, new Message(
                Hex.encode(msgId), 1L, MessageDirection.OUT, 1L,
                "Interrupted", clock.nowMs, clock.nowMs, MessageState.SENDING, 0, 0L));

        alice.outboxMgr.start();
        assertEquals(MessageState.QUEUED, alice.messageStore.findMessage(Hex.encode(msgId)).getState());

        alice.transport.connect(new PeerHandle("Bob"), r -> {});
        assertEquals(MessageState.DELIVERED, alice.messageStore.findMessage(Hex.encode(msgId)).getState());
        assertEquals(1, bob.messageStore.getMessagesForPeer(alice.pub).size());
    }

    @Test
    public void unackedSentMessage_isFlushedAndDeduplicatedOnReconnect() {
        VirtualClock clock = new VirtualClock();
        FakeTransport.Network network = new FakeTransport.Network(clock, 4L);
        ImmediateExecutor exec = new ImmediateExecutor();
        RetryPolicy policy = RetryPolicy.standard();
        PeerNode alice = new PeerNode("Alice", network, clock, exec, policy);
        PeerNode bob = new PeerNode("Bob", network, clock, exec, policy);

        connectAndAccept(alice, bob);

        // Drop Bob's ACK so Alice remains in SENT state
        bob.transport.setFaultConfig(new FakeTransport.FaultConfig(1.0, 0, 0, 0, null));
        alice.chatMgr.sendMessage(bob.pub, "Need ACK", null);
        Message sent = alice.messageStore.getMessagesForPeer(bob.pub).get(0);
        assertEquals(MessageState.SENT, sent.getState());

        // Disconnect and reconnect reliably -> OutboxManager auto-flushes un-ACKed SENT message
        alice.transport.disconnect(alice.activeLinkId);
        bob.transport.setFaultConfig(FakeTransport.FaultConfig.reliable());
        alice.transport.connect(new PeerHandle("Bob"), r -> {});

        assertEquals(MessageState.DELIVERED, alice.messageStore.findMessage(sent.getId()).getState());
        assertEquals(1, bob.messageStore.getMessagesForPeer(alice.pub).size());
        assertTrue(bob.chatMgr.getRejectedDuplicateCount() >= 1);
    }

    @Test
    public void ackTimeoutWhileLinkOpen_retriesUpToCapThenMarksFailed() {
        VirtualClock clock = new VirtualClock();
        FakeTransport.Network network = new FakeTransport.Network(clock, 5L);
        ImmediateExecutor exec = new ImmediateExecutor();
        RetryPolicy policy = new RetryPolicy(2, 1000L, 4000L, 5000L);
        PeerNode alice = new PeerNode("Alice", network, clock, exec, policy);
        PeerNode bob = new PeerNode("Bob", network, clock, exec, policy);

        connectAndAccept(alice, bob);

        // Drop all Bob ACKs while keeping link open
        bob.transport.setFaultConfig(new FakeTransport.FaultConfig(1.0, 0, 0, 0, null));
        alice.chatMgr.sendMessage(bob.pub, "Ack timeout", null);
        Message sent = alice.messageStore.getMessagesForPeer(bob.pub).get(0);
        assertEquals(MessageState.SENT, sent.getState());
        assertEquals(clock.nowMs + 5000L, sent.getNextRetryAt());

        // Advance past ACK deadline (attempt 1)
        clock.nowMs += 5000L;
        alice.outboxMgr.triggerRetrySweep();
        Message afterRetry1 = alice.messageStore.findMessage(sent.getId());
        assertEquals(MessageState.SENT, afterRetry1.getState());
        assertEquals(1, afterRetry1.getRetryCount());

        // Advance past ACK deadline (attempt 2)
        clock.nowMs += 5000L;
        alice.outboxMgr.triggerRetrySweep();
        Message afterRetry2 = alice.messageStore.findMessage(sent.getId());
        assertEquals(MessageState.SENT, afterRetry2.getState());
        assertEquals(2, afterRetry2.getRetryCount());

        // Advance past ACK deadline again -> cap (2) exhausted -> FAILED
        clock.nowMs += 5000L;
        alice.outboxMgr.triggerRetrySweep();
        assertEquals(MessageState.FAILED, alice.messageStore.findMessage(sent.getId()).getState());
    }
}
