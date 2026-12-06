package com.nearo.app.ui.connections;

import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import com.nearo.app.domain.discovery.ProximityBucket;
import com.nearo.app.domain.model.BlockedKey;
import com.nearo.app.domain.model.Contact;
import com.nearo.app.domain.model.PendingRequest;
import com.nearo.app.domain.repo.ContactRepository;
import com.nearo.app.messaging.session.ConnectionSessionManager;
import com.nearo.app.transport.LinkId;
import com.nearo.app.transport.PeerHandle;
import com.nearo.app.util.ErrorCode;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Shared ViewModel for connection requests, accepted contacts, blocking, and QR verification.
 * Holds no {@code Context} or {@code View} references.
 */
public final class ConnectionsViewModel extends ViewModel {

    private final ConnectionSessionManager sessionManager;
    private final ContactRepository contactRepository;

    private final MutableLiveData<List<PendingRequest>> pendingRequests =
            new MutableLiveData<>(Collections.emptyList());
    private final MutableLiveData<Map<String, LinkId>> establishedLinks =
            new MutableLiveData<>(Collections.emptyMap());
    private final MutableLiveData<ErrorCode> errorEvent = new MutableLiveData<>();

    private final ConnectionSessionManager.Listener sessionListener =
            new ConnectionSessionManager.Listener() {
                @Override
                public void onPendingRequestsChanged(@NonNull List<PendingRequest> requests) {
                    pendingRequests.postValue(requests);
                }

                @Override
                public void onEstablishedLinksChanged(
                        @NonNull Map<String, LinkId> establishedByPublicKeyHex) {
                    establishedLinks.postValue(establishedByPublicKeyHex);
                }

                @Override
                public void onConnectionError(@NonNull ErrorCode error) {
                    errorEvent.postValue(error);
                }
            };

    public ConnectionsViewModel(
            @NonNull ConnectionSessionManager sessionManager,
            @NonNull ContactRepository contactRepository) {
        this.sessionManager = Objects.requireNonNull(sessionManager);
        this.contactRepository = Objects.requireNonNull(contactRepository);
        sessionManager.addListener(sessionListener);
    }

    @NonNull
    public LiveData<List<PendingRequest>> getPendingRequests() {
        return pendingRequests;
    }

    @NonNull
    public LiveData<List<Contact>> getActiveContacts() {
        return contactRepository.observeActiveContacts();
    }

    @NonNull
    public LiveData<List<BlockedKey>> getBlockedKeys() {
        return contactRepository.observeBlockedKeys();
    }

    @NonNull
    public LiveData<Map<String, LinkId>> getEstablishedLinks() {
        return establishedLinks;
    }

    @NonNull
    public LiveData<ErrorCode> getErrorEvent() {
        return errorEvent;
    }

    public void clearErrorEvent() {
        errorEvent.setValue(null);
    }

    public void sendConnectionRequest(
            @NonNull PeerHandle peer,
            @NonNull ProximityBucket proximity,
            @NonNull String opaqueLabel) {
        sessionManager.sendConnectionRequest(peer, proximity, opaqueLabel);
    }

    public void acceptRequest(@NonNull String requestIdHex) {
        sessionManager.acceptRequest(requestIdHex);
    }

    public void rejectRequest(@NonNull String requestIdHex) {
        sessionManager.rejectRequest(requestIdHex);
    }

    public void blockPeer(@NonNull byte[] publicKey) {
        sessionManager.blockPeer(publicKey);
    }

    public void unblockPeer(@NonNull byte[] publicKey) {
        sessionManager.unblockPeer(publicKey);
    }

    public void markContactVerified(@NonNull byte[] publicKey) {
        sessionManager.markContactVerified(publicKey);
    }

    public void deleteContact(long contactId) {
        sessionManager.deleteContact(contactId);
    }

    @Override
    protected void onCleared() {
        sessionManager.removeListener(sessionListener);
        super.onCleared();
    }

    public static final class Factory implements ViewModelProvider.Factory {
        private final ConnectionSessionManager sessionManager;
        private final ContactRepository contactRepository;

        public Factory(
                @NonNull ConnectionSessionManager sessionManager,
                @NonNull ContactRepository contactRepository) {
            this.sessionManager = sessionManager;
            this.contactRepository = contactRepository;
        }

        @SuppressWarnings("unchecked")
        @NonNull
        @Override
        public <T extends ViewModel> T create(@NonNull Class<T> modelClass) {
            if (modelClass.isAssignableFrom(ConnectionsViewModel.class)) {
                return (T) new ConnectionsViewModel(sessionManager, contactRepository);
            }
            throw new IllegalArgumentException("Unknown ViewModel class: " + modelClass.getName());
        }
    }
}
