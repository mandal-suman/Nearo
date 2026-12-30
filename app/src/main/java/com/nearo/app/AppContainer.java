package com.nearo.app;

import android.app.Application;

import androidx.annotation.NonNull;

import com.nearo.app.crypto.AndroidDevicePostureProvider;
import com.nearo.app.crypto.IdentityManager;
import com.nearo.app.crypto.KeyStoreHelper;
import com.nearo.app.crypto.PassphraseManager;
import com.nearo.app.security.update.AndroidUpdateVerificationHelper;
import com.nearo.app.data.prefs.LocalSettingsStore;
import com.nearo.app.data.repo.LocalProfileRepository;
import com.nearo.app.data.repo.RoomChatRepository;
import com.nearo.app.data.repo.RoomContactRepository;
import com.nearo.app.domain.connections.RequestRateLimiter;
import com.nearo.app.domain.discovery.DiscoverySessionManager;
import com.nearo.app.domain.discovery.EphemeralIdGenerator;
import com.nearo.app.domain.discovery.SightingAggregator;
import com.nearo.app.domain.model.LocalProfile;
import com.nearo.app.domain.rooms.RoomManager;
import com.nearo.app.domain.repo.ChatRepository;
import com.nearo.app.domain.repo.ContactRepository;
import com.nearo.app.domain.repo.ProfileRepository;
import com.nearo.app.messaging.chat.ChatManager;
import com.nearo.app.messaging.frame.FramePayloads;
import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.messaging.outbox.OutboxManager;
import com.nearo.app.messaging.outbox.RetryPolicy;
import com.nearo.app.messaging.session.ConnectionSessionManager;
import com.nearo.app.transport.EditionTransportHooks;
import com.nearo.app.transport.LinkEvent;
import com.nearo.app.transport.LinkId;
import com.nearo.app.transport.PeerSighting;
import com.nearo.app.transport.Transport;
import com.nearo.app.transport.TransportState;
import com.nearo.app.transport.ble.BleTransport;
import com.nearo.app.util.Clock;
import com.nearo.app.util.Executors;
import com.nearo.app.util.SystemClock;

import java.io.File;
import java.util.Objects;

/**
 * Manual dependency injection container holding application-scoped singletons.
 * Only holds the {@link Application} context (never an Activity or View) to prevent leaks.
 */
public final class AppContainer {

    @NonNull private final Application application;
    @NonNull private final Executors executors;
    @NonNull private final Clock clock;
    @NonNull private final KeyStoreHelper keyStoreHelper;
    @NonNull private final AndroidDevicePostureProvider devicePostureProvider;
    @NonNull private final IdentityManager identityManager;
    @NonNull private final PassphraseManager passphraseManager;
    @NonNull private final LocalSettingsStore settingsStore;
    @NonNull private final AndroidUpdateVerificationHelper updateVerificationHelper;
    @NonNull private final LocalProfileRepository profileRepository;
    @NonNull private final RoomContactRepository contactRepository;
    @NonNull private final RoomChatRepository chatRepository;
    @NonNull private final BleTransport bleTransport;
    @NonNull private final EditionTransportHooks editionTransportHooks;
    @NonNull private final Transport transport;
    @NonNull private final EphemeralIdGenerator ephemeralIdGenerator;
    @NonNull private final DiscoverySessionManager discoveryManager;
    @NonNull private final RoomManager roomManager;
    @NonNull private final ConnectionSessionManager sessionManager;
    @NonNull private final ChatManager chatManager;
    @NonNull private final OutboxManager outboxManager;

    public AppContainer(@NonNull Application application) {
        this.application = Objects.requireNonNull(application, "application must not be null");
        this.executors = new Executors();
        this.clock = new SystemClock();
        this.keyStoreHelper = new KeyStoreHelper();
        this.devicePostureProvider = new AndroidDevicePostureProvider(
                application, keyStoreHelper, clock);

        File filesDir = application.getFilesDir();
        this.identityManager = new IdentityManager(
                new File(filesDir, "identity.key.enc"), keyStoreHelper);
        this.passphraseManager = new PassphraseManager(
                new File(filesDir, "db_key.enc"), keyStoreHelper);
        this.settingsStore = new LocalSettingsStore(application);
        this.updateVerificationHelper = new AndroidUpdateVerificationHelper(
                application, settingsStore, clock);
        this.profileRepository = new LocalProfileRepository(
                application, settingsStore, identityManager, passphraseManager);
        this.contactRepository = new RoomContactRepository(profileRepository, executors);
        this.chatRepository = new RoomChatRepository(profileRepository, contactRepository, executors);

        this.bleTransport = new BleTransport(application, executors.ble(), clock);
        this.editionTransportHooks = new EditionTransportHooks(
                application, clock, executors.msg());
        this.transport = editionTransportHooks.wrapTransport(bleTransport);
        long timeoutMs = settingsStore.getSessionTimeoutMinutes() * 60_000L;
        this.ephemeralIdGenerator = new EphemeralIdGenerator.Secure();
        this.discoveryManager = new DiscoverySessionManager(
                transport,
                executors.msg(),
                clock,
                ephemeralIdGenerator,
                new SightingAggregator(clock),
                timeoutMs,
                ProtocolConstants.EPHEMERAL_ID_ROTATION_MS);
        this.roomManager = new RoomManager(clock, ephemeralIdGenerator);

        this.sessionManager = new ConnectionSessionManager(
                transport,
                executors.msg(),
                clock,
                identityManager::populateLocalKeyPair,
                contactRepository,
                () -> {
                    LocalProfile p = profileRepository.getProfile();
                    String name = p.getDisplayName().isEmpty() ? "Nearo user" : p.getDisplayName();
                    return new FramePayloads.Profile(name, p.getAvatarId(), p.getBio());
                },
                new RequestRateLimiter(clock));
        this.chatManager = new ChatManager(
                sessionManager,
                contactRepository,
                chatRepository,
                executors.msg(),
                clock,
                RetryPolicy.standard());
        this.outboxManager = new OutboxManager(
                chatManager,
                sessionManager,
                chatRepository,
                RetryPolicy.standard(),
                executors.msg(),
                clock);

        // Preload encrypted contacts and persisted outbox state off the main thread on startup.
        this.contactRepository.preloadAsync();
        this.chatRepository.preloadAsync();
        this.outboxManager.start();

        // Route discovery sightings/states to DiscoverySessionManager and links/frames to ConnectionSessionManager.
        this.transport.setListener(new Transport.Listener() {
            @Override
            public void onSighting(@NonNull PeerSighting sighting) {
                discoveryManager.onSighting(sighting);
            }

            @Override
            public void onLinkEvent(@NonNull LinkEvent event) {
                sessionManager.onLinkEvent(event);
            }

            @Override
            public void onFrame(@NonNull LinkId link, @NonNull byte[] frame) {
                sessionManager.onFrame(link, frame);
            }

            @Override
            public void onStateChanged(@NonNull TransportState state) {
                discoveryManager.onStateChanged(state);
            }
        });
    }

    @NonNull
    public Application getApplication() {
        return application;
    }

    @NonNull
    public Executors getExecutors() {
        return executors;
    }

    @NonNull
    public Clock getClock() {
        return clock;
    }

    @NonNull
    public IdentityManager getIdentityManager() {
        return identityManager;
    }

    @NonNull
    public AndroidDevicePostureProvider getDevicePostureProvider() {
        return devicePostureProvider;
    }

    @NonNull
    public LocalSettingsStore getSettingsStore() {
        return settingsStore;
    }

    @NonNull
    public AndroidUpdateVerificationHelper getUpdateVerificationHelper() {
        return updateVerificationHelper;
    }

    @NonNull
    public ProfileRepository getProfileRepository() {
        return profileRepository;
    }

    @NonNull
    public ContactRepository getContactRepository() {
        return contactRepository;
    }

    @NonNull
    public ChatRepository getChatRepository() {
        return chatRepository;
    }

    @NonNull
    public BleTransport getBleTransport() {
        return bleTransport;
    }

    @NonNull
    public EditionTransportHooks getEditionTransportHooks() {
        return editionTransportHooks;
    }

    public void setLanDiscoveryEnabled(boolean enabled) {
        settingsStore.setLanDiscoveryEnabled(enabled);
        executors.msg().execute(() -> {
            byte[] eph = discoveryManager.getCurrentEphemeralIdCopy();
            if (eph == null) {
                eph = ephemeralIdGenerator.nextId();
            }
            editionTransportHooks.setLanEnabled(enabled, eph);
        });
    }

    @NonNull
    public DiscoverySessionManager getDiscoveryManager() {
        return discoveryManager;
    }

    @NonNull
    public RoomManager getRoomManager() {
        return roomManager;
    }

    @NonNull
    public ConnectionSessionManager getSessionManager() {
        return sessionManager;
    }

    @NonNull
    public ChatManager getChatManager() {
        return chatManager;
    }

    @NonNull
    public OutboxManager getOutboxManager() {
        return outboxManager;
    }

    /**
     * Stops active discovery/links, deletes all local data (keys, preferences, encrypted database),
     * and clears repository and messaging caches.
     */
    public void resetAllLocalData() {
        discoveryManager.stopSession();
        executors.msg().execute(() -> {
            roomManager.clearAll();
            editionTransportHooks.setLanEnabled(false, new byte[0]);
        });
        sessionManager.closeAllLinks();
        bleTransport.closeAllGatt();
        outboxManager.clear();
        chatManager.clearReplayWindows();
        profileRepository.deleteAllLocalData();
        contactRepository.clearCache();
        chatRepository.clearCache();
        discoveryManager.setDiscoverable(false);
        discoveryManager.setSessionTimeoutMinutes(LocalSettingsStore.DEFAULT_SESSION_TIMEOUT_MIN);
    }
}
