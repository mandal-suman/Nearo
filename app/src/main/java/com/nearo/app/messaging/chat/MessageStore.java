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
     * Updates an outgoing message's delivery state alongside outbox retry metadata.
     */
    void updateOutgoingDelivery(
            @NonNull byte[] peerPublicKey,
            @NonNull String messageIdHex,
            @NonNull MessageState state,
            int retryCount,
            long nextRetryAt);

    /**
     * Converts any {@code SENDING} rows left interrupted across process restart back to
     * {@code QUEUED} so they are re-flushed safely on reconnect.
     */
    void reconcileInterruptedSending();

    /**
     * Returns all outgoing messages for {@code peerPublicKey} awaiting delivery confirmation
     * ({@code QUEUED}, {@code SENDING}, or un-acknowledged {@code SENT}), sorted by ascending
     * {@code seq}.
     */
    @NonNull
    List<Message> getPendingOutgoingForPeer(@NonNull byte[] peerPublicKey);

    /**
     * Returns distinct public keys for non-blocked contacts that have pending outgoing messages.
     */
    @NonNull
    List<byte[]> getPeersWithPendingOutgoing();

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
