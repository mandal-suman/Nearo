package com.nearo.app.data.repo;

import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.nearo.app.crypto.Fingerprint;
import com.nearo.app.data.db.AppDatabase;
import com.nearo.app.data.db.entity.ContactEntity;
import com.nearo.app.data.db.entity.ConversationEntity;
import com.nearo.app.data.db.entity.MessageEntity;
import com.nearo.app.domain.model.Contact;
import com.nearo.app.domain.model.Conversation;
import com.nearo.app.domain.model.ConversationPreview;
import com.nearo.app.domain.model.Message;
import com.nearo.app.domain.model.MessageDirection;
import com.nearo.app.domain.model.MessageState;
import com.nearo.app.domain.repo.ChatRepository;
import com.nearo.app.domain.repo.ContactRepository;
import com.nearo.app.util.Executors;
import com.nearo.app.util.Hex;
import com.nearo.app.util.Outcome;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * SQLCipher/Room-backed {@link ChatRepository} and {@link com.nearo.app.messaging.chat.MessageStore}.
 * Uses an in-memory synchronized snapshot cache so {@code nearo-msg} never blocks on SQLite I/O
 * while all mutations persist asynchronously on {@code nearo-db}.
 */
public final class RoomChatRepository implements ChatRepository {

    private final LocalProfileRepository profileRepository;
    private final ContactRepository contactRepository;
    private final Executors executors;

    private final Object lock = new Object();
    private final Map<String, Conversation> conversationsByPubHex = new LinkedHashMap<>();
    private final Map<String, List<Message>> messagesByPubHex = new HashMap<>();
    private final Map<String, String> messageOwnerPubHexById = new HashMap<>();
    private final Map<String, Long> maxOutgoingSeqByPubHex = new HashMap<>();
    private final Map<String, Long> maxInboundSeqByPubHex = new HashMap<>();

    private final MutableLiveData<List<ConversationPreview>> conversationsLive =
            new MutableLiveData<>(Collections.emptyList());
    private final Map<String, MutableLiveData<List<Message>>> messageLiveMap = new HashMap<>();

    @Nullable private String activeConversationPubHex = null;
    private volatile boolean initialized = false;
    private volatile CountDownLatch loadLatch = new CountDownLatch(1);
    private boolean reconciledSendingOnBoot = false;

    public RoomChatRepository(
            @NonNull LocalProfileRepository profileRepository,
            @NonNull ContactRepository contactRepository,
            @NonNull Executors executors) {
        this.profileRepository = Objects.requireNonNull(profileRepository);
        this.contactRepository = Objects.requireNonNull(contactRepository);
        this.executors = Objects.requireNonNull(executors);
    }

    @NonNull
    @Override
    public LiveData<List<ConversationPreview>> observeConversations() {
        ensureLoadedAsync();
        return conversationsLive;
    }

    @NonNull
    @Override
    public LiveData<List<Message>> observeMessages(@NonNull String peerPublicKeyHex) {
        Objects.requireNonNull(peerPublicKeyHex);
        ensureLoadedAsync();
        synchronized (lock) {
            return getOrCreateLiveLocked(peerPublicKeyHex);
        }
    }

    @Override
    public void setActiveConversation(@Nullable String peerPublicKeyHex) {
        synchronized (lock) {
            this.activeConversationPubHex = peerPublicKeyHex;
        }
        if (peerPublicKeyHex != null) {
            markConversationRead(peerPublicKeyHex);
        }
    }

    @Override
    public boolean isConversationActive(@NonNull byte[] peerPublicKey) {
        String pubHex = Hex.encode(peerPublicKey);
        synchronized (lock) {
            return pubHex.equals(activeConversationPubHex);
        }
    }

    @Override
    public void ensureConversationForContact(@NonNull byte[] peerPublicKey) {
        byte[] copy = peerPublicKey.clone();
        String pubHex = Hex.encode(copy);
        synchronized (lock) {
            if (!conversationsByPubHex.containsKey(pubHex)) {
                conversationsByPubHex.put(pubHex, new Conversation(0L, 0L, 0L, 0));
                messagesByPubHex.computeIfAbsent(pubHex, k -> new ArrayList<>());
                publishSnapshotsLocked();
            }
        }
        executors.db().execute(() -> {
            Outcome<AppDatabase> dbOut = profileRepository.getDatabase();
            if (dbOut.isFailure()) {
                return;
            }
            AppDatabase db = dbOut.requireValue();
            ensureConversationEntitySync(db, copy, 0L);
            reloadFromDatabaseSync();
        });
    }

    @Override
    public void markConversationRead(@NonNull String peerPublicKeyHex) {
        Objects.requireNonNull(peerPublicKeyHex);
        synchronized (lock) {
            Conversation existing = conversationsByPubHex.get(peerPublicKeyHex);
            if (existing != null && existing.getUnreadCount() > 0) {
                conversationsByPubHex.put(
                        peerPublicKeyHex,
                        new Conversation(
                                existing.getId(),
                                existing.getContactId(),
                                existing.getLastMessageAt(),
                                0));
                publishSnapshotsLocked();
            }
        }
        byte[] pub = Hex.decodeOrNull(peerPublicKeyHex);
        if (pub == null) {
            return;
        }
        executors.db().execute(() -> {
            Outcome<AppDatabase> dbOut = profileRepository.getDatabase();
            if (dbOut.isFailure()) {
                return;
            }
            AppDatabase db = dbOut.requireValue();
            ContactEntity contact = db.contactDao().findByPublicKey(pub);
            if (contact != null) {
                ConversationEntity conv = db.conversationDao().findByContactId(contact.id);
                if (conv != null) {
                    db.conversationDao().clearUnread(conv.id);
                }
            }
            reloadFromDatabaseSync();
        });
    }

    @Override
    public void deleteConversation(@NonNull String peerPublicKeyHex) {
        Objects.requireNonNull(peerPublicKeyHex);
        synchronized (lock) {
            conversationsByPubHex.remove(peerPublicKeyHex);
            List<Message> removedMsgs = messagesByPubHex.remove(peerPublicKeyHex);
            if (removedMsgs != null) {
                for (Message m : removedMsgs) {
                    messageOwnerPubHexById.remove(m.getId());
                }
            }
            maxOutgoingSeqByPubHex.remove(peerPublicKeyHex);
            maxInboundSeqByPubHex.remove(peerPublicKeyHex);
            MutableLiveData<List<Message>> live = messageLiveMap.get(peerPublicKeyHex);
            if (live != null) {
                live.postValue(Collections.emptyList());
            }
            publishSnapshotsLocked();
        }
        byte[] pub = Hex.decodeOrNull(peerPublicKeyHex);
        if (pub == null) {
            return;
        }
        executors.db().execute(() -> {
            Outcome<AppDatabase> dbOut = profileRepository.getDatabase();
            if (dbOut.isFailure()) {
                return;
            }
            AppDatabase db = dbOut.requireValue();
            ContactEntity contact = db.contactDao().findByPublicKey(pub);
            if (contact != null) {
                ConversationEntity conv = db.conversationDao().findByContactId(contact.id);
                if (conv != null) {
                    db.messageDao().deleteForConversation(conv.id);
                    db.conversationDao().deleteById(conv.id);
                }
            }
            reloadFromDatabaseSync();
        });
    }

    public void preloadAsync() {
        ensureLoadedAsync();
    }

    @Override
    public void refreshFromDatabase() {
        executors.db().execute(this::reloadFromDatabaseSync);
    }

    public void clearCache() {
        synchronized (lock) {
            conversationsByPubHex.clear();
            messagesByPubHex.clear();
            messageOwnerPubHexById.clear();
            maxOutgoingSeqByPubHex.clear();
            maxInboundSeqByPubHex.clear();
            activeConversationPubHex = null;
            initialized = false;
            reconciledSendingOnBoot = false;
            loadLatch.countDown();
            loadLatch = new CountDownLatch(1);
            conversationsLive.postValue(Collections.emptyList());
            for (MutableLiveData<List<Message>> live : messageLiveMap.values()) {
                live.postValue(Collections.emptyList());
            }
        }
    }

    @Override
    public long allocateNextOutgoingSeq(@NonNull byte[] peerPublicKey) {
        awaitLoadedIfBackground();
        String pubHex = Hex.encode(peerPublicKey);
        synchronized (lock) {
            long current = maxOutgoingSeqByPubHex.getOrDefault(pubHex, 0L);
            long next = current + 1L;
            maxOutgoingSeqByPubHex.put(pubHex, next);
            return next;
        }
    }

    @Override
    public long getMaxInboundSeq(@NonNull byte[] peerPublicKey) {
        awaitLoadedIfBackground();
        String pubHex = Hex.encode(peerPublicKey);
        synchronized (lock) {
            return maxInboundSeqByPubHex.getOrDefault(pubHex, 0L);
        }
    }

    @Nullable
    @Override
    public Message findMessage(@NonNull String messageIdHex) {
        awaitLoadedIfBackground();
        synchronized (lock) {
            String ownerPubHex = messageOwnerPubHexById.get(messageIdHex);
            if (ownerPubHex == null) {
                return null;
            }
            List<Message> list = messagesByPubHex.get(ownerPubHex);
            if (list == null) {
                return null;
            }
            for (Message m : list) {
                if (m.getId().equals(messageIdHex)) {
                    return m;
                }
            }
            return null;
        }
    }

    @Nullable
    @Override
    public Message findMessageForPeer(@NonNull byte[] peerPublicKey, @NonNull String messageIdHex) {
        awaitLoadedIfBackground();
        String pubHex = Hex.encode(peerPublicKey);
        synchronized (lock) {
            String ownerPubHex = messageOwnerPubHexById.get(messageIdHex);
            if (!pubHex.equals(ownerPubHex)) {
                return null;
            }
            List<Message> list = messagesByPubHex.get(pubHex);
            if (list == null) {
                return null;
            }
            for (Message m : list) {
                if (m.getId().equals(messageIdHex)) {
                    return m;
                }
            }
            return null;
        }
    }

    @Override
    public void saveOutgoingMessage(@NonNull byte[] peerPublicKey, @NonNull Message message) {
        byte[] keyCopy = peerPublicKey.clone();
        String pubHex = Hex.encode(keyCopy);
        synchronized (lock) {
            Conversation existing = conversationsByPubHex.get(pubHex);
            long lastAt = Math.max(
                    existing != null ? existing.getLastMessageAt() : 0L,
                    message.getReceivedAt());
            conversationsByPubHex.put(
                    pubHex,
                    new Conversation(
                            existing != null ? existing.getId() : 0L,
                            existing != null ? existing.getContactId() : 0L,
                            lastAt,
                            existing != null ? existing.getUnreadCount() : 0));
            List<Message> list = messagesByPubHex.computeIfAbsent(pubHex, k -> new ArrayList<>());
            list.add(message);
            sortMessagesInPlace(list);
            messageOwnerPubHexById.put(message.getId(), pubHex);
            long maxOut = maxOutgoingSeqByPubHex.getOrDefault(pubHex, 0L);
            if (message.getSeq() > maxOut) {
                maxOutgoingSeqByPubHex.put(pubHex, message.getSeq());
            }
            publishPeerAndListLocked(pubHex);
        }

        executors.db().execute(() -> {
            Outcome<AppDatabase> dbOut = profileRepository.getDatabase();
            if (dbOut.isFailure()) {
                return;
            }
            AppDatabase db = dbOut.requireValue();
            long convId = ensureConversationEntitySync(db, keyCopy, message.getReceivedAt());
            if (convId <= 0L) {
                return;
            }
            db.messageDao().insert(toEntity(convId, message));
            db.conversationDao().updateLastMessageAt(convId, message.getReceivedAt());
        });
    }

    @Override
    public void updateOutgoingState(
            @NonNull byte[] peerPublicKey,
            @NonNull String messageIdHex,
            @NonNull MessageState newState) {
        awaitLoadedIfBackground();
        String pubHex = Hex.encode(peerPublicKey);
        int retryCount = 0;
        long nextRetryAt = 0L;
        boolean found = false;
        synchronized (lock) {
            List<Message> list = messagesByPubHex.get(pubHex);
            if (list != null) {
                for (Message m : list) {
                    if (m.getId().equals(messageIdHex) && m.getDirection() == MessageDirection.OUT) {
                        retryCount = m.getRetryCount();
                        nextRetryAt = m.getNextRetryAt();
                        found = true;
                        break;
                    }
                }
            }
        }
        if (found) {
            updateOutgoingDelivery(peerPublicKey, messageIdHex, newState, retryCount, nextRetryAt);
        }
    }

    @Override
    public void updateOutgoingDelivery(
            @NonNull byte[] peerPublicKey,
            @NonNull String messageIdHex,
            @NonNull MessageState newState,
            int retryCount,
            long nextRetryAt) {
        awaitLoadedIfBackground();
        String pubHex = Hex.encode(peerPublicKey);
        synchronized (lock) {
            List<Message> list = messagesByPubHex.get(pubHex);
            if (list == null) {
                return;
            }
            for (int i = 0; i < list.size(); i++) {
                Message m = list.get(i);
                if (m.getId().equals(messageIdHex) && m.getDirection() == MessageDirection.OUT) {
                    if (!canTransition(m.getState(), newState)) {
                        return;
                    }
                    Message updated = new Message(
                            m.getId(),
                            m.getConversationId(),
                            m.getDirection(),
                            m.getSeq(),
                            m.getBody(),
                            m.getSentAt(),
                            m.getReceivedAt(),
                            newState,
                            retryCount,
                            nextRetryAt);
                    list.set(i, updated);
                    publishPeerAndListLocked(pubHex);
                    break;
                }
            }
        }

        executors.db().execute(() -> {
            Outcome<AppDatabase> dbOut = profileRepository.getDatabase();
            if (dbOut.isFailure()) {
                return;
            }
            AppDatabase db = dbOut.requireValue();
            MessageEntity entity = db.messageDao().findByIdSync(messageIdHex);
            if (entity != null && canTransition(entity.state, newState)) {
                db.messageDao().updateDeliveryState(
                        messageIdHex, newState, retryCount, nextRetryAt);
            }
        });
    }

    @Override
    public void reconcileInterruptedSending() {
        awaitLoadedIfBackground();
        List<String> updatedIds = new ArrayList<>();
        synchronized (lock) {
            for (Map.Entry<String, List<Message>> entry : messagesByPubHex.entrySet()) {
                String pubHex = entry.getKey();
                List<Message> list = entry.getValue();
                boolean changed = false;
                for (int i = 0; i < list.size(); i++) {
                    Message m = list.get(i);
                    if (m.getDirection() == MessageDirection.OUT
                            && m.getState() == MessageState.SENDING) {
                        list.set(i, new Message(
                                m.getId(),
                                m.getConversationId(),
                                m.getDirection(),
                                m.getSeq(),
                                m.getBody(),
                                m.getSentAt(),
                                m.getReceivedAt(),
                                MessageState.QUEUED,
                                m.getRetryCount(),
                                0L));
                        updatedIds.add(m.getId());
                        changed = true;
                    }
                }
                if (changed) {
                    publishPeerAndListLocked(pubHex);
                }
            }
        }
        if (!updatedIds.isEmpty()) {
            executors.db().execute(() -> {
                Outcome<AppDatabase> dbOut = profileRepository.getDatabase();
                if (dbOut.isFailure()) {
                    return;
                }
                AppDatabase db = dbOut.requireValue();
                for (String id : updatedIds) {
                    MessageEntity entity = db.messageDao().findByIdSync(id);
                    if (entity != null && entity.state == MessageState.SENDING) {
                        db.messageDao().updateDeliveryState(
                                id, MessageState.QUEUED, entity.retryCount, 0L);
                    }
                }
            });
        }
    }

    @NonNull
    @Override
    public List<Message> getPendingOutgoingForPeer(@NonNull byte[] peerPublicKey) {
        awaitLoadedIfBackground();
        String pubHex = Hex.encode(peerPublicKey);
        List<Message> pending = new ArrayList<>();
        synchronized (lock) {
            List<Message> list = messagesByPubHex.get(pubHex);
            if (list != null) {
                for (Message m : list) {
                    if (m.getDirection() == MessageDirection.OUT && isPendingState(m.getState())) {
                        pending.add(m);
                    }
                }
            }
        }
        pending.sort(Comparator.comparingLong(Message::getSeq));
        return Collections.unmodifiableList(pending);
    }

    @NonNull
    @Override
    public List<byte[]> getPeersWithPendingOutgoing() {
        awaitLoadedIfBackground();
        List<byte[]> peers = new ArrayList<>();
        synchronized (lock) {
            for (Map.Entry<String, List<Message>> entry : messagesByPubHex.entrySet()) {
                byte[] pub = Hex.decodeOrNull(entry.getKey());
                if (pub == null) {
                    continue;
                }
                Contact contact = contactRepository.findByPublicKey(pub);
                if (contact == null || contact.isBlocked()) {
                    continue;
                }
                for (Message m : entry.getValue()) {
                    if (m.getDirection() == MessageDirection.OUT && isPendingState(m.getState())) {
                        peers.add(pub);
                        break;
                    }
                }
            }
        }
        return peers;
    }

    @Override
    public boolean saveIncomingMessage(
            @NonNull byte[] peerPublicKey,
            @NonNull Message message,
            boolean incrementUnread) {
        byte[] keyCopy = peerPublicKey.clone();
        String pubHex = Hex.encode(keyCopy);
        synchronized (lock) {
            if (messageOwnerPubHexById.containsKey(message.getId())) {
                return false;
            }
            Conversation existing = conversationsByPubHex.get(pubHex);
            long lastAt = Math.max(
                    existing != null ? existing.getLastMessageAt() : 0L,
                    message.getReceivedAt());
            int unread = (existing != null ? existing.getUnreadCount() : 0)
                    + (incrementUnread ? 1 : 0);
            conversationsByPubHex.put(
                    pubHex,
                    new Conversation(
                            existing != null ? existing.getId() : 0L,
                            existing != null ? existing.getContactId() : 0L,
                            lastAt,
                            unread));
            List<Message> list = messagesByPubHex.computeIfAbsent(pubHex, k -> new ArrayList<>());
            list.add(message);
            sortMessagesInPlace(list);
            messageOwnerPubHexById.put(message.getId(), pubHex);
            long maxIn = maxInboundSeqByPubHex.getOrDefault(pubHex, 0L);
            if (message.getSeq() > maxIn) {
                maxInboundSeqByPubHex.put(pubHex, message.getSeq());
            }
            publishPeerAndListLocked(pubHex);
        }

        executors.db().execute(() -> {
            Outcome<AppDatabase> dbOut = profileRepository.getDatabase();
            if (dbOut.isFailure()) {
                return;
            }
            AppDatabase db = dbOut.requireValue();
            long convId = ensureConversationEntitySync(db, keyCopy, message.getReceivedAt());
            if (convId <= 0L) {
                return;
            }
            long rowId = db.messageDao().insert(toEntity(convId, message));
            if (rowId != -1L) {
                if (incrementUnread) {
                    db.conversationDao().recordIncomingMessage(convId, message.getReceivedAt());
                } else {
                    db.conversationDao().updateLastMessageAt(convId, message.getReceivedAt());
                }
            }
        });
        return true;
    }

    @NonNull
    @Override
    public List<Message> getMessagesForPeer(@NonNull byte[] peerPublicKey) {
        awaitLoadedIfBackground();
        String pubHex = Hex.encode(peerPublicKey);
        synchronized (lock) {
            List<Message> list = messagesByPubHex.get(pubHex);
            return list != null
                    ? Collections.unmodifiableList(new ArrayList<>(list))
                    : Collections.emptyList();
        }
    }

    /**
     * Sorts conversation messages so outbound and inbound streams preserve their respective
     * {@code seq} order while interleaving chronologically by local {@code receivedAt}.
     */
    @NonNull
    public static List<Message> mergeByStreamSeqAndLocalTime(@NonNull List<Message> source) {
        List<Message> out = new ArrayList<>();
        List<Message> in = new ArrayList<>();
        for (Message m : source) {
            if (m.getDirection() == MessageDirection.OUT) {
                out.add(m);
            } else {
                in.add(m);
            }
        }
        Comparator<Message> bySeq = Comparator.comparingLong(Message::getSeq);
        out.sort(bySeq);
        in.sort(bySeq);

        List<Message> merged = new ArrayList<>(out.size() + in.size());
        int i = 0;
        int j = 0;
        while (i < out.size() && j < in.size()) {
            Message o = out.get(i);
            Message inMsg = in.get(j);
            if (o.getReceivedAt() <= inMsg.getReceivedAt()) {
                merged.add(o);
                i++;
            } else {
                merged.add(inMsg);
                j++;
            }
        }
        while (i < out.size()) {
            merged.add(out.get(i++));
        }
        while (j < in.size()) {
            merged.add(in.get(j++));
        }
        return merged;
    }

    private void ensureLoadedAsync() {
        if (!initialized) {
            synchronized (this) {
                if (!initialized) {
                    initialized = true;
                    executors.db().execute(this::reloadFromDatabaseSync);
                }
            }
        }
    }

    private void awaitLoadedIfBackground() {
        ensureLoadedAsync();
        if (isMainThread()) {
            return;
        }
        try {
            loadLatch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean isMainThread() {
        try {
            Looper main = Looper.getMainLooper();
            return main != null && Looper.myLooper() == main;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private void reloadFromDatabaseSync() {
        try {
            if (contactRepository instanceof RoomContactRepository) {
                ((RoomContactRepository) contactRepository).ensureLoadedSync();
            }
            Outcome<AppDatabase> dbOut = profileRepository.getDatabase();
            if (dbOut.isFailure()) {
                return;
            }
            AppDatabase db = dbOut.requireValue();
            List<ContactEntity> contacts = db.contactDao().getAllSync();
            Map<Long, String> pubHexByContactId = new HashMap<>();
            for (ContactEntity c : contacts) {
                pubHexByContactId.put(c.id, Hex.encode(c.publicKey));
            }
            List<ConversationEntity> convEntities = db.conversationDao().getAllSync();

            synchronized (lock) {
                boolean reconcileThisLoad = !reconciledSendingOnBoot;
                reconciledSendingOnBoot = true;
                for (ConversationEntity ce : convEntities) {
                    String pubHex = pubHexByContactId.get(ce.contactId);
                    if (pubHex == null) {
                        continue;
                    }
                    conversationsByPubHex.put(
                            pubHex,
                            new Conversation(ce.id, ce.contactId, ce.lastMessageAt, ce.unreadCount));
                    List<MessageEntity> msgEntities = db.messageDao().getForConversationSync(ce.id);
                    List<Message> merged = new ArrayList<>(messagesByPubHex.getOrDefault(
                            pubHex, Collections.emptyList()));
                    for (MessageEntity me : msgEntities) {
                        if (reconcileThisLoad && me.direction == MessageDirection.OUT
                                && me.state == MessageState.SENDING) {
                            me.state = MessageState.QUEUED;
                            me.nextRetryAt = 0L;
                            db.messageDao().updateDeliveryState(
                                    me.id, MessageState.QUEUED, me.retryCount, 0L);
                        }
                        Message domain = toDomain(me);
                        if (!messageOwnerPubHexById.containsKey(domain.getId())) {
                            merged.add(domain);
                            messageOwnerPubHexById.put(domain.getId(), pubHex);
                        }
                    }
                    sortMessagesInPlace(merged);
                    messagesByPubHex.put(pubHex, merged);
                    long dbOutMax = db.messageDao().getMaxOutgoingSeq(ce.id);
                    if (dbOutMax > maxOutgoingSeqByPubHex.getOrDefault(pubHex, 0L)) {
                        maxOutgoingSeqByPubHex.put(pubHex, dbOutMax);
                    }
                    long dbInMax = db.messageDao().getMaxIncomingSeq(ce.id);
                    if (dbInMax > maxInboundSeqByPubHex.getOrDefault(pubHex, 0L)) {
                        maxInboundSeqByPubHex.put(pubHex, dbInMax);
                    }
                }
                for (String pubHex : new ArrayList<>(conversationsByPubHex.keySet())) {
                    MutableLiveData<List<Message>> live = messageLiveMap.get(pubHex);
                    if (live != null) {
                        live.postValue(Collections.unmodifiableList(
                                new ArrayList<>(messagesByPubHex.getOrDefault(
                                        pubHex, Collections.emptyList()))));
                    }
                }
                publishSnapshotsLocked();
            }
        } finally {
            loadLatch.countDown();
        }
    }

    private long ensureConversationEntitySync(
            @NonNull AppDatabase db,
            @NonNull byte[] peerPublicKey,
            long initialLastMessageAt) {
        ContactEntity contact = db.contactDao().findByPublicKey(peerPublicKey);
        if (contact == null) {
            // Ensure contact row exists if ContactRepository upsert hasn't flushed yet.
            Contact cached = contactRepository.findByPublicKey(peerPublicKey);
            if (cached == null) {
                return -1L;
            }
            long id = db.contactDao().insert(new ContactEntity(
                    peerPublicKey,
                    Fingerprint.safetyNumber(peerPublicKey),
                    cached.getDisplayName(),
                    cached.getAvatarId(),
                    cached.getBio(),
                    cached.getTrustState(),
                    cached.isBlocked(),
                    cached.getCreatedAt(),
                    cached.getLastConnectedAt()));
            contact = db.contactDao().findById(id);
            if (contact == null) {
                return -1L;
            }
        }
        ConversationEntity existing = db.conversationDao().findByContactId(contact.id);
        if (existing != null) {
            return existing.id;
        }
        return db.conversationDao().insert(
                new ConversationEntity(contact.id, initialLastMessageAt, 0));
    }

    private void publishPeerAndListLocked(@NonNull String pubHex) {
        MutableLiveData<List<Message>> live = getOrCreateLiveLocked(pubHex);
        live.postValue(Collections.unmodifiableList(
                new ArrayList<>(messagesByPubHex.getOrDefault(pubHex, Collections.emptyList()))));
        publishSnapshotsLocked();
    }

    private void publishSnapshotsLocked() {
        List<ConversationPreview> previews = new ArrayList<>();
        for (Map.Entry<String, Conversation> entry : conversationsByPubHex.entrySet()) {
            String pubHex = entry.getKey();
            byte[] pub = Hex.decodeOrNull(pubHex);
            if (pub == null) {
                continue;
            }
            Contact contact = contactRepository.findByPublicKey(pub);
            if (contact == null || contact.isBlocked()) {
                continue;
            }
            List<Message> msgs = messagesByPubHex.get(pubHex);
            Message last = (msgs != null && !msgs.isEmpty()) ? msgs.get(msgs.size() - 1) : null;
            previews.add(new ConversationPreview(entry.getValue(), contact, last));
        }
        previews.sort((a, b) -> Long.compare(
                b.getConversation().getLastMessageAt(),
                a.getConversation().getLastMessageAt()));
        conversationsLive.postValue(Collections.unmodifiableList(previews));
    }

    @NonNull
    private MutableLiveData<List<Message>> getOrCreateLiveLocked(@NonNull String pubHex) {
        MutableLiveData<List<Message>> live = messageLiveMap.get(pubHex);
        if (live == null) {
            List<Message> current = messagesByPubHex.getOrDefault(pubHex, Collections.emptyList());
            live = new MutableLiveData<>(Collections.unmodifiableList(new ArrayList<>(current)));
            messageLiveMap.put(pubHex, live);
        }
        return live;
    }

    private static void sortMessagesInPlace(@NonNull List<Message> list) {
        List<Message> sorted = mergeByStreamSeqAndLocalTime(list);
        list.clear();
        list.addAll(sorted);
    }

    private static boolean isPendingState(@NonNull MessageState state) {
        return state == MessageState.QUEUED
                || state == MessageState.SENDING
                || state == MessageState.SENT;
    }

    private static boolean canTransition(
            @NonNull MessageState current,
            @NonNull MessageState target) {
        // DELIVERED is strictly terminal; all other states may transition or update retry metadata.
        return current != MessageState.DELIVERED;
    }

    @NonNull
    private static MessageEntity toEntity(long conversationId, @NonNull Message msg) {
        return new MessageEntity(
                msg.getId(),
                conversationId,
                msg.getDirection(),
                msg.getSeq(),
                msg.getBody(),
                msg.getSentAt(),
                msg.getReceivedAt(),
                msg.getState(),
                msg.getRetryCount(),
                msg.getNextRetryAt());
    }

    @NonNull
    private static Message toDomain(@NonNull MessageEntity entity) {
        return new Message(
                entity.id,
                entity.conversationId,
                entity.direction,
                entity.seq,
                entity.body,
                entity.sentAt,
                entity.receivedAt,
                entity.state,
                entity.retryCount,
                entity.nextRetryAt);
    }
}
