package com.nearo.app.ui.discovery;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import com.nearo.app.data.prefs.LocalSettingsStore;
import com.nearo.app.domain.discovery.DiscoverySessionManager;
import com.nearo.app.domain.discovery.DiscoverySessionState;

import java.util.Objects;

/**
 * ViewModel bridging {@link DiscoverySessionManager} to {@link DiscoveryFragment}.
 * Holds no {@code Context} or {@code View} references.
 */
public final class DiscoveryViewModel extends ViewModel {

    private final DiscoverySessionManager discoveryManager;
    private final LocalSettingsStore settingsStore;
    private final MutableLiveData<DiscoverySessionState> stateLiveData = new MutableLiveData<>();

    private final DiscoverySessionManager.StateObserver stateObserver = stateLiveData::postValue;

    public DiscoveryViewModel(
            @NonNull DiscoverySessionManager discoveryManager,
            @NonNull LocalSettingsStore settingsStore) {
        this.discoveryManager = Objects.requireNonNull(discoveryManager);
        this.settingsStore = Objects.requireNonNull(settingsStore);
        stateLiveData.setValue(DiscoverySessionState.initial(
                settingsStore.isDiscoverable(), true));
        discoveryManager.addObserver(stateObserver);
    }

    @NonNull
    public LiveData<DiscoverySessionState> getState() {
        return stateLiveData;
    }

    public void updateEnvironment(
            boolean advertisingSupported,
            @Nullable DiscoverySessionState.Status envError) {
        discoveryManager.updateEnvironment(advertisingSupported, envError);
    }

    public void setDiscoverable(boolean enabled) {
        settingsStore.setDiscoverable(enabled);
        discoveryManager.setDiscoverable(enabled);
    }

    public void pauseSession() {
        discoveryManager.pauseSession();
    }

    public void stopSession() {
        discoveryManager.stopSession();
    }

    public void refreshNow() {
        discoveryManager.refreshNow();
    }

    @Override
    protected void onCleared() {
        discoveryManager.removeObserver(stateObserver);
        super.onCleared();
    }

    public static final class Factory implements ViewModelProvider.Factory {
        private final DiscoverySessionManager discoveryManager;
        private final LocalSettingsStore settingsStore;

        public Factory(
                @NonNull DiscoverySessionManager discoveryManager,
                @NonNull LocalSettingsStore settingsStore) {
            this.discoveryManager = discoveryManager;
            this.settingsStore = settingsStore;
        }

        @SuppressWarnings("unchecked")
        @NonNull
        @Override
        public <T extends ViewModel> T create(@NonNull Class<T> modelClass) {
            if (modelClass.isAssignableFrom(DiscoveryViewModel.class)) {
                return (T) new DiscoveryViewModel(discoveryManager, settingsStore);
            }
            throw new IllegalArgumentException("Unknown ViewModel class: " + modelClass.getName());
        }
    }
}
