package com.nearo.app.data.repo;

import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.nearo.app.crypto.Fingerprint;
import com.nearo.app.data.db.AppDatabase;
import com.nearo.app.data.db.entity.BlockedKeyEntity;
import com.nearo.app.data.db.entity.ContactEntity;
import com.nearo.app.domain.model.BlockedKey;
import com.nearo.app.domain.model.Contact;
import com.nearo.app.domain.model.TrustState;
import com.nearo.app.domain.repo.ContactRepository;
import com.nearo.app.util.Executors;
import com.nearo.app.util.Hex;
import com.nearo.app.util.Outcome;
import com.nearo.app.util.Sanitizer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Encrypted Room-backed {@link ContactRepository} with an in-memory synchronized snapshot cache
 * so {@link com.nearo.app.messaging.session.ConnectionSessionManager} can check blocklists and
 * contacts without blocking {@code nearo-msg} on SQLite I/O.
 */
public final class RoomContactRepository implements ContactRepository {

    private final LocalProfileRepository profileRepository;
    private final Executors executors;

    private final MutableLiveData<List<Contact>> activeContactsLive =
            new MutableLiveData<>(Collections.emptyList());
    private final MutableLiveData<List<BlockedKey>> blockedKeysLive =
            new MutableLiveData<>(Collections.emptyList());

    private final Map<String, Contact> contactsByPubHex = new ConcurrentHashMap<>();
    private final Map<Long, Contact> contactsById = new ConcurrentHashMap<>();
    private final Set<String> blockedPubHexes = ConcurrentHashMap.newKeySet();

    private volatile boolean initialized = false;
    private volatile CountDownLatch loadLatch = new CountDownLatch(1);

    public RoomContactRepository(
            @NonNull LocalProfileRepository profileRepository,
            @NonNull Executors executors) {
        this.profileRepository = Objects.requireNonNull(profileRepository);
        this.executors = Objects.requireNonNull(executors);
    }

    @NonNull
    @Override
    public LiveData<List<Contact>> observeActiveContacts() {
        ensureLoadedAsync();
        return activeContactsLive;
    }

    @NonNull
    @Override
    public LiveData<List<BlockedKey>> observeBlockedKeys() {
        ensureLoadedAsync();
        return blockedKeysLive;
    }

    public void preloadAsync() {
        ensureLoadedAsync();
    }

    /**
     * Loads contacts synchronously on the caller's background thread if not yet initialized.
     * Safe to invoke from {@code nearo-db} without deadlocking the single-thread executor.
     */
    public void ensureLoadedSync() {
        if (!initialized) {
            synchronized (this) {
                if (!initialized) {
                    initialized = true;
                    reloadFromDatabaseSync();
                }
            }
        }
    }

    @Override
    public void refreshFromDatabase() {
        executors.db().execute(this::reloadFromDatabaseSync);
    }

    public synchronized void clearCache() {
        contactsByPubHex.clear();
        contactsById.clear();
        blockedPubHexes.clear();
        initialized = false;
        loadLatch.countDown();
        loadLatch = new CountDownLatch(1);
        activeContactsLive.postValue(Collections.emptyList());
        blockedKeysLive.postValue(Collections.emptyList());
    }

    @Override
    public boolean isBlocked(@NonNull byte[] publicKey) {
        awaitLoadedIfBackground();
        return blockedPubHexes.contains(Hex.encode(publicKey));
    }

    @Nullable
    @Override
    public Contact findByPublicKey(@NonNull byte[] publicKey) {
        awaitLoadedIfBackground();
        return contactsByPubHex.get(Hex.encode(publicKey));
    }

    @Nullable
    @Override
    public Contact findById(long contactId) {
        awaitLoadedIfBackground();
        return contactsById.get(contactId);
    }

    @NonNull
    @Override
    public Contact upsertAcceptedContact(
            @NonNull byte[] publicKey,
            @NonNull String displayName,
            int avatarId,
            @NonNull String bio,
            @NonNull TrustState defaultTrustState,
            long nowMs) {
        String pubHex = Hex.encode(publicKey);
        String cleanName = Sanitizer.sanitizeDisplayName(displayName);
        if (cleanName.isEmpty()) {
            cleanName = "Nearo user";
        }
        String cleanBio = Sanitizer.sanitizeBio(bio);
        String fp = Fingerprint.safetyNumber(publicKey);

        Contact existing = contactsByPubHex.get(pubHex);
        TrustState trust = existing != null ? existing.getTrustState() : defaultTrustState;
        boolean blocked = existing != null && existing.isBlocked();
        long createdAt = existing != null ? existing.getCreatedAt() : nowMs;
        long tempId = existing != null ? existing.getId() : -Math.abs(pubHex.hashCode() + 1L);

        Contact provisional = new Contact(
                tempId, publicKey, fp, cleanName, avatarId, cleanBio, trust, blocked, createdAt, nowMs);
        contactsByPubHex.put(pubHex, provisional);
        contactsById.put(provisional.getId(), provisional);
        publishCaches();

        final String finalName = cleanName;
        final String finalBio = cleanBio;
        executors.db().execute(() -> {
            Outcome<AppDatabase> dbOut = profileRepository.getDatabase();
            if (dbOut.isFailure()) {
                return;
            }
            AppDatabase db = dbOut.requireValue();
            ContactEntity row = db.contactDao().findByPublicKey(publicKey);
            if (row == null) {
                ContactEntity inserted = new ContactEntity(
                        publicKey, fp, finalName, avatarId, finalBio,
                        defaultTrustState, false, nowMs, nowMs);
                db.contactDao().insert(inserted);
            } else {
                row.displayName = finalName;
                row.avatarId = avatarId;
                row.bio = finalBio;
                row.lastConnectedAt = nowMs;
                db.contactDao().update(row);
            }
            reloadFromDatabaseSync();
        });
        return provisional;
    }

    @Override
    public void markVerified(@NonNull byte[] publicKey) {
        String pubHex = Hex.encode(publicKey);
        Contact existing = contactsByPubHex.get(pubHex);
        if (existing != null) {
            Contact updated = new Contact(
                    existing.getId(),
                    existing.getPublicKey(),
                    existing.getFingerprint(),
                    existing.getDisplayName(),
                    existing.getAvatarId(),
                    existing.getBio(),
                    TrustState.VERIFIED,
                    existing.isBlocked(),
                    existing.getCreatedAt(),
                    existing.getLastConnectedAt());
            contactsByPubHex.put(pubHex, updated);
            contactsById.put(updated.getId(), updated);
            publishCaches();
        }
        executors.db().execute(() -> {
            Outcome<AppDatabase> dbOut = profileRepository.getDatabase();
            if (dbOut.isFailure()) {
                return;
            }
            AppDatabase db = dbOut.requireValue();
            ContactEntity row = db.contactDao().findByPublicKey(publicKey);
            if (row != null) {
                db.contactDao().updateTrustState(row.id, TrustState.VERIFIED);
                reloadFromDatabaseSync();
            }
        });
    }

    @Override
    public void setBlocked(@NonNull byte[] publicKey, boolean blocked, long nowMs) {
        String pubHex = Hex.encode(publicKey);
        if (blocked) {
            blockedPubHexes.add(pubHex);
        } else {
            blockedPubHexes.remove(pubHex);
        }
        Contact existing = contactsByPubHex.get(pubHex);
        if (existing != null) {
            Contact updated = new Contact(
                    existing.getId(),
                    existing.getPublicKey(),
                    existing.getFingerprint(),
                    existing.getDisplayName(),
                    existing.getAvatarId(),
                    existing.getBio(),
                    existing.getTrustState(),
                    blocked,
                    existing.getCreatedAt(),
                    existing.getLastConnectedAt());
            contactsByPubHex.put(pubHex, updated);
            contactsById.put(updated.getId(), updated);
        }
        publishCaches();

        executors.db().execute(() -> {
            Outcome<AppDatabase> dbOut = profileRepository.getDatabase();
            if (dbOut.isFailure()) {
                return;
            }
            AppDatabase db = dbOut.requireValue();
            if (blocked) {
                db.blockedKeyDao().insert(new BlockedKeyEntity(publicKey, nowMs));
            } else {
                db.blockedKeyDao().deleteByPublicKey(publicKey);
            }
            ContactEntity row = db.contactDao().findByPublicKey(publicKey);
            if (row != null) {
                db.contactDao().setBlocked(row.id, blocked);
            }
            reloadFromDatabaseSync();
        });
    }

    @Override
    public void deleteContact(long contactId) {
        Contact removed = contactsById.remove(contactId);
        if (removed != null) {
            contactsByPubHex.remove(Hex.encode(removed.getPublicKey()));
            publishCaches();
        }
        executors.db().execute(() -> {
            Outcome<AppDatabase> dbOut = profileRepository.getDatabase();
            if (dbOut.isFailure()) {
                return;
            }
            dbOut.requireValue().contactDao().deleteById(contactId);
            reloadFromDatabaseSync();
        });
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

    private synchronized void reloadFromDatabaseSync() {
        try {
            Outcome<AppDatabase> dbOut = profileRepository.getDatabase();
            if (dbOut.isFailure()) {
                return;
            }
            AppDatabase db = dbOut.requireValue();
            List<ContactEntity> contactRows = db.contactDao().getAllSync();
            List<BlockedKeyEntity> blockedRows = db.blockedKeyDao().getAllSync();

            contactsByPubHex.clear();
            contactsById.clear();
            for (ContactEntity e : contactRows) {
                Contact c = new Contact(
                        e.id, e.publicKey, e.fingerprint, e.displayName, e.avatarId, e.bio,
                        e.trustState, e.isBlocked, e.createdAt, e.lastConnectedAt);
                contactsByPubHex.put(Hex.encode(e.publicKey), c);
                contactsById.put(e.id, c);
            }

            blockedPubHexes.clear();
            List<BlockedKey> blockedList = new ArrayList<>(blockedRows.size());
            for (BlockedKeyEntity b : blockedRows) {
                blockedPubHexes.add(Hex.encode(b.publicKey));
                blockedList.add(new BlockedKey(b.publicKey, b.blockedAt));
            }

            blockedKeysLive.postValue(Collections.unmodifiableList(blockedList));
            publishCaches();
        } finally {
            loadLatch.countDown();
        }
    }

    private void publishCaches() {
        List<Contact> active = new ArrayList<>();
        for (Contact c : contactsByPubHex.values()) {
            if (!c.isBlocked()) {
                active.add(c);
            }
        }
        active.sort((a, b) -> Long.compare(b.getLastConnectedAt(), a.getLastConnectedAt()));
        activeContactsLive.postValue(Collections.unmodifiableList(active));
    }
}
