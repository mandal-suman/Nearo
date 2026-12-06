package com.nearo.app.domain.repo;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;

import com.nearo.app.domain.model.ConversationPreview;
import com.nearo.app.domain.model.Message;
import com.nearo.app.messaging.chat.MessageStore;

import java.util.List;

/**
 * Repository exposing observable encrypted conversations and message histories to chat UIs.
 */
public interface ChatRepository extends MessageStore {

    @NonNull
    LiveData<List<ConversationPreview>> observeConversations();

    @NonNull
    LiveData<List<Message>> observeMessages(@NonNull String peerPublicKeyHex);

    void setActiveConversation(@Nullable String peerPublicKeyHex);

    void ensureConversationForContact(@NonNull byte[] peerPublicKey);

    void markConversationRead(@NonNull String peerPublicKeyHex);

    void deleteConversation(@NonNull String peerPublicKeyHex);

    void refreshFromDatabase();
}
