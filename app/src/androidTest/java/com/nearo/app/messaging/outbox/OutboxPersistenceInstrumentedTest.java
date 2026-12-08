package com.nearo.app.messaging.outbox;

import android.content.Context;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.nearo.app.NearoApp;
import com.nearo.app.crypto.IdentityManager;
import com.nearo.app.crypto.KeyStoreHelper;
import com.nearo.app.crypto.PassphraseManager;
import com.nearo.app.data.db.AppDatabase;
import com.nearo.app.data.prefs.LocalSettingsStore;
import com.nearo.app.data.repo.LocalProfileRepository;
import com.nearo.app.data.repo.RoomChatRepository;
import com.nearo.app.data.repo.RoomContactRepository;
import com.nearo.app.domain.connections.RequestRateLimiter;
import com.nearo.app.domain.model.Message;
import com.nearo.app.domain.model.MessageDirection;
import com.nearo.app.domain.model.MessageState;
import com.nearo.app.domain.model.TrustState;
import com.nearo.app.messaging.chat.ChatManager;
import com.nearo.app.messaging.frame.FramePayloads;
import com.nearo.app.messaging.session.ConnectionSessionManager;
import com.nearo.app.transport.LinkEvent;
import com.nearo.app.transport.LinkId;
import com.nearo.app.transport.PeerHandle;
import com.nearo.app.transport.PeerSighting;
import com.nearo.app.transport.Transport;
import com.nearo.app.transport.TransportState;
import com.nearo.app.transport.fake.FakeTransport;
import com.nearo.app.util.Clock;
import com.nearo.app.util.Executors;
import com.nearo.app.util.Hex;
import com.nearo.app.util.Outcome;
import com.nearo.app.util.SystemClock;
import com.southernstorm.noise.protocol.DHState;
import com.southernstorm.noise.protocol.Noise;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Verifies SQLCipher persistence across simulated process death: queued outbox messages survive
 * DB close & repository recreation, allocate monotonic sequence numbers, flush in order upon
 * reconnect, and permanent conversation deletion survives restart.
 */
@RunWith(AndroidJUnit4.class)
public class OutboxPersistenceInstrumentedTest {

    private static final String TEST_ALIAS = "nearo_outbox_test_key";

    @Before
    public void prepareCleanState() {
        cleanup();
    }

    @After
    public void cleanup() {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ((NearoApp) ctx.getApplicationContext()).getContainer().resetAllLocalData();
        AppDatabase.deleteDatabaseFiles(ctx);
        new KeyStoreHelper(TEST_ALIAS).deleteKey();
        new File(ctx.getFilesDir(), "outbox_test_id.enc").delete();
        new File(ctx.getFilesDir(), "outbox_test_db.enc").delete();
        new LocalSettingsStore(ctx).wipe();
    }

    @Test
    public void queuedMessages_surviveSimulatedProcessDeathAndFlushInOrderOnReconnect() throws Exception {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Clock clock = new SystemClock();
        Executors exec1 = new Executors();

        byte[] bobPriv = new byte[32];
        byte[] bobPub = new byte[32];
        DHState dh = Noise.createDH("25519");
        dh.generateKeyPair();
        dh.getPrivateKey(bobPriv, 0);
        dh.getPublicKey(bobPub, 0);
        dh.destroy();

        FakeTransport.Network network1 = new FakeTransport.Network(clock, 7L);
        FakeTransport aliceTransport1 = network1.createEndpoint("Alice");

        KeyStoreHelper ks1 = new KeyStoreHelper(TEST_ALIAS);
        LocalSettingsStore settings1 = new LocalSettingsStore(ctx);
        settings1.wipe();
        IdentityManager idMgr1 = new IdentityManager(new File(ctx.getFilesDir(), "outbox_test_id.enc"), ks1);
        PassphraseManager passMgr1 = new PassphraseManager(new File(ctx.getFilesDir(), "outbox_test_db.enc"), ks1);
        LocalProfileRepository profileRepo1 = new LocalProfileRepository(ctx, settings1, idMgr1, passMgr1);
        profileRepo1.saveProfile("Alice", 0, "", true).requireValue();

        RoomContactRepository contactRepo1 = new RoomContactRepository(profileRepo1, exec1);
        RoomChatRepository chatRepo1 = new RoomChatRepository(profileRepo1, contactRepo1, exec1);
        contactRepo1.upsertAcceptedContact(bobPub, "Bob", 0, "", TrustState.UNVERIFIED, clock.currentTimeMillis());

        ConnectionSessionManager session1 = new ConnectionSessionManager(
                aliceTransport1, exec1.msg(), clock, idMgr1::populateLocalKeyPair,
                contactRepo1, () -> new FramePayloads.Profile("Alice", 0, ""), new RequestRateLimiter(clock));
        ChatManager chat1 = new ChatManager(
                session1, contactRepo1, chatRepo1, exec1.msg(), clock, RetryPolicy.standard());

        CountDownLatch sentLatch = new CountDownLatch(2);
        java.util.concurrent.atomic.AtomicReference<String> sendErr = new java.util.concurrent.atomic.AtomicReference<>();
        chat1.sendMessage(bobPub, "Queued 1", r -> {
            if (r.isFailure()) sendErr.set(r.getError() + ":" + r.getMessage());
            sentLatch.countDown();
        });
        chat1.sendMessage(bobPub, "Queued 2", r -> {
            if (r.isFailure()) sendErr.set(r.getError() + ":" + r.getMessage());
            sentLatch.countDown();
        });
        assertTrue(sentLatch.await(5, TimeUnit.SECONDS));
        org.junit.Assert.assertNull("send1/2 failed: " + sendErr.get(), sendErr.get());

        // Drain DB executor before simulating process death
        CountDownLatch dbDrain1 = new CountDownLatch(1);
        exec1.db().execute(dbDrain1::countDown);
        assertTrue(dbDrain1.await(5, TimeUnit.SECONDS));

        profileRepo1.getDatabase().requireValue().close();
        chat1.shutdown();
        exec1.shutdown();

        // Process 2: brand new executors, repositories, ChatManager, and OutboxManager
        Executors exec2 = new Executors();
        FakeTransport.Network network2 = new FakeTransport.Network(clock, 8L);
        FakeTransport aliceTransport2 = network2.createEndpoint("Alice");
        FakeTransport bobTransport = network2.createEndpoint("Bob");

        KeyStoreHelper ks2 = new KeyStoreHelper(TEST_ALIAS);
        LocalSettingsStore settings2 = new LocalSettingsStore(ctx);
        IdentityManager idMgr2 = new IdentityManager(new File(ctx.getFilesDir(), "outbox_test_id.enc"), ks2);
        PassphraseManager passMgr2 = new PassphraseManager(new File(ctx.getFilesDir(), "outbox_test_db.enc"), ks2);
        LocalProfileRepository profileRepo2 = new LocalProfileRepository(ctx, settings2, idMgr2, passMgr2);
        byte[] alicePub = idMgr2.getOrCreatePublicKey().requireValue();

        RoomContactRepository contactRepo2 = new RoomContactRepository(profileRepo2, exec2);
        RoomChatRepository chatRepo2 = new RoomChatRepository(profileRepo2, contactRepo2, exec2);
        contactRepo2.preloadAsync();
        chatRepo2.preloadAsync();

        Outcome<AppDatabase> db2Out = profileRepo2.getDatabase();
        assertTrue("db2 failed: " + db2Out.getError() + " " + db2Out.getMessage(), db2Out.isSuccess());
        int db2Contacts = db2Out.requireValue().contactDao().getAllSync().size();
        assertEquals("db2 contacts missing right after reopen; passExists="
                + new File(ctx.getFilesDir(), "outbox_test_db.enc").exists(), 1, db2Contacts);

        ConnectionSessionManager session2 = new ConnectionSessionManager(
                aliceTransport2, exec2.msg(), clock, idMgr2::populateLocalKeyPair,
                contactRepo2, () -> new FramePayloads.Profile("Alice", 0, ""), new RequestRateLimiter(clock));
        aliceTransport2.setListener(new Transport.Listener() {
            @Override public void onSighting(PeerSighting s) {}
            @Override public void onLinkEvent(LinkEvent e) { session2.onLinkEvent(e); }
            @Override public void onFrame(LinkId l, byte[] f) { session2.onFrame(l, f); }
            @Override public void onStateChanged(TransportState s) {}
        });
        ChatManager chat2 = new ChatManager(
                session2, contactRepo2, chatRepo2, exec2.msg(), clock, RetryPolicy.standard());
        OutboxManager outbox2 = new OutboxManager(
                chat2, session2, chatRepo2, RetryPolicy.standard(), exec2.msg(), clock);
        outbox2.start();

        // Queue a 3rd offline message after restart; seq must continue at 3 (not 1)
        CountDownLatch thirdLatch = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<String> thirdErr = new java.util.concurrent.atomic.AtomicReference<>();
        chat2.sendMessage(bobPub, "Queued 3", r -> {
            if (r.isFailure()) thirdErr.set(r.getError() + ":" + r.getMessage());
            thirdLatch.countDown();
        });
        assertTrue(thirdLatch.await(5, TimeUnit.SECONDS));
        org.junit.Assert.assertNull("send3 failed: " + thirdErr.get(), thirdErr.get());

        // Setup Bob endpoint
        InMemoryBobStores bobStores = new InMemoryBobStores();
        bobStores.contactStore.upsertAcceptedContact(alicePub, "Alice", 0, "", TrustState.UNVERIFIED, clock.currentTimeMillis());
        ConnectionSessionManager bobSession = new ConnectionSessionManager(
                bobTransport, exec2.msg(), clock,
                state -> {
                    state.getLocalKeyPair().setPrivateKey(bobPriv, 0);
                    return Outcome.success(null);
                },
                bobStores.contactStore,
                () -> new FramePayloads.Profile("Bob", 0, ""),
                new RequestRateLimiter(clock));
        bobTransport.setListener(new Transport.Listener() {
            @Override public void onSighting(PeerSighting s) {}
            @Override public void onLinkEvent(LinkEvent e) { bobSession.onLinkEvent(e); }
            @Override public void onFrame(LinkId l, byte[] f) { bobSession.onFrame(l, f); }
            @Override public void onStateChanged(TransportState s) {}
        });
        ChatManager bobChat = new ChatManager(
                bobSession, bobStores.contactStore, bobStores.messageStore, exec2.msg(), clock);

        // Connect Alice -> Bob: OutboxManager flushes Queued 1, 2, 3 in order
        aliceTransport2.connect(new PeerHandle("Bob"), r -> {});
        long deadline = System.currentTimeMillis() + 5_000L;
        while (System.currentTimeMillis() < deadline) {
            List<Message> aliceMsgs = chatRepo2.getMessagesForPeer(bobPub);
            if (aliceMsgs.size() == 3
                    && aliceMsgs.stream().allMatch(m -> m.getState() == MessageState.DELIVERED)) {
                break;
            }
            Thread.sleep(50);
        }

        List<Message> finalAlice = chatRepo2.getMessagesForPeer(bobPub);
        assertEquals(3, finalAlice.size());
        assertEquals(1L, finalAlice.get(0).getSeq());
        assertEquals(2L, finalAlice.get(1).getSeq());
        assertEquals(3L, finalAlice.get(2).getSeq());
        for (Message m : finalAlice) {
            assertEquals(MessageState.DELIVERED, m.getState());
        }

        // Verify permanent delete across DB reopen
        chatRepo2.deleteConversation(Hex.encode(bobPub));
        CountDownLatch dbDrain2 = new CountDownLatch(1);
        exec2.db().execute(dbDrain2::countDown);
        assertTrue(dbDrain2.await(5, TimeUnit.SECONDS));
        profileRepo2.getDatabase().requireValue().close();
        outbox2.shutdown();
        chat2.shutdown();
        bobChat.shutdown();
        exec2.shutdown();

        Executors exec3 = new Executors();
        LocalProfileRepository profileRepo3 = new LocalProfileRepository(
                ctx, new LocalSettingsStore(ctx),
                new IdentityManager(new File(ctx.getFilesDir(), "outbox_test_id.enc"), new KeyStoreHelper(TEST_ALIAS)),
                new PassphraseManager(new File(ctx.getFilesDir(), "outbox_test_db.enc"), new KeyStoreHelper(TEST_ALIAS)));
        RoomContactRepository contactRepo3 = new RoomContactRepository(profileRepo3, exec3);
        RoomChatRepository chatRepo3 = new RoomChatRepository(profileRepo3, contactRepo3, exec3);
        assertEquals(0, chatRepo3.getMessagesForPeer(bobPub).size());
        profileRepo3.getDatabase().requireValue().close();
        exec3.shutdown();
    }

    private static final class InMemoryBobStores {
        final com.nearo.app.messaging.session.ContactStore contactStore =
                new com.nearo.app.messaging.session.ContactStore() {
                    private final java.util.Map<String, com.nearo.app.domain.model.Contact> map = new java.util.HashMap<>();
                    @Override public boolean isBlocked(byte[] publicKey) { return false; }
                    @Override public com.nearo.app.domain.model.Contact findByPublicKey(byte[] publicKey) {
                        return map.get(Hex.encode(publicKey));
                    }
                    @Override public com.nearo.app.domain.model.Contact upsertAcceptedContact(
                            byte[] publicKey, String displayName, int avatarId, String bio,
                            TrustState defaultTrustState, long nowMs) {
                        com.nearo.app.domain.model.Contact c = new com.nearo.app.domain.model.Contact(
                                1L, publicKey, "", displayName, avatarId, bio, defaultTrustState, false, nowMs, nowMs);
                        map.put(Hex.encode(publicKey), c);
                        return c;
                    }
                    @Override public void markVerified(byte[] publicKey) {}
                    @Override public void setBlocked(byte[] publicKey, boolean blocked, long nowMs) {}
                    @Override public void deleteContact(long contactId) {}
                };
        final com.nearo.app.messaging.chat.MessageStore messageStore =
                new com.nearo.app.messaging.chat.MessageStore() {
                    private final java.util.List<Message> msgs = new java.util.ArrayList<>();
                    private long outSeq = 0;
                    @Override public long allocateNextOutgoingSeq(byte[] peerPublicKey) { return ++outSeq; }
                    @Override public long getMaxInboundSeq(byte[] peerPublicKey) { return 0; }
                    @Override public Message findMessage(String messageIdHex) {
                        return msgs.stream().filter(m -> m.getId().equals(messageIdHex)).findFirst().orElse(null);
                    }
                    @Override public void saveOutgoingMessage(byte[] peerPublicKey, Message message) { msgs.add(message); }
                    @Override public void updateOutgoingState(byte[] peerPublicKey, String messageIdHex, MessageState state) {}
                    @Override public void updateOutgoingDelivery(byte[] peerPublicKey, String messageIdHex, MessageState state, int retryCount, long nextRetryAt) {}
                    @Override public void reconcileInterruptedSending() {}
                    @Override public List<Message> getPendingOutgoingForPeer(byte[] peerPublicKey) { return List.of(); }
                    @Override public List<byte[]> getPeersWithPendingOutgoing() { return List.of(); }
                    @Override public boolean saveIncomingMessage(byte[] peerPublicKey, Message message, boolean incrementUnread) {
                        msgs.add(message);
                        return true;
                    }
                    @Override public Message findMessageForPeer(byte[] peerPublicKey, String messageIdHex) { return findMessage(messageIdHex); }
                    @Override public boolean isConversationActive(byte[] peerPublicKey) { return true; }
                    @Override public List<Message> getMessagesForPeer(byte[] peerPublicKey) { return new java.util.ArrayList<>(msgs); }
                };
    }
}
