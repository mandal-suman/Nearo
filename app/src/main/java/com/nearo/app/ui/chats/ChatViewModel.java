package com.nearo.app.ui.chats;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import com.nearo.app.domain.model.Contact;
import com.nearo.app.domain.model.ConversationPreview;
import com.nearo.app.domain.model.Message;
import com.nearo.app.domain.model.PendingRequest;
import com.nearo.app.domain.repo.ChatRepository;
import com.nearo.app.domain.repo.ContactRepository;
import com.nearo.app.messaging.chat.ChatManager;
import com.nearo.app.messaging.session.ConnectionSessionManager;
import com.nearo.app.transport.LinkId;
import com.nearo.app.util.ErrorCode;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * ViewModel for the Chats tab and 1:1 Conversation screen. Holds no {@code Context} or
 * {@code View} references.
 */
public final class ChatViewModel extends ViewModel {

    private final ChatManager chatManager;
    private final ChatRepository chatRepository;
    private final ContactRepository contactRepository;
    private final ConnectionSessionManager sessionManager;

    private final MutableLiveData<Map<String, LinkId>> establishedLinks =
            new MutableLiveData<>(Collections.emptyMap());
    private final MutableLiveData<ErrorCode> errorEvent = new MutableLiveData<>();

    private final ConnectionSessionManager.Listener sessionListener =
            new ConnectionSessionManager.Listener() {
                @Override
                public void onPendingRequestsChanged(@NonNull List<PendingRequest> requests) {
                }

                @Override
                public void onEstablishedLinksChanged(
                        @NonNull Map<String, LinkId> establishedByPublicKeyHex) {
                    establishedLinks.postValue(establishedByPublicKeyHex);
                }

                @Override
                public void onConnectionError(@NonNull ErrorCode error) {
                }
            };

    public ChatViewModel(
            @NonNull ChatManager chatManager,
            @NonNull ChatRepository chatRepository,
            @NonNull ContactRepository contactRepository,
            @NonNull ConnectionSessionManager sessionManager) {
        this.chatManager = Objects.requireNonNull(chatManager);
        this.chatRepository = Objects.requireNonNull(chatRepository);
        this.contactRepository = Objects.requireNonNull(contactRepository);
        this.sessionManager = Objects.requireNonNull(sessionManager);
        this.sessionManager.addListener(sessionListener);
    }

    @NonNull
    public LiveData<List<ConversationPreview>> observeConversations() {
        return chatRepository.observeConversations();
    }

    @NonNull
    public LiveData<List<Message>> observeMessages(@NonNull String peerPublicKeyHex) {
        return chatRepository.observeMessages(peerPublicKeyHex);
    }

    @NonNull
    public LiveData<List<Contact>> observeActiveContacts() {
        return contactRepository.observeActiveContacts();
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

    public void setActiveConversation(@Nullable String peerPublicKeyHex) {
        chatRepository.setActiveConversation(peerPublicKeyHex);
    }

    public void sendMessage(@NonNull byte[] peerPublicKey, @NonNull String rawBody) {
        chatManager.sendMessage(peerPublicKey, rawBody, outcome -> {
            if (outcome.isFailure() && outcome.getError() != null) {
                errorEvent.postValue(outcome.getError());
            }
        });
    }

    public void retryMessage(@NonNull byte[] peerPublicKey, @NonNull String messageIdHex) {
        chatManager.retryMessage(peerPublicKey, messageIdHex, outcome -> {
            if (outcome.isFailure() && outcome.getError() != null) {
                errorEvent.postValue(outcome.getError());
            }
        });
    }

    public void deleteConversation(@NonNull String peerPublicKeyHex) {
        chatRepository.deleteConversation(peerPublicKeyHex);
    }

    @Override
    protected void onCleared() {
        sessionManager.removeListener(sessionListener);
        super.onCleared();
    }

    public static final class Factory implements ViewModelProvider.Factory {
        private final ChatManager chatManager;
        private final ChatRepository chatRepository;
        private final ContactRepository contactRepository;
        private final ConnectionSessionManager sessionManager;

        public Factory(
                @NonNull ChatManager chatManager,
                @NonNull ChatRepository chatRepository,
                @NonNull ContactRepository contactRepository,
                @NonNull ConnectionSessionManager sessionManager) {
            this.chatManager = chatManager;
            this.chatRepository = chatRepository;
            this.contactRepository = contactRepository;
            this.sessionManager = sessionManager;
        }

        @SuppressWarnings("unchecked")
        @NonNull
        @Override
        public <T extends ViewModel> T create(@NonNull Class<T> modelClass) {
            if (modelClass.isAssignableFrom(ChatViewModel.class)) {
                return (T) new ChatViewModel(
                        chatManager, chatRepository, contactRepository, sessionManager);
            }
            throw new IllegalArgumentException("Unknown ViewModel class: " + modelClass.getName());
        }
    }
}
