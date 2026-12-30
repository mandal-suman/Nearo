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
import com.nearo.app.domain.discovery.EphemeralIdGenerator;
import com.nearo.app.domain.rooms.CampusModeProfile;
import com.nearo.app.domain.rooms.ProximityRoom;
import com.nearo.app.domain.rooms.RoomManager;
import com.nearo.app.util.Clock;
import com.nearo.app.util.Executors;
import com.nearo.app.util.Outcome;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * ViewModel bridging {@link DiscoverySessionManager} to {@link DiscoveryFragment}.
 * Holds no {@code Context} or {@code View} references.
 */
public final class DiscoveryViewModel extends ViewModel {

    private final DiscoverySessionManager discoveryManager;
    private final LocalSettingsStore settingsStore;
    private final RoomManager roomManager;
    private final Executors executors;
    private final Clock clock;
    private final EphemeralIdGenerator ephemeralIdGenerator = new EphemeralIdGenerator.Secure();
    private final MutableLiveData<DiscoverySessionState> stateLiveData = new MutableLiveData<>();
    private final MutableLiveData<CampusModeProfile> campusModeLiveData =
            new MutableLiveData<>(CampusModeProfile.inactive());
    private final MutableLiveData<List<ProximityRoom>> activeRoomsLiveData =
            new MutableLiveData<>(Collections.emptyList());

    private final DiscoverySessionManager.StateObserver stateObserver;

    public DiscoveryViewModel(
            @NonNull DiscoverySessionManager discoveryManager,
            @NonNull LocalSettingsStore settingsStore,
            @NonNull RoomManager roomManager,
            @NonNull Executors executors,
            @NonNull Clock clock) {
        this.discoveryManager = Objects.requireNonNull(discoveryManager);
        this.settingsStore = Objects.requireNonNull(settingsStore);
        this.roomManager = Objects.requireNonNull(roomManager);
        this.executors = Objects.requireNonNull(executors);
        this.clock = Objects.requireNonNull(clock);
        this.stateObserver = state -> {
            stateLiveData.postValue(state);
            this.executors.msg().execute(this::publishRoomState);
        };
        stateLiveData.setValue(DiscoverySessionState.initial(
                settingsStore.isDiscoverable(), true));
        discoveryManager.addObserver(stateObserver);
        refreshRoomsAndCampusMode();
    }

    @NonNull
    public LiveData<DiscoverySessionState> getState() {
        return stateLiveData;
    }

    @NonNull
    public LiveData<CampusModeProfile> getCampusMode() {
        return campusModeLiveData;
    }

    @NonNull
    public LiveData<List<ProximityRoom>> getActiveRooms() {
        return activeRoomsLiveData;
    }

    public long monotonicNowMs() {
        return clock.monotonicMillis();
    }

    public int getSavedSessionTimeoutMinutes() {
        return settingsStore.getSessionTimeoutMinutes();
    }

    public void refreshRoomsAndCampusMode() {
        executors.msg().execute(this::publishRoomState);
    }

    public void startCampusMode(int durationMinutes) {
        long durationMs = Math.max(1, durationMinutes) * 60_000L;
        CampusModeProfile optimistic = CampusModeProfile.start(
                clock.monotonicMillis(), durationMs, true);
        campusModeLiveData.setValue(optimistic);
        discoveryManager.setSessionTimeoutMinutes(durationMinutes);
        executors.msg().execute(() -> {
            roomManager.startCampusMode(durationMs, true);
            publishRoomState();
        });
    }

    public void stopCampusMode() {
        campusModeLiveData.setValue(CampusModeProfile.inactive());
        discoveryManager.setSessionTimeoutMinutes(settingsStore.getSessionTimeoutMinutes());
        executors.msg().execute(() -> {
            roomManager.stopCampusMode();
            publishRoomState();
        });
    }

    public void createTemporaryRoom(
            @NonNull String title,
            @NonNull Consumer<Outcome<ProximityRoom>> callback) {
        executors.msg().execute(() -> {
            byte[] creatorEph = discoveryManager.getCurrentEphemeralIdCopy();
            if (creatorEph == null) {
                creatorEph = ephemeralIdGenerator.nextId();
            }
            Outcome<ProximityRoom> result = roomManager.createRoom(
                    title, creatorEph, RoomManager.DEFAULT_ROOM_TTL_MS);
            publishRoomState();
            callback.accept(result);
        });
    }

    public void closeRoom(@NonNull String roomIdHex, @NonNull String creatorEphemeralIdHex) {
        executors.msg().execute(() -> {
            roomManager.closeRoom(roomIdHex, creatorEphemeralIdHex);
            publishRoomState();
        });
    }

    private void publishRoomState() {
        roomManager.pruneExpired();
        campusModeLiveData.postValue(roomManager.getCampusMode());
        activeRoomsLiveData.postValue(roomManager.listActiveRooms());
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
        private final RoomManager roomManager;
        private final Executors executors;
        private final Clock clock;

        public Factory(
                @NonNull DiscoverySessionManager discoveryManager,
                @NonNull LocalSettingsStore settingsStore,
                @NonNull RoomManager roomManager,
                @NonNull Executors executors,
                @NonNull Clock clock) {
            this.discoveryManager = discoveryManager;
            this.settingsStore = settingsStore;
            this.roomManager = roomManager;
            this.executors = executors;
            this.clock = clock;
        }

        @SuppressWarnings("unchecked")
        @NonNull
        @Override
        public <T extends ViewModel> T create(@NonNull Class<T> modelClass) {
            if (modelClass.isAssignableFrom(DiscoveryViewModel.class)) {
                return (T) new DiscoveryViewModel(
                        discoveryManager, settingsStore, roomManager, executors, clock);
            }
            throw new IllegalArgumentException("Unknown ViewModel class: " + modelClass.getName());
        }
    }
}
