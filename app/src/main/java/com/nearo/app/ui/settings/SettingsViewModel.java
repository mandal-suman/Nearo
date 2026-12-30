package com.nearo.app.ui.settings;

import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import com.nearo.app.crypto.DeviceSecurityPosture;
import com.nearo.app.data.prefs.LocalSettingsStore;
import com.nearo.app.domain.discovery.DiscoverySessionManager;
import com.nearo.app.domain.model.BlockedKey;
import com.nearo.app.domain.repo.ContactRepository;
import com.nearo.app.util.Executors;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * ViewModel for {@link SettingsFragment} managing discovery visibility, session timeout,
 * blocked-key count, theme mode, and full local-data wipe. Holds no {@code Context} or
 * {@code View} references.
 */
public final class SettingsViewModel extends ViewModel {

    private final LocalSettingsStore settingsStore;
    private final DiscoverySessionManager discoveryManager;
    private final ContactRepository contactRepository;
    private final Executors executors;
    private final Supplier<DeviceSecurityPosture> postureLoader;
    private final Runnable resetAllDataAction;

    private final MutableLiveData<Boolean> discoverable = new MutableLiveData<>();
    private final MutableLiveData<Integer> sessionTimeoutMinutes = new MutableLiveData<>();
    private final MutableLiveData<Integer> themeMode = new MutableLiveData<>();
    private final MutableLiveData<Boolean> shieldEnabled = new MutableLiveData<>();
    private final MutableLiveData<Boolean> shieldProfanityWarn = new MutableLiveData<>();
    private final MutableLiveData<DeviceSecurityPosture> devicePosture = new MutableLiveData<>();
    private final MutableLiveData<Boolean> wiping = new MutableLiveData<>(false);
    private final MutableLiveData<Boolean> wipeCompleted = new MutableLiveData<>(false);

    public SettingsViewModel(
            @NonNull LocalSettingsStore settingsStore,
            @NonNull DiscoverySessionManager discoveryManager,
            @NonNull ContactRepository contactRepository,
            @NonNull Executors executors,
            @NonNull Supplier<DeviceSecurityPosture> postureLoader,
            @NonNull Runnable resetAllDataAction) {
        this.settingsStore = Objects.requireNonNull(settingsStore);
        this.discoveryManager = Objects.requireNonNull(discoveryManager);
        this.contactRepository = Objects.requireNonNull(contactRepository);
        this.executors = Objects.requireNonNull(executors);
        this.postureLoader = Objects.requireNonNull(postureLoader);
        this.resetAllDataAction = Objects.requireNonNull(resetAllDataAction);
        refreshSettings();
    }

    public void refreshSettings() {
        discoverable.setValue(settingsStore.isDiscoverable());
        sessionTimeoutMinutes.setValue(settingsStore.getSessionTimeoutMinutes());
        themeMode.setValue(settingsStore.getThemeMode());
        shieldEnabled.setValue(settingsStore.isShieldEnabled());
        shieldProfanityWarn.setValue(settingsStore.isShieldProfanityWarnEnabled());
        executors.db().execute(() -> devicePosture.postValue(postureLoader.get()));
    }

    @NonNull
    public LiveData<DeviceSecurityPosture> getDevicePosture() {
        return devicePosture;
    }

    @NonNull
    public LiveData<Boolean> getDiscoverable() {
        return discoverable;
    }

    @NonNull
    public LiveData<Integer> getSessionTimeoutMinutes() {
        return sessionTimeoutMinutes;
    }

    @NonNull
    public LiveData<Integer> getThemeMode() {
        return themeMode;
    }

    @NonNull
    public LiveData<Boolean> getShieldEnabled() {
        return shieldEnabled;
    }

    @NonNull
    public LiveData<Boolean> getShieldProfanityWarn() {
        return shieldProfanityWarn;
    }

    @NonNull
    public LiveData<List<BlockedKey>> observeBlockedKeys() {
        return contactRepository.observeBlockedKeys();
    }

    @NonNull
    public LiveData<Boolean> getWiping() {
        return wiping;
    }

    @NonNull
    public LiveData<Boolean> getWipeCompleted() {
        return wipeCompleted;
    }

    public void clearWipeCompleted() {
        wipeCompleted.setValue(false);
    }

    public void setDiscoverable(boolean enabled) {
        settingsStore.setDiscoverable(enabled);
        discoveryManager.setDiscoverable(enabled);
        discoverable.setValue(enabled);
    }

    public void setSessionTimeoutMinutes(int minutes) {
        settingsStore.setSessionTimeoutMinutes(minutes);
        discoveryManager.setSessionTimeoutMinutes(minutes);
        sessionTimeoutMinutes.setValue(settingsStore.getSessionTimeoutMinutes());
    }

    public void setThemeMode(int mode) {
        settingsStore.setThemeMode(mode);
        themeMode.setValue(settingsStore.getThemeMode());
    }

    public void setShieldEnabled(boolean enabled) {
        settingsStore.setShieldEnabled(enabled);
        shieldEnabled.setValue(enabled);
    }

    public void setShieldProfanityWarn(boolean enabled) {
        settingsStore.setShieldProfanityWarnEnabled(enabled);
        shieldProfanityWarn.setValue(enabled);
    }

    public void wipeAllLocalData() {
        if (Boolean.TRUE.equals(wiping.getValue())) {
            return;
        }
        wiping.setValue(true);
        executors.db().execute(() -> {
            resetAllDataAction.run();
            wiping.postValue(false);
            wipeCompleted.postValue(true);
        });
    }

    public static final class Factory implements ViewModelProvider.Factory {
        private final LocalSettingsStore settingsStore;
        private final DiscoverySessionManager discoveryManager;
        private final ContactRepository contactRepository;
        private final Executors executors;
        private final Supplier<DeviceSecurityPosture> postureLoader;
        private final Runnable resetAllDataAction;

        public Factory(
                @NonNull LocalSettingsStore settingsStore,
                @NonNull DiscoverySessionManager discoveryManager,
                @NonNull ContactRepository contactRepository,
                @NonNull Executors executors,
                @NonNull Supplier<DeviceSecurityPosture> postureLoader,
                @NonNull Runnable resetAllDataAction) {
            this.settingsStore = settingsStore;
            this.discoveryManager = discoveryManager;
            this.contactRepository = contactRepository;
            this.executors = executors;
            this.postureLoader = postureLoader;
            this.resetAllDataAction = resetAllDataAction;
        }

        @SuppressWarnings("unchecked")
        @NonNull
        @Override
        public <T extends ViewModel> T create(@NonNull Class<T> modelClass) {
            if (modelClass.isAssignableFrom(SettingsViewModel.class)) {
                return (T) new SettingsViewModel(
                        settingsStore,
                        discoveryManager,
                        contactRepository,
                        executors,
                        postureLoader,
                        resetAllDataAction);
            }
            throw new IllegalArgumentException("Unknown ViewModel class: " + modelClass.getName());
        }
    }
}
