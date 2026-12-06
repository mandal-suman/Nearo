package com.nearo.app;

import android.app.Application;

import androidx.annotation.NonNull;

import com.nearo.app.crypto.IdentityManager;
import com.nearo.app.crypto.KeyStoreHelper;
import com.nearo.app.crypto.PassphraseManager;
import com.nearo.app.data.prefs.LocalSettingsStore;
import com.nearo.app.data.repo.LocalProfileRepository;
import com.nearo.app.domain.discovery.DiscoverySessionManager;
import com.nearo.app.domain.discovery.EphemeralIdGenerator;
import com.nearo.app.domain.discovery.SightingAggregator;
import com.nearo.app.domain.repo.ProfileRepository;
import com.nearo.app.messaging.frame.ProtocolConstants;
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
    @NonNull private final IdentityManager identityManager;
    @NonNull private final PassphraseManager passphraseManager;
    @NonNull private final LocalSettingsStore settingsStore;
    @NonNull private final LocalProfileRepository profileRepository;
    @NonNull private final BleTransport bleTransport;
    @NonNull private final DiscoverySessionManager discoveryManager;

    public AppContainer(@NonNull Application application) {
        this.application = Objects.requireNonNull(application, "application must not be null");
        this.executors = new Executors();
        this.clock = new SystemClock();
        this.keyStoreHelper = new KeyStoreHelper();

        File filesDir = application.getFilesDir();
        this.identityManager = new IdentityManager(
                new File(filesDir, "identity.key.enc"), keyStoreHelper);
        this.passphraseManager = new PassphraseManager(
                new File(filesDir, "db_key.enc"), keyStoreHelper);
        this.settingsStore = new LocalSettingsStore(application);
        this.profileRepository = new LocalProfileRepository(
                application, settingsStore, identityManager, passphraseManager);

        this.bleTransport = new BleTransport(application, executors.ble(), clock);
        long timeoutMs = settingsStore.getSessionTimeoutMinutes() * 60_000L;
        this.discoveryManager = new DiscoverySessionManager(
                bleTransport,
                executors.msg(),
                clock,
                new EphemeralIdGenerator.Secure(),
                new SightingAggregator(clock),
                timeoutMs,
                ProtocolConstants.EPHEMERAL_ID_ROTATION_MS);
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
    public LocalSettingsStore getSettingsStore() {
        return settingsStore;
    }

    @NonNull
    public ProfileRepository getProfileRepository() {
        return profileRepository;
    }

    @NonNull
    public BleTransport getBleTransport() {
        return bleTransport;
    }

    @NonNull
    public DiscoverySessionManager getDiscoveryManager() {
        return discoveryManager;
    }
}
