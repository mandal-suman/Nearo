package com.nearo.app.messaging.chat;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.domain.model.Message;
import com.nearo.app.domain.model.MessageState;

import java.util.List;

/**
 * Pure-Java persistence abstraction for {@link ChatManager} so messaging logic and replay
 * protection run on the JVM without Android/Room dependencies.
 */
public interface MessageStore {

    long allocateNextOutgoingSeq(@NonNull byte[] peerPublicKey);

    long getMaxInboundSeq(@NonNull byte[] peerPublicKey);

    @Nullable
    Message findMessage(@NonNull String messageIdHex);

    void saveOutgoingMessage(@NonNull byte[] peerPublicKey, @NonNull Message message);

    void updateOutgoingState(
            @NonNull byte[] peerPublicKey,
            @NonNull String messageIdHex,
            @NonNull MessageState state);

    /**
     * Persists an inbound message if not already stored. Returns {@code true} if stored newly,
     * {@code false} if duplicate or contact unavailable.
     */
    boolean saveIncomingMessage(
            @NonNull byte[] peerPublicKey,
            @NonNull Message message,
            boolean incrementUnread);

    /**
     * Checks whether {@code messageIdHex} belongs to {@code peerPublicKey}'s conversation.
     */
    @Nullable
    Message findMessageForPeer(@NonNull byte[] peerPublicKey, @NonNull String messageIdHex);

    boolean isConversationActive(@NonNull byte[] peerPublicKey);

    @NonNull
    List<Message> getMessagesForPeer(@NonNull byte[] peerPublicKey);
}
